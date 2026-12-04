/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginPanels.kt - 插件声明式悬浮面板 (ViewModel partial, AGENTS.md §6)
 *
 * 插件在 manifest 的 panels[] 里声明的每一条都可以打开成一个悬浮窗 (最多同时两个, 各占一个
 * UiPanelSlot 槽位, 参与孔径保护与 50% 运笔避让)。面板内容 = 该面板自己的声明式参数 + 运行按钮
 * + 日志尾部; 运行按面板声明的 entry 调用脚本入口, 参数值按面板 key 独立落 prefs。
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginType

/** 一个已注册的插件面板 (manifest panels[] 的一条) */
internal data class PluginPanelEntry(
    val key: String,
    val pluginId: String,
    val panelId: String,
    val name: String,
    val entry: String,
    val iconPath: String?,
    val paramsPath: String?,
    val htmlPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

internal fun pluginPanelKey(pluginId: String, panelId: String): String = "panel:$pluginId:$panelId"

/** 面板参数态 (schema + 当前值), 每个面板独立一份 */
internal data class PluginPanelParams(
    val schema: PluginParamSchema,
    val values: Map<String, PluginParamValue>,
)

/** 同时打开的面板上限 (对应 PLUGIN_PANEL_A / PLUGIN_PANEL_B 两个槽位) */
private const val PLUGIN_PANEL_MAX_OPEN = 2

internal var PaintViewModel.pluginPanels: List<PluginPanelEntry> by mutableStateOf(emptyList())
internal var PaintViewModel.pluginPanelIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())
internal var PaintViewModel.openPluginPanelKeys: List<String> by mutableStateOf(emptyList())
internal var PaintViewModel.pluginPanelParams: Map<String, PluginPanelParams> by mutableStateOf(emptyMap())
internal var PaintViewModel.pluginPanelPositions: Map<String, Pair<Float, Float>> by mutableStateOf(emptyMap())

/** 折叠成小球的插件面板 key 集合 (与快捷小窗一致的折叠态) */
internal var PaintViewModel.pluginPanelCollapsed: Set<String> by mutableStateOf(emptySet())

private const val PLUGIN_PANEL_POS_KEY = "plugin_panel_positions"
private const val PLUGIN_PANEL_COLLAPSED_KEY = "plugin_panel_collapsed"

/** 读回面板位置与折叠态 (首次打开面板时调用; 读失败一律回落空态) */
internal fun PaintViewModel.loadPluginPanelState() {
    if (!isAppContextReady()) return
    runCatching {
        val obj = org.json.JSONObject(prefs.getString(PLUGIN_PANEL_POS_KEY, "{}") ?: "{}")
        val map = HashMap<String, Pair<Float, Float>>()
        obj.keys().forEach { k ->
            val v = obj.optJSONObject(k) ?: return@forEach
            val px = v.optDouble("x", -1.0).toFloat()
            val py = v.optDouble("y", -1.0).toFloat()
            if (com.reverie.paint.model.isFloatingWindowPositioned(px, py)) {
                map[k] = px to py
            }
        }
        pluginPanelPositions = map
        val arr = org.json.JSONArray(prefs.getString(PLUGIN_PANEL_COLLAPSED_KEY, "[]") ?: "[]")
        val set = HashSet<String>()
        for (i in 0 until arr.length()) set.add(arr.optString(i))
        pluginPanelCollapsed = set
    }
}

internal fun PaintViewModel.persistPluginPanelState() {
    if (!isAppContextReady()) return
    runCatching {
        val obj = org.json.JSONObject()
        pluginPanelPositions.forEach { (k, v) ->
            obj.put(k, org.json.JSONObject().put("x", v.first.toDouble()).put("y", v.second.toDouble()))
        }
        val arr = org.json.JSONArray()
        pluginPanelCollapsed.forEach { arr.put(it) }
        prefs.edit()
            .putString(PLUGIN_PANEL_POS_KEY, obj.toString())
            .putString(PLUGIN_PANEL_COLLAPSED_KEY, arr.toString())
            .apply()
    }
}

internal fun PaintViewModel.setPluginPanelCollapsed(key: String, collapsed: Boolean) {
    pluginPanelCollapsed = if (collapsed) pluginPanelCollapsed + key else pluginPanelCollapsed - key
    persistPluginPanelState()
}

/** 按已安装插件重建面板表 (安装/启停/卸载后调用) */
internal fun PaintViewModel.syncPluginPanels() {
    val list = ArrayList<PluginPanelEntry>()
    for (p in installedPlugins) {
        if (p.isBroken || !p.enabled) continue
        val manifest = p.manifest ?: continue
        if (manifest.type != PluginType.SCRIPT_JS) continue
        for (d in manifest.panels) {
            list.add(
                PluginPanelEntry(
                    key = pluginPanelKey(p.id, d.id),
                    pluginId = p.id,
                    panelId = d.id,
                    name = d.name,
                    entry = d.entry,
                    iconPath = d.iconPath,
                    paramsPath = d.paramsPath,
                    htmlPath = d.htmlPath,
                    width = d.width,
                    height = d.height,
                ),
            )
        }
    }
    pluginPanels = list
    val icons = HashMap<String, Bitmap>()
    for (e in list) {
        val path = e.iconPath ?: continue
        val plugin = installedPlugins.firstOrNull { it.id == e.pluginId } ?: continue
        val bytes = PluginRepository.readEntryBytes(plugin, path, 512L * 1024) ?: continue
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            .getOrNull()
            ?.let { icons[e.key] = it }
    }
    pluginPanelIcons = icons
    // 失效的面板 (停用/卸载/改声明) 一并关掉并丢弃参数态与常驻沙盒
    val valid = list.map { it.key }.toSet()
    openPluginPanelKeys.filter { it !in valid }.forEach { com.reverie.paint.core.plugin.PluginSurfaceSandbox.destroy(it) }
    openPluginPanelKeys = openPluginPanelKeys.filter { it in valid }
    pluginPanelParams = pluginPanelParams.filterKeys { it in valid }
}

internal fun PaintViewModel.openPluginPanel(key: String) {
    if (pluginPanels.none { it.key == key }) return
    if (pluginPanelPositions.isEmpty() && pluginPanelCollapsed.isEmpty()) loadPluginPanelState()
    if (key !in openPluginPanelKeys) {
        val next = (openPluginPanelKeys + key).takeLast(PLUGIN_PANEL_MAX_OPEN)
        // 超出上限被挤掉的面板同步释放常驻沙盒
        openPluginPanelKeys.filter { it !in next }.forEach {
            com.reverie.paint.core.plugin.PluginSurfaceSandbox.destroy(it)
        }
        openPluginPanelKeys = next
    }
    ensurePluginPanelParams(key)
}

/** 工具式开关: 点一下开, 再点一下关 (与快捷颜色/参考面板同一交互) */
internal fun PaintViewModel.togglePluginPanel(key: String) {
    if (key in openPluginPanelKeys) closePluginPanel(key) else openPluginPanel(key)
}

internal fun PaintViewModel.closePluginPanel(key: String) {
    com.reverie.paint.core.plugin.PluginSurfaceSandbox.destroy(key)
    openPluginPanelKeys = openPluginPanelKeys - key
}

internal fun PaintViewModel.pluginPanelSlot(key: String): UiPanelSlot? =
    when (openPluginPanelKeys.indexOf(key)) {
        0 -> UiPanelSlot.PLUGIN_PANEL_A
        1 -> UiPanelSlot.PLUGIN_PANEL_B
        else -> null
    }

/** 首次打开时载入面板自己的参数 schema 与已存取值 */
internal fun PaintViewModel.ensurePluginPanelParams(key: String) {
    if (pluginPanelParams.containsKey(key)) return
    val entry = pluginPanels.firstOrNull { it.key == key } ?: return
    val plugin = installedPlugins.firstOrNull { it.id == entry.pluginId } ?: return
    if (!isAppContextReady()) return
    val schema = PluginRepository.loadParamsFromPath(plugin, entry.paramsPath ?: plugin.manifest?.paramsPath)
    val values = PluginRepository.loadParamValues(prefs, key, schema)
    pluginPanelParams = pluginPanelParams + (key to PluginPanelParams(schema, values))
}

internal fun PaintViewModel.updatePluginPanelValue(key: String, paramKey: String, value: PluginParamValue) {
    val state = pluginPanelParams[key] ?: return
    val def = state.schema.byKey[paramKey] ?: return
    val next = state.values + (paramKey to def.coerce(value))
    pluginPanelParams = pluginPanelParams + (key to state.copy(values = next))
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, key, next)
    }
}

internal fun PaintViewModel.resetPluginPanelValues(key: String) {
    val state = pluginPanelParams[key] ?: return
    val defaults = state.schema.defaultValues()
    pluginPanelParams = pluginPanelParams + (key to state.copy(values = defaults))
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, key, defaults)
    }
}

internal fun PaintViewModel.setPluginPanelPosition(key: String, x: Float, y: Float) {
    pluginPanelPositions = pluginPanelPositions + (key to (x to y))
}
