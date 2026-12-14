/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostSettings.kt - 插件独立持久化设置读写桥 (settings.*)
 *
 * 与 store.* (任意私有字符串 KV) 的区别:
 * - 存储 Typed JSON 值 (number / boolean / string / array / object), 不限于纯字符串
 * - 自动与 manifest.settings.params 声明式默认表双向融合 (params 表单可与脚本/HTML 同键读写)
 * - 重置时按声明式默认表回滚并通知宿主设置页立即刷新
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PLUGIN_SETTINGS_KEY_MAX
import com.reverie.paint.core.coercePluginSettingWithSchemaDef
import com.reverie.paint.core.isValidPluginSettingKey
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.pluginParamValueToJson
import com.reverie.paint.core.pluginSettingsRevision
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.readPluginSettingsJson
import com.reverie.paint.core.reloadLoadedPluginSettingsParams
import com.reverie.paint.core.writePluginSettingsJson
import org.json.JSONArray
import org.json.JSONObject

internal val pluginSettingsMethods: Map<String, PluginHostHandler> = mapOf(
    "settings.get" to ::handleSettingsGet,
    "settings.set" to ::handleSettingsSet,
    "settings.getAll" to ::handleSettingsGetAll,
    "settings.reset" to ::handleSettingsReset,
)

private fun resolveSettingsSchema(ctx: PluginHostContext) =
    ctx.snap.plugins.firstOrNull { it.id == ctx.pluginId }?.let { plugin ->
        val path = plugin.manifest?.settings?.paramsPath ?: return@let null
        PluginRepository.loadParamsFromPath(plugin, path)
    }

private fun handleSettingsGet(ctx: PluginHostContext): String {
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val key = ctx.args.optString("key", "").trim()
    if (!isValidPluginSettingKey(key)) {
        return PluginHostBridge.error("key required (<= $PLUGIN_SETTINGS_KEY_MAX chars)")
    }
    var outVal: Any = JSONObject.NULL
    val schema = resolveSettingsSchema(ctx)
    val ok = ctx.vm.mainSync {
        val persisted = readPluginSettingsJson(ctx.vm.prefs, ctx.pluginId)
        outVal = if (persisted.has(key) && !persisted.isNull(key)) {
            persisted.opt(key) ?: JSONObject.NULL
        } else {
            val def = schema?.byKey?.get(key)
            if (def != null) pluginParamValueToJson(def.defaultValue()) else JSONObject.NULL
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(JSONObject().put("value", outVal))
}

private fun handleSettingsSet(ctx: PluginHostContext): String {
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val key = ctx.args.optString("key", "").trim()
    if (!isValidPluginSettingKey(key)) {
        return PluginHostBridge.error("key required (<= $PLUGIN_SETTINGS_KEY_MAX chars)")
    }
    if (!ctx.args.has("value") || ctx.args.isNull("value")) {
        return PluginHostBridge.error("value required (use settings.reset to remove)")
    }
    val rawValue = ctx.args.opt("value")
    if (rawValue !is Boolean && rawValue !is Number && rawValue !is String && rawValue !is JSONArray && rawValue !is JSONObject) {
        return PluginHostBridge.error("unsupported setting value type")
    }
    val schema = resolveSettingsSchema(ctx)
    val storedValue: Any = schema?.byKey?.get(key)?.let { def ->
        val coerced = coercePluginSettingWithSchemaDef(def, rawValue)
            ?: return PluginHostBridge.error("value out of schema type/range for key '$key'")
        pluginParamValueToJson(coerced)
    } ?: rawValue!!

    var quotaOk = true
    val ok = ctx.vm.mainSync {
        val obj = readPluginSettingsJson(ctx.vm.prefs, ctx.pluginId)
        obj.put(key, storedValue)
        quotaOk = writePluginSettingsJson(ctx.vm.prefs, ctx.pluginId, obj)
        if (quotaOk) {
            ctx.vm.reloadLoadedPluginSettingsParams(ctx.pluginId)
            ctx.vm.pluginSettingsRevision++
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    if (!quotaOk) return PluginHostBridge.error("settings quota exceeded (64KB)")
    return PluginHostBridge.ok(JSONObject().put("value", storedValue))
}

private fun handleSettingsGetAll(ctx: PluginHostContext): String {
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val schema = resolveSettingsSchema(ctx)
    val merged = JSONObject()
    val ok = ctx.vm.mainSync {
        if (schema != null) {
            for (def in schema.params) {
                merged.put(def.key, pluginParamValueToJson(def.defaultValue()))
            }
        }
        val persisted = readPluginSettingsJson(ctx.vm.prefs, ctx.pluginId)
        val keys = persisted.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            merged.put(k, persisted.opt(k) ?: JSONObject.NULL)
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(JSONObject().put("values", merged))
}

private fun handleSettingsReset(ctx: PluginHostContext): String {
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val key = ctx.args.optString("key", "").trim().ifEmpty { null }
    if (key != null && !isValidPluginSettingKey(key)) {
        return PluginHostBridge.error("invalid setting key")
    }
    val ok = ctx.vm.mainSync {
        val obj = readPluginSettingsJson(ctx.vm.prefs, ctx.pluginId)
        if (key == null) {
            writePluginSettingsJson(ctx.vm.prefs, ctx.pluginId, JSONObject())
        } else if (obj.has(key)) {
            obj.remove(key)
            writePluginSettingsJson(ctx.vm.prefs, ctx.pluginId, obj)
        }
        ctx.vm.reloadLoadedPluginSettingsParams(ctx.pluginId)
        ctx.vm.pluginSettingsRevision++
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(true)
}
