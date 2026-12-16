/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginTools.kt - 插件独立工具注册 (ViewModel partial, AGENTS.md §6)
 *
 * 插件在 manifest 的 tools[] 里声明的每一条都注册成一个独立工具入口 (全部工具面板与工具栏「更多」可见)。
 *
 * currentToolId 始终是 Tool.PLUGIN: 动态工具 id 绝不能进 currentToolId —— Tool.fromId 对未知 id 会
 * 回落到 BRUSH, 那会让宏工具变成绘制工具。具体是哪个插件工具由 activePluginToolKey 记录。
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginStrokePatch
import com.reverie.paint.core.plugin.PluginStrokeSession
import com.reverie.paint.core.plugin.PluginStrokeSpec
import com.reverie.paint.core.plugin.resetPluginViewHolds
import com.reverie.paint.model.CollabToolSupportPolicy
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginToolStrokeDef
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一个已注册的插件工具 (manifest tools[] 的一条) */
internal data class PluginToolEntry(
    val key: String,
    val pluginId: String,
    val toolId: String,
    val name: String,
    val entry: String,
    val iconPath: String?,
    val paramsPath: String? = null,
    /** manifest tools[].stroke 声明; null = 该工具没有落笔能力 (宏工具, 触摸什么都不做) */
    val stroke: PluginToolStrokeDef? = null,
)

internal fun pluginToolKey(pluginId: String, toolId: String): String = "plugin:$pluginId:$toolId"

internal fun pluginToolFormStoreId(tool: PluginToolEntry): String =
    if (tool.paramsPath != null) "tool:${tool.pluginId}:${tool.toolId}" else tool.pluginId

internal fun PaintViewModel.openPluginFormForTool(tool: PluginToolEntry) {
    if (tool.paramsPath != null) {
        openPluginForm(tool.pluginId, tool.paramsPath, pluginToolFormStoreId(tool))
    } else {
        openPluginForm(tool.pluginId)
    }
}

internal var PaintViewModel.pluginTools: List<PluginToolEntry>
    get() = pluginToolsState.pluginTools
    set(value) { pluginToolsState.pluginTools = value }
internal var PaintViewModel.pluginToolIcons: Map<String, Bitmap>
    get() = pluginToolsState.pluginToolIcons
    set(value) { pluginToolsState.pluginToolIcons = value }

/** 当前选中的插件工具 key (plugin:<pluginId>:<toolId>); 与 currentToolId == Tool.PLUGIN 一起构成选中态 */
internal var PaintViewModel.activePluginToolKey: String?
    get() = pluginToolsState.activePluginToolKey
    set(value) { pluginToolsState.activePluginToolKey = value }

/** 固定到主工具栏的插件工具 / 插件面板 key 列表 (顺序保存) */
internal var PaintViewModel.pinnedPluginEntries: List<String>
    get() = pluginToolsState.pinnedPluginEntries
    set(value) { pluginToolsState.pinnedPluginEntries = value }
private const val PINNED_PLUGIN_ENTRIES_KEY = "pinned_plugin_entries"

internal fun PaintViewModel.loadPinnedPluginEntries() {
    if (!isAppContextReady()) return
    pluginToolsState.pinnedPluginEntriesLoaded = true
    val raw = prefs.getString(PINNED_PLUGIN_ENTRIES_KEY, null).orEmpty()
    pinnedPluginEntries = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

internal fun PaintViewModel.savePinnedPluginEntries(keys: List<String>) {
    val clean = keys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    pinnedPluginEntries = clean
    pluginToolsState.pinnedPluginEntriesLoaded = true
    if (!isAppContextReady()) return
    runCatching {
        prefs.edit().putString(PINNED_PLUGIN_ENTRIES_KEY, clean.joinToString(",")).apply()
    }
}

/** 退出插件工具态, 回到上一个非插件工具 */
internal fun PaintViewModel.exitPluginTool() {
    activePluginToolKey = null
    activePluginToolId = null
    // 落笔回调会话随工具一起走: 保留它只会白占 16MiB 沙盒并让上一个工具的补丁漏到下一个工具
    PluginStrokeSession.destroy()
    refreshPluginStrokeCapability()
    // 插件置位的视图保持态 (view.holdRotate / view.holdPan) 是粘性的: 工具退出必须一并收回,
    // 否则下一个工具的每一笔都在旋转/平移 (键盘与手势按住的保持态不受影响, 只清插件位)
    resetPluginViewHolds()
    if (pluginFormDialogId == null) closePluginForm()
    if (currentToolId == Tool.PLUGIN.id) {
        applyTool(lastToolId.takeIf { it != Tool.PLUGIN.id } ?: Tool.BRUSH.id)
    }
}

/** 可注册工具的插件: 启用且已授权 layer_write 的脚本插件 */
private fun PaintViewModel.pluginToolPlugins(): List<InstalledPlugin> =
    installedPlugins.filter {
        !it.isBroken && it.enabled && it.manifest?.type == PluginType.SCRIPT_JS &&
            PluginPermission.LAYER_WRITE in it.granted
    }

/** 按已安装插件重建工具表 (安装/启停/授权/卸载后调用) */
internal fun PaintViewModel.syncPluginTools() {
    if (!pluginToolsState.pinnedPluginEntriesLoaded) loadPinnedPluginEntries()
    val list = ArrayList<PluginToolEntry>()
    for (p in pluginToolPlugins()) {
        val manifest = p.manifest ?: continue
        val texts = pluginTexts[p.id]
        for (t in manifest.tools) {
            list.add(
                PluginToolEntry(
                    key = pluginToolKey(p.id, t.id),
                    pluginId = p.id,
                    toolId = t.id,
                    name = texts?.toolNames?.get(t.id) ?: t.name,
                    entry = t.entry,
                    iconPath = t.iconPath,
                    paramsPath = t.paramsPath,
                    stroke = t.stroke,
                ),
            )
        }
    }
    pluginTools = list
    val validKeys = list.map { it.key }.toSet()
    val iconTasks = list.mapNotNull { e ->
        val path = e.iconPath ?: return@mapNotNull null
        val plugin = installedPlugins.firstOrNull { it.id == e.pluginId } ?: return@mapNotNull null
        Triple(e.key, plugin, path)
    }
    val iconSeq = ++pluginToolsState.pluginToolIconSeq
    if (iconTasks.isEmpty()) {
        pluginToolIcons = emptyMap()
    } else {
        pluginToolIcons = pluginToolIcons.filterKeys { it in validKeys }
        viewModelScope.launch(Dispatchers.IO) {
            val icons = HashMap<String, Bitmap>(iconTasks.size)
            for ((key, plugin, path) in iconTasks) {
                decodePluginEntryIcon(plugin, path, 96)?.let { icons[key] = it }
            }
            withContext(Dispatchers.Main) {
                if (iconSeq != pluginToolsState.pluginToolIconSeq) return@withContext
                pluginToolIcons = icons
            }
        }
    }
    // 当前选中的工具失效 (停用/卸载/改声明) 或列表为空时清空并退出插件工具态 (不静默切换到其他工具)
    val active = activePluginToolKey
    if (active != null && list.none { it.key == active }) {
        exitPluginTool()
    } else if (list.isEmpty() && currentToolId == Tool.PLUGIN.id) {
        exitPluginTool()
    } else if (active == null && currentToolId == Tool.PLUGIN.id) {
        exitPluginTool()
    }
    // 安装/启停/授权/卸载/覆盖升级都会走到这里: 落笔回调会话必须立刻作废
    // (脚本与回调名可能已随覆盖升级换掉, 常驻沙盒里的旧脚本不能继续给新声明服务)
    PluginStrokeSession.destroy()
    refreshPluginStrokeCapability()
}

internal fun PaintViewModel.activePluginTool(): PluginToolEntry? =
    pluginTools.firstOrNull { it.key == activePluginToolKey }

/**
 * 选中一个插件工具: 工具身份记在 activePluginToolKey, currentToolId 仍是 Tool.PLUGIN (宏工具不落笔)。
 *
 * 再点一次当前已选中的插件工具 = 取消选中, 回到上一个工具 (胶囊随之收起) —— 否则胶囊没有关闭途径。
 */
internal fun PaintViewModel.selectPluginToolKey(key: String, toggleOffIfSelected: Boolean = true) {
    val tool = pluginTools.firstOrNull { it.key == key } ?: return
    if (activePluginToolKey == key && currentToolId == Tool.PLUGIN.id) {
        if (toggleOffIfSelected) exitPluginTool()
        return
    }
    // 先切工具再提交插件状态: applyTool 在文本图层/快速形状编辑时会早退 (只弹提示),
    // 若先写 activePluginToolKey 并开表单, 就会出现胶囊亮着但 currentToolId 没切过去、
    // 再点一次也退不出的半更新状态
    val detail = "plugin:${tool.pluginId}:${tool.toolId}"
    val wasPlugin = currentToolId == Tool.PLUGIN.id
    pendingPluginToolChangedDetail = detail
    applyTool(Tool.PLUGIN.id, force = true)
    pendingPluginToolChangedDetail = null
    if (currentToolId != Tool.PLUGIN.id) return
    activePluginToolKey = key
    activePluginToolId = tool.pluginId
    if (wasPlugin) {
        com.reverie.paint.core.plugin.notifyPluginToolChanged(detail)
    }
    // 换工具: 上一个工具的常驻沙盒与参数补丁一律作废
    PluginStrokeSession.destroy()
    refreshPluginStrokeCapability()
    // 上一个插件工具置位的视图保持态不得带进新工具 (粘性保持态的唯一复位点之一)
    resetPluginViewHolds()
    openPluginFormForTool(tool)
}

// ---------------------------------------------------------------- 落笔回调 (stroke) 能力

/**
 * 当前选中的插件工具声明的落笔回调 (manifest `tools[].stroke`); null = 没有落笔能力。
 *
 * 未选中插件工具 / 未声明 stroke / 声明了但 enabled:false 一律返回 null —— 这些工具必须保持现状
 * (宏工具, 触摸什么都不做), 只有声明了 stroke 的工具才走落笔路径与落笔前的各道门。
 * 只能在主线程调用 (读 Compose 快照状态)。
 */
internal fun PaintViewModel.activePluginToolStroke(): PluginToolStrokeDef? {
    if (currentToolId != Tool.PLUGIN.id) return null
    return activePluginTool()?.stroke
}

/** 当前选中的插件工具是否是一个"会落笔"的工具 (手势层据此决定要不要走落笔路径与落笔前的各道门) */
internal val PaintViewModel.activePluginToolDraws: Boolean
    get() = activePluginToolStroke() != null

/**
 * 把"当前插件工具是否落笔"同步给 model 层的协同策略 ([CollabToolSupportPolicy] 只能读这个标志,
 * model 不能反向依赖 core)。工具选中 / 重建 / 退出 / 运行时状态复位 / 视图侧工具切换都要刷新,
 * 免得协同门控读到过期值 (手势层落笔前另有一份主线程新鲜值, 见 requiresLayerWritePermission 的重载)。
 */
internal fun PaintViewModel.refreshPluginStrokeCapability() {
    CollabToolSupportPolicy.activePluginToolDraws = activePluginToolStroke() != null
}

/**
 * 落笔前确保常驻回调沙盒就绪 (**不阻塞**: 建沙盒与求值脚本都在会话自己的派发线程完成)。
 *
 * 返回 false = 该工具没有落笔能力 / 插件不可用 / 会话已因连续失败断开 (调用方按"本次不回调"处理,
 * 落笔本身不受影响)。只能在主线程调用。
 */
internal fun PaintViewModel.ensurePluginStrokeSession(): Boolean {
    val tool = activePluginTool() ?: return false
    if (currentToolId != Tool.PLUGIN.id) return false
    val stroke = tool.stroke ?: return false
    val plugin = installedPlugins.firstOrNull { it.id == tool.pluginId } ?: return false
    if (plugin.isBroken || !plugin.enabled) return false
    val scriptPath = plugin.manifest?.scriptPath ?: return false

    // 会话有效性: 文档代际 + 授权纪元 (都是 @Volatile 普通字段, 任意线程可读, 不碰 Compose 快照)
    val docGen = pluginDocGeneration
    val authEpoch = currentPluginAuthEpoch()
    val spec = PluginStrokeSpec(
        pluginId = plugin.id,
        toolKey = tool.key,
        scriptPath = scriptPath,
        onStart = stroke.onStart,
        onMove = stroke.onMove,
        onEnd = stroke.onEnd,
        intervalMs = stroke.intervalMs,
        sourceProvider = { PluginRepository.readEntryText(plugin, scriptPath, 256L * 1024) },
        isStillValid = { pluginDocGeneration == docGen && currentPluginAuthEpoch() == authEpoch },
    )
    // 连续失败断开后由这里通知宿主退出工具 (已落的墨保留, 会话绝不 touchCancel)
    PluginStrokeSession.disconnectListener = { reason ->
        viewModelScope.launch(Dispatchers.Main) {
            PluginDiagnostics.log("stroke.toolDisconnected", "plugin" to plugin.id, "reason" to reason.take(200))
            if (currentToolId == Tool.PLUGIN.id && activePluginToolKey == tool.key) exitPluginTool()
        }
    }
    return PluginStrokeSession.ensureReady(spec)
}

/** 最近一次成功回调产出的参数补丁 (线程安全; 渲染线程直接取用, 失败时沿用上一份) */
internal fun pluginStrokeLatestPatch(): PluginStrokePatch? = PluginStrokeSession.latestPatch()

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginToolsState {
    var pluginTools: List<PluginToolEntry> by mutableStateOf(emptyList())
    var pluginToolIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())
    var activePluginToolKey: String? by mutableStateOf(null)
    var pinnedPluginEntries: List<String> by mutableStateOf(emptyList())
    var pinnedPluginEntriesLoaded = false
    var pluginToolIconSeq = 0L
}
