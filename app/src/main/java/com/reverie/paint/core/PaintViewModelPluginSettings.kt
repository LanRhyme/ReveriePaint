/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginSettings.kt - 插件独立持久化设置面板状态与存取 (ViewModel partial, AGENTS.md §6)
 *
 * 每个插件拥有独立的持久化 JSON 设置存储 (`plugin_settings_<pluginId>`), 同时供:
 * 1) 插件详情对话框「设置」标签页 (params.json / QuickJS 控件树 / HTML WebView 三种形态)
 * 2) 脚本与 WebView 通过 settings.get / settings.set / settings.getAll / settings.reset 读写
 */
package com.reverie.paint.core

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginSurfaceSandbox
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginParamValueCodec
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.model.plugin.parseHexColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

internal const val PLUGIN_SETTINGS_KEY_PREFIX = "plugin_settings_"
internal const val PLUGIN_SETTINGS_KEY_MAX = 64
internal const val PLUGIN_SETTINGS_QUOTA_BYTES = 64 * 1024
internal const val SURFACE_SETTINGS = "settings"

private val PLUGIN_SETTINGS_KEY_REGEX = Regex("^[A-Za-z0-9._-]{1,$PLUGIN_SETTINGS_KEY_MAX}$")

/** 声明式参数表单态 (pluginId -> schema + 当前合并值) */
internal var PaintViewModel.pluginSettingsParams: Map<String, PluginPanelParams>
    get() = pluginSettingsState.pluginSettingsParams
    set(value) { pluginSettingsState.pluginSettingsParams = value }

/** 控件树态设置页当前树与 opaque state (pluginId -> state) */
internal var PaintViewModel.pluginSettingsSurfaces: Map<String, PluginSurfaceState>
    get() = pluginSettingsState.pluginSettingsSurfaces
    set(value) { pluginSettingsState.pluginSettingsSurfaces = value }

/** 当脚本通过 settings.set/reset 变更设置时递增, 通知已打开的详情设置页刷新 */
internal var PaintViewModel.pluginSettingsRevision: Int
    get() = pluginSettingsState.pluginSettingsRevision
    set(value) { pluginSettingsState.pluginSettingsRevision = value }

internal fun pluginSettingsSurfaceKey(pluginId: String): String = "settings:$pluginId"

internal fun isValidPluginSettingKey(key: String): Boolean = PLUGIN_SETTINGS_KEY_REGEX.matches(key)

internal fun readPluginSettingsJson(prefs: SharedPreferences, pluginId: String): JSONObject = try {
    JSONObject(prefs.getString(PLUGIN_SETTINGS_KEY_PREFIX + pluginId, null) ?: "{}")
} catch (_: Exception) {
    JSONObject()
}

internal fun writePluginSettingsJson(
    prefs: SharedPreferences,
    pluginId: String,
    obj: JSONObject,
): Boolean {
    if (obj.length() == 0) {
        prefs.edit().remove(PLUGIN_SETTINGS_KEY_PREFIX + pluginId).apply()
        return true
    }
    val serialized = obj.toString()
    if (serialized.toByteArray(Charsets.UTF_8).size > PLUGIN_SETTINGS_QUOTA_BYTES) {
        return false
    }
    prefs.edit().putString(PLUGIN_SETTINGS_KEY_PREFIX + pluginId, serialized).apply()
    return true
}

internal fun clearPluginSettingsStore(prefs: SharedPreferences, pluginId: String) {
    prefs.edit().remove(PLUGIN_SETTINGS_KEY_PREFIX + pluginId).apply()
}

internal fun pluginParamValueToJson(v: PluginParamValue): Any = when (v) {
    is PluginParamValue.FloatVal -> v.value.toDouble()
    is PluginParamValue.IntVal -> v.value
    is PluginParamValue.BoolVal -> v.value
    is PluginParamValue.ColorVal -> PluginParamValueCodec.formatHexColor(v.argb)
    is PluginParamValue.SelectVal -> v.value
    is PluginParamValue.PointVal -> JSONArray().put(v.x.toDouble()).put(v.y.toDouble())
}

internal fun coercePluginSettingWithSchemaDef(def: PluginParamDef, raw: Any?): PluginParamValue? {
    val parsed = when (def) {
        is PluginParamDef.FloatSlider -> {
            val d = (raw as? Number)?.toDouble() ?: Double.NaN
            if (d.isFinite()) PluginParamValue.FloatVal(d.toFloat()) else null
        }
        is PluginParamDef.IntSlider -> {
            val d = (raw as? Number)?.toDouble() ?: Double.NaN
            if (d.isFinite()) PluginParamValue.IntVal(d.roundToInt()) else null
        }
        is PluginParamDef.Toggle -> (raw as? Boolean)?.let { PluginParamValue.BoolVal(it) }
        is PluginParamDef.Color -> (raw as? String)?.let(::parseHexColor)?.let { PluginParamValue.ColorVal(it) }
        is PluginParamDef.Select -> (raw as? String)?.takeIf { it.isNotEmpty() }?.let { PluginParamValue.SelectVal(it) }
        is PluginParamDef.Point2D -> {
            val arr = raw as? JSONArray ?: return null
            if (arr.length() != 2) return null
            val x = (arr.opt(0) as? Number)?.toDouble()?.toFloat() ?: Float.NaN
            val y = (arr.opt(1) as? Number)?.toDouble()?.toFloat() ?: Float.NaN
            if (x.isFinite() && y.isFinite()) PluginParamValue.PointVal(x, y) else null
        }
    } ?: return null
    return def.coerce(parsed)
}

/** 合并 schema 默认值与已持久化 JSON 覆盖项 */
internal fun mergePluginSettingsWithSchema(
    schema: PluginParamSchema,
    persisted: JSONObject,
): Map<String, PluginParamValue> {
    if (schema.params.isEmpty()) return emptyMap()
    val raw = HashMap<String, PluginParamValue>(schema.params.size)
    for (def in schema.params) {
        if (persisted.has(def.key) && !persisted.isNull(def.key)) {
            coercePluginSettingWithSchemaDef(def, persisted.opt(def.key))?.let { raw[def.key] = it }
        }
    }
    return schema.coerce(raw)
}

internal fun PaintViewModel.invalidatePluginSettingsState(pluginId: String) {
    pluginSettingsState.pluginSettingsLoadGen++
    pluginSettingsState.loadingPluginSettingsIds.remove(pluginId)
    pluginSettingsParams = pluginSettingsParams - pluginId
    pluginSettingsSurfaces = pluginSettingsSurfaces - pluginId
    val skey = pluginSettingsSurfaceKey(pluginId)
    clearPendingSurfaceAction(skey)
    PluginSurfaceSandbox.destroy(skey)
}

internal fun PaintViewModel.reloadLoadedPluginSettingsParams(pluginId: String) {
    val existing = pluginSettingsParams[pluginId] ?: return
    if (!isAppContextReady()) return
    val persisted = readPluginSettingsJson(prefs, pluginId)
    pluginSettingsParams = pluginSettingsParams +
        (pluginId to existing.copy(values = mergePluginSettingsWithSchema(existing.schema, persisted)))
}

internal fun PaintViewModel.ensurePluginSettingsParams(pluginId: String, forceReload: Boolean = false) {
    val loading = pluginSettingsState.loadingPluginSettingsIds
    if (!forceReload && (pluginSettingsParams.containsKey(pluginId) || pluginId in loading)) return
    val plugin = installedPlugins.firstOrNull { it.id == pluginId } ?: return
    val paramsPath = plugin.manifest?.settings?.paramsPath ?: return
    if (!isAppContextReady()) return
    val gen = pluginSettingsState.pluginSettingsLoadGen
    pluginSettingsState.loadingPluginSettingsIds.add(pluginId)
    viewModelScope.launch(Dispatchers.IO) {
        val schema = PluginRepository.loadParamsFromPath(plugin, paramsPath)
        val persisted = readPluginSettingsJson(prefs, pluginId)
        val values = mergePluginSettingsWithSchema(schema, persisted)
        withContext(Dispatchers.Main) {
            pluginSettingsState.loadingPluginSettingsIds.remove(pluginId)
            if (gen != pluginSettingsState.pluginSettingsLoadGen) return@withContext
            if (installedPlugins.none { it.id == pluginId }) return@withContext
            pluginSettingsParams = pluginSettingsParams + (pluginId to PluginPanelParams(schema, values))
        }
    }
}

internal fun PaintViewModel.updatePluginSettingsParam(
    pluginId: String,
    paramKey: String,
    value: PluginParamValue,
) {
    val state = pluginSettingsParams[pluginId] ?: return
    val def = state.schema.byKey[paramKey] ?: return
    val coerced = def.coerce(value)
    val next = state.values + (paramKey to coerced)
    pluginSettingsParams = pluginSettingsParams + (pluginId to state.copy(values = next))
    if (!isAppContextReady()) return
    val obj = readPluginSettingsJson(prefs, pluginId)
    obj.put(paramKey, pluginParamValueToJson(coerced))
    writePluginSettingsJson(prefs, pluginId, obj)
}

internal fun PaintViewModel.resetPluginSettingsParams(pluginId: String) {
    val state = pluginSettingsParams[pluginId]
    if (isAppContextReady()) {
        clearPluginSettingsStore(prefs, pluginId)
    }
    if (state != null) {
        pluginSettingsParams = pluginSettingsParams +
            (pluginId to state.copy(values = state.schema.defaultValues()))
    }
    pluginSettingsRevision++
}

internal fun PaintViewModel.refreshPluginSettingsSurface(pluginId: String) {
    val plugin = installedPlugins.firstOrNull { it.id == pluginId } ?: return
    val manifest = plugin.manifest ?: return
    if (manifest.type != PluginType.SCRIPT_JS) return
    val settings = manifest.settings ?: return
    if (settings.htmlPath != null || settings.paramsPath != null) return
    val entry = settings.entry ?: return
    val skey = pluginSettingsSurfaceKey(pluginId)
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceActionByKind(
            kind = PENDING_SURFACE_SETTINGS,
            key = skey,
            actionId = null,
            value = null,
            pluginId = pluginId,
        )
        return
    }
    val prev = pluginSettingsSurfaces[pluginId]?.stateJson ?: "{}"
    runPluginSurface(skey, pluginId, entry, SURFACE_SETTINGS, "settings", null, null, prev) { st ->
        pluginSettingsSurfaces = pluginSettingsSurfaces + (pluginId to st)
    }
}

internal fun PaintViewModel.dispatchPluginSettingsSurfaceAction(
    pluginId: String,
    actionId: String,
    value: Any?,
) {
    val plugin = installedPlugins.firstOrNull { it.id == pluginId } ?: return
    val manifest = plugin.manifest ?: return
    if (manifest.type != PluginType.SCRIPT_JS) return
    val settings = manifest.settings ?: return
    if (settings.htmlPath != null || settings.paramsPath != null) return
    val entry = settings.entry ?: return
    val skey = pluginSettingsSurfaceKey(pluginId)
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceActionByKind(
            kind = PENDING_SURFACE_SETTINGS,
            key = skey,
            actionId = actionId,
            value = value,
            pluginId = pluginId,
        )
        return
    }
    val prev = pluginSettingsSurfaces[pluginId]?.stateJson ?: "{}"
    runPluginSurface(skey, pluginId, entry, SURFACE_SETTINGS, "settings", actionId, value, prev) { st ->
        pluginSettingsSurfaces = pluginSettingsSurfaces + (pluginId to st)
    }
}

internal fun PaintViewModel.closePluginSettingsSurface(pluginId: String) {
    val skey = pluginSettingsSurfaceKey(pluginId)
    clearPendingSurfaceAction(skey)
    PluginSurfaceSandbox.scheduleDestroy(skey)
}

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginSettingsState {
    var pluginSettingsParams: Map<String, PluginPanelParams> by mutableStateOf(emptyMap())
    var pluginSettingsSurfaces: Map<String, PluginSurfaceState> by mutableStateOf(emptyMap())
    var pluginSettingsRevision: Int by mutableIntStateOf(0)
    var pluginSettingsLoadGen = 0L
    val loadingPluginSettingsIds = HashSet<String>()
}
