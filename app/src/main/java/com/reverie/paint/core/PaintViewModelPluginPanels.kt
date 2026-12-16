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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginSurfaceSandbox
import com.reverie.paint.model.PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE
import com.reverie.paint.model.PLUGIN_PANEL_RUNTIME_WIDTH_RANGE
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.plugin.PluginPanelCollapsedStatus
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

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

internal var PaintViewModel.pluginPanels: List<PluginPanelEntry>
    get() = pluginPanelsState.pluginPanels
    set(value) { pluginPanelsState.pluginPanels = value }
internal var PaintViewModel.pluginPanelIcons: Map<String, Bitmap>
    get() = pluginPanelsState.pluginPanelIcons
    set(value) { pluginPanelsState.pluginPanelIcons = value }
internal var PaintViewModel.openPluginPanelKeys: List<String>
    get() = pluginPanelsState.openPluginPanelKeys
    set(value) { pluginPanelsState.openPluginPanelKeys = value }

/** 打开时分配的槽位 (保持到关闭, 不随另一面板开关而跳变) */
internal var PaintViewModel.pluginPanelSlots: Map<String, UiPanelSlot>
    get() = pluginPanelsState.pluginPanelSlots
    set(value) { pluginPanelsState.pluginPanelSlots = value }
internal var PaintViewModel.pluginPanelParams: Map<String, PluginPanelParams>
    get() = pluginPanelsState.pluginPanelParams
    set(value) { pluginPanelsState.pluginPanelParams = value }
internal var PaintViewModel.pluginPanelPositions: Map<String, Pair<Float, Float>>
    get() = pluginPanelsState.pluginPanelPositions
    set(value) { pluginPanelsState.pluginPanelPositions = value }

/** 运行时动态调整的面板尺寸 (panelKey -> widthDp to heightDp; 0 表示使用默认自适应高度) */
internal var PaintViewModel.pluginPanelSizes: Map<String, Pair<Int, Int>>
    get() = pluginPanelsState.pluginPanelSizes
    set(value) { pluginPanelsState.pluginPanelSizes = value }

/** 折叠成小球的插件面板 key 集合 (与快捷小窗一致的折叠态) */
internal var PaintViewModel.pluginPanelCollapsed: Set<String>
    get() = pluginPanelsState.pluginPanelCollapsed
    set(value) { pluginPanelsState.pluginPanelCollapsed = value }

/** 收起态圆球/胶囊展示的结构化状态信息 (panelKey -> status) */
internal var PaintViewModel.pluginPanelStatuses: Map<String, PluginPanelCollapsedStatus>
    get() = pluginPanelsState.pluginPanelStatuses
    set(value) { pluginPanelsState.pluginPanelStatuses = value }

private const val PLUGIN_PANEL_ICONS_DIR = "plugin_panel_icons"
private const val PLUGIN_PANEL_POS_KEY = "plugin_panel_positions"
private const val PLUGIN_PANEL_SIZES_KEY = "plugin_panel_sizes"
private const val PLUGIN_PANEL_COLLAPSED_KEY = "plugin_panel_collapsed"

/** 读回面板位置与折叠态 (首次打开面板时调用; 读失败一律回落空态) */
internal fun PaintViewModel.ensurePluginPanelStateLoaded() {
    if (!pluginPanelsState.pluginPanelStateLoaded) loadPluginPanelState()
}

internal fun PaintViewModel.loadPluginPanelState() {
    if (!isAppContextReady()) return
    pluginPanelsState.pluginPanelStateLoaded = true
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
        val szObj = org.json.JSONObject(prefs.getString(PLUGIN_PANEL_SIZES_KEY, "{}") ?: "{}")
        val szMap = HashMap<String, Pair<Int, Int>>()
        szObj.keys().forEach { k ->
            val v = szObj.optJSONObject(k) ?: return@forEach
            val w = v.optInt("w", 0)
            val h = v.optInt("h", 0)
            val clampedW = if (w > 0) w.coerceIn(PLUGIN_PANEL_RUNTIME_WIDTH_RANGE) else 0
            val clampedH = if (h > 0) h.coerceIn(PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE) else 0
            if (clampedW > 0 || clampedH > 0) {
                szMap[k] = clampedW to clampedH
            }
        }
        pluginPanelSizes = szMap
    }
}

internal fun PaintViewModel.persistPluginPanelState() {
    if (!isAppContextReady()) return
    runCatching {
        val obj = org.json.JSONObject()
        pluginPanelPositions.forEach { (k, v) ->
            obj.put(k, org.json.JSONObject().put("x", v.first.toDouble()).put("y", v.second.toDouble()))
        }
        val szObj = org.json.JSONObject()
        pluginPanelSizes.forEach { (k, v) ->
            if (v.first > 0 || v.second > 0) {
                szObj.put(k, org.json.JSONObject().put("w", v.first).put("h", v.second))
            }
        }
        val arr = org.json.JSONArray()
        pluginPanelCollapsed.forEach { arr.put(it) }
        prefs.edit()
            .putString(PLUGIN_PANEL_POS_KEY, obj.toString())
            .putString(PLUGIN_PANEL_SIZES_KEY, szObj.toString())
            .putString(PLUGIN_PANEL_COLLAPSED_KEY, arr.toString())
            .apply()
    }
}

internal fun PaintViewModel.setPluginPanelCollapsed(key: String, collapsed: Boolean) {
    val was = key in pluginPanelCollapsed
    pluginPanelCollapsed = if (collapsed) pluginPanelCollapsed + key else pluginPanelCollapsed - key
    persistPluginPanelState()
    if (was != collapsed) {
        PluginEvents.post("panel.collapsed", "$key:$collapsed")
    }
}

/** 覆盖升级/卸载插件时作废该插件面板参数缓存与在途 IO 载入 */
internal fun PaintViewModel.invalidatePluginPanelParams(pluginId: String) {
    pluginPanelsState.pluginPanelParamsGen++
    val prefix = "panel:$pluginId:"
    pluginPanelsState.loadingPluginPanelParamKeys.removeAll { it.startsWith(prefix) }
    pluginPanelParams = pluginPanelParams.filterKeys { !it.startsWith(prefix) }
    pluginPanelStatuses = pluginPanelStatuses.filterKeys { !it.startsWith(prefix) }
    pluginPanelSizes = pluginPanelSizes.filterKeys { !it.startsWith(prefix) }
    pluginPanelIcons = pluginPanelIcons.filterKeys { !it.startsWith(prefix) }
    if (isAppContextReady()) {
        clearPersistedPanelIconsForPlugin(appContext, pluginId)
    }
}

private fun panelIconFile(context: android.content.Context, pluginId: String, panelId: String): File? {
    if (!PluginPathGuard.isValidPluginId(pluginId) || !PluginPathGuard.isValidParamKey(panelId)) return null
    return File(File(File(context.filesDir, PLUGIN_PANEL_ICONS_DIR), pluginId), "$panelId.png")
}

internal fun clearPersistedPanelIconsForPlugin(context: android.content.Context, pluginId: String) {
    if (!PluginPathGuard.isValidPluginId(pluginId)) return
    runCatching { File(File(context.filesDir, PLUGIN_PANEL_ICONS_DIR), pluginId).deleteRecursively() }
}

internal fun PaintViewModel.setPluginPanelDynamicIcon(
    key: String,
    pluginId: String,
    panelId: String,
    bitmap: Bitmap,
    persist: Boolean,
) {
    pluginPanelIcons = pluginPanelIcons + (key to bitmap)
    if (!isAppContextReady()) return
    val file = panelIconFile(appContext, pluginId, panelId) ?: return
    viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            if (persist) {
                file.parentFile?.mkdirs()
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } else if (file.exists()) {
                file.delete()
            }
        }
    }
}

internal fun PaintViewModel.resetPluginPanelIcon(
    key: String,
    pluginId: String,
    panelId: String,
    defaultIconPath: String?,
) {
    if (isAppContextReady()) {
        val file = panelIconFile(appContext, pluginId, panelId)
        if (file != null && file.exists()) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { file.delete() } }
        }
    }
    if (defaultIconPath == null) {
        pluginPanelIcons = pluginPanelIcons - key
        return
    }
    val plugin = installedPlugins.firstOrNull { it.id == pluginId }
    if (plugin == null) {
        pluginPanelIcons = pluginPanelIcons - key
        return
    }
    viewModelScope.launch(Dispatchers.IO) {
        val decoded = decodePluginEntryIcon(plugin, defaultIconPath, 96)
        withContext(Dispatchers.Main) {
            if (pluginPanels.none { it.key == key }) return@withContext
            pluginPanelIcons = if (decoded != null) {
                pluginPanelIcons + (key to decoded)
            } else {
                pluginPanelIcons - key
            }
        }
    }
}

internal fun PaintViewModel.setPluginPanelStatus(key: String, status: PluginPanelCollapsedStatus?) {
    pluginPanelStatuses = if (status == null) {
        pluginPanelStatuses - key
    } else {
        pluginPanelStatuses + (key to status)
    }
}

/** 按已安装插件重建面板表 (安装/启停/卸载后调用) */
internal fun PaintViewModel.syncPluginPanels() {
    val list = ArrayList<PluginPanelEntry>()
    for (p in installedPlugins) {
        if (p.isBroken || !p.enabled) continue
        val manifest = p.manifest ?: continue
        if (manifest.type != PluginType.SCRIPT_JS) continue
        val texts = pluginTexts[p.id]
        for (d in manifest.panels) {
            list.add(
                PluginPanelEntry(
                    key = pluginPanelKey(p.id, d.id),
                    pluginId = p.id,
                    panelId = d.id,
                    name = texts?.panelNames?.get(d.id) ?: d.name,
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
    val valid = list.map { it.key }.toSet()
    val iconTasks = list.mapNotNull { e ->
        val plugin = installedPlugins.firstOrNull { it.id == e.pluginId } ?: return@mapNotNull null
        Triple(e, plugin, e.iconPath)
    }
    val iconSeq = ++pluginPanelsState.pluginPanelIconSeq
    if (iconTasks.isEmpty()) {
        pluginPanelIcons = emptyMap()
    } else {
        pluginPanelIcons = pluginPanelIcons.filterKeys { it in valid }
        val appCtx = if (isAppContextReady()) appContext else null
        viewModelScope.launch(Dispatchers.IO) {
            val icons = HashMap<String, Bitmap>(iconTasks.size)
            for ((entry, plugin, path) in iconTasks) {
                val persisted = appCtx?.let { ctx ->
                    panelIconFile(ctx, entry.pluginId, entry.panelId)
                        ?.takeIf { it.isFile }
                        ?.let { f -> runCatching { android.graphics.BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() }
                }
                val bmp = persisted ?: path?.let { decodePluginEntryIcon(plugin, it, 96) }
                if (bmp != null) icons[entry.key] = bmp
            }
            withContext(Dispatchers.Main) {
                if (iconSeq != pluginPanelsState.pluginPanelIconSeq) return@withContext
                pluginPanelIcons = icons
            }
        }
    }
    // 失效的面板 (停用/卸载/改声明) 一并关掉并丢弃参数态、控件树与常驻沙盒
    openPluginPanelKeys.filter { it !in valid }.forEach {
        clearPendingSurfaceAction(it)
        PluginSurfaceSandbox.destroy(it)
    }
    openPluginPanelKeys = openPluginPanelKeys.filter { it in valid }
    pluginPanelSlots = pluginPanelSlots.filterKeys { it in valid }
    pluginPanelsState.loadingPluginPanelParamKeys.retainAll(valid)
    pluginPanelParams = pluginPanelParams.filterKeys { it in valid }
    pluginPanelSurfaces = pluginPanelSurfaces.filterKeys { it in valid }
    pluginPanelStatuses = pluginPanelStatuses.filterKeys { it in valid }
    pluginPanelSizes = pluginPanelSizes.filterKeys { it in valid }
}

internal fun PaintViewModel.openPluginPanel(key: String) {
    if (pluginPanels.none { it.key == key }) return
    if (!pluginPanelsState.pluginPanelStateLoaded) loadPluginPanelState()
    val newlyOpened = key !in openPluginPanelKeys
    // 关闭时排了宽限期销毁: 重新打开同一 key 立刻作废, 直接复用常驻沙盒 (不必重跑脚本)
    PluginSurfaceSandbox.cancelPendingDestroy(key)
    if (newlyOpened) {
        val next = (openPluginPanelKeys + key).takeLast(PLUGIN_PANEL_MAX_OPEN)
        // 超出上限被挤掉的面板同步释放常驻沙盒与待处理刷新
        openPluginPanelKeys.filter { it !in next }.forEach { evicted ->
            clearPendingSurfaceAction(evicted)
            PluginSurfaceSandbox.destroy(evicted)
            PluginEvents.post("panel.closed", evicted)
        }
        openPluginPanelKeys = next
        pluginPanelSlots = pluginPanelSlots.filterKeys { it in next }
        // 槽位在打开时分配并保持到关闭: 按列表下标分配的话, 关掉 A 会让 B 从 PLUGIN_PANEL_B 跳到 A, 避让矩形跟着跳
        if (key !in pluginPanelSlots) {
            val used = pluginPanelSlots.values.toSet()
            val free = listOf(UiPanelSlot.PLUGIN_PANEL_A, UiPanelSlot.PLUGIN_PANEL_B).firstOrNull { it !in used }
            if (free != null) pluginPanelSlots = pluginPanelSlots + (key to free)
        }
        PluginEvents.post("panel.opened", key)
    }
    ensurePluginPanelParams(key)
}

/** 工具式开关: 点一下开, 再点一下关 (与快捷颜色/参考面板同一交互) */
internal fun PaintViewModel.togglePluginPanel(key: String) {
    if (key in openPluginPanelKeys) closePluginPanel(key) else openPluginPanel(key)
}

/**
 * 关闭面板 (工具式开关的"关"): 立即清待处理动作与落盘参数, 常驻沙盒进宽限期而不是立刻销毁 ——
 * 用户多半只是切走看一眼再点回来, 30s 内重开同一面板可直接复用沙盒 (不必重跑脚本)。
 *
 * 插件停用 / 卸载 / 覆盖升级 / 换文档仍走立即销毁 (PluginSurfaceSandbox.destroy / destroyByPlugin /
 * destroyAll), 宽限只延后"面板关闭"这一条路径。
 */
internal fun PaintViewModel.closePluginPanel(key: String) {
    val wasOpen = key in openPluginPanelKeys
    clearPendingSurfaceAction(key)
    flushPluginParamPersist(key)
    PluginSurfaceSandbox.scheduleDestroy(key)
    openPluginPanelKeys = openPluginPanelKeys - key
    pluginPanelSlots = pluginPanelSlots - key
    if (wasOpen) {
        PluginEvents.post("panel.closed", key)
    }
}

internal fun PaintViewModel.pluginPanelSlot(key: String): UiPanelSlot? = pluginPanelSlots[key]

/** 首次打开时在 IO 线程载入声明式参数面板自己的 schema 与已存取值 (HTML / 控件树面板不读参数) */
internal fun PaintViewModel.ensurePluginPanelParams(key: String) {
    if (pluginPanelParams.containsKey(key) || key in pluginPanelsState.loadingPluginPanelParamKeys) return
    val entry = pluginPanels.firstOrNull { it.key == key } ?: return
    if (entry.htmlPath != null || entry.paramsPath == null) return
    val plugin = installedPlugins.firstOrNull { it.id == entry.pluginId } ?: return
    if (!isAppContextReady()) return
    val paramsPath = entry.paramsPath
    val gen = pluginPanelsState.pluginPanelParamsGen
    pluginPanelsState.loadingPluginPanelParamKeys.add(key)
    viewModelScope.launch(Dispatchers.IO) {
        val schema = PluginRepository.loadParamsFromPath(plugin, paramsPath)
        val values = PluginRepository.loadParamValues(prefs, key, schema)
        withContext(Dispatchers.Main) {
            pluginPanelsState.loadingPluginPanelParamKeys.remove(key)
            if (gen != pluginPanelsState.pluginPanelParamsGen) return@withContext
            if (pluginPanels.none { it.key == key }) return@withContext
            pluginPanelParams = pluginPanelParams + (key to PluginPanelParams(schema, values))
        }
    }
}

internal fun PaintViewModel.updatePluginPanelValue(key: String, paramKey: String, value: PluginParamValue) {
    val state = pluginPanelParams[key] ?: return
    val def = state.schema.byKey[paramKey] ?: return
    val next = state.values + (paramKey to def.coerce(value))
    pluginPanelParams = pluginPanelParams + (key to state.copy(values = next))
    schedulePluginParamPersist(key, next)
}

internal fun PaintViewModel.resetPluginPanelValues(key: String) {
    val state = pluginPanelParams[key] ?: return
    val defaults = state.schema.defaultValues()
    pluginPanelParams = pluginPanelParams + (key to state.copy(values = defaults))
    cancelPluginParamPersist(key)
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, key, defaults)
    }
}

internal fun PaintViewModel.setPluginPanelPosition(key: String, x: Float, y: Float) {
    pluginPanelPositions = pluginPanelPositions + (key to (x to y))
}

internal fun PaintViewModel.setPluginPanelBounds(
    key: String,
    widthDp: Int? = null,
    heightDp: Int? = null,
    xPx: Float? = null,
    yPx: Float? = null,
    collapsed: Boolean? = null,
    persist: Boolean = false,
    reset: Boolean = false,
) {
    if (!pluginPanelsState.pluginPanelStateLoaded) loadPluginPanelState()
    if (reset) {
        pluginPanelSizes = pluginPanelSizes - key
        pluginPanelPositions = pluginPanelPositions - key
        if (collapsed != null) {
            setPluginPanelCollapsed(key, collapsed)
        }
        if (persist) persistPluginPanelState()
        PluginEvents.post("panel.boundsChanged", key)
        return
    }
    if (widthDp != null || heightDp != null) {
        val cur = pluginPanelSizes[key] ?: (0 to 0)
        val nextW = widthDp?.coerceIn(PLUGIN_PANEL_RUNTIME_WIDTH_RANGE) ?: cur.first
        val nextH = heightDp?.coerceIn(PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE) ?: cur.second
        pluginPanelSizes = if (nextW == 0 && nextH == 0) {
            pluginPanelSizes - key
        } else {
            pluginPanelSizes + (key to (nextW to nextH))
        }
    }
    if (xPx != null && yPx != null) {
        pluginPanelPositions = pluginPanelPositions + (key to (xPx to yPx))
    }
    if (collapsed != null) {
        setPluginPanelCollapsed(key, collapsed)
    } else if (persist) {
        persistPluginPanelState()
    }
    PluginEvents.post("panel.boundsChanged", key)
}

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginPanelsState {
    var pluginPanels: List<PluginPanelEntry> by mutableStateOf(emptyList())
    var pluginPanelIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())
    var openPluginPanelKeys: List<String> by mutableStateOf(emptyList())
    var pluginPanelSlots: Map<String, UiPanelSlot> by mutableStateOf(emptyMap())
    var pluginPanelParams: Map<String, PluginPanelParams> by mutableStateOf(emptyMap())
    var pluginPanelPositions: Map<String, Pair<Float, Float>> by mutableStateOf(emptyMap())
    var pluginPanelSizes: Map<String, Pair<Int, Int>> by mutableStateOf(emptyMap())
    var pluginPanelCollapsed: Set<String> by mutableStateOf(emptySet())
    var pluginPanelStatuses: Map<String, PluginPanelCollapsedStatus> by mutableStateOf(emptyMap())
    var pluginPanelStateLoaded = false
    var pluginPanelIconSeq = 0L
    var pluginPanelParamsGen = 0L
    val loadingPluginPanelParamKeys = HashSet<String>()
}
