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
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginPermission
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

internal var PaintViewModel.pluginTools: List<PluginToolEntry> by mutableStateOf(emptyList())
internal var PaintViewModel.pluginToolIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())

/** 当前选中的插件工具 key (plugin:<pluginId>:<toolId>); 与 currentToolId == Tool.PLUGIN 一起构成选中态 */
internal var PaintViewModel.activePluginToolKey: String? by mutableStateOf(null)

/** 固定到主工具栏的插件工具 / 插件面板 key 列表 (顺序保存) */
internal var PaintViewModel.pinnedPluginEntries: List<String> by mutableStateOf(emptyList())
private const val PINNED_PLUGIN_ENTRIES_KEY = "pinned_plugin_entries"
private var pinnedPluginEntriesLoaded = false
private var pluginToolIconSeq = 0L

internal fun PaintViewModel.loadPinnedPluginEntries() {
    if (!isAppContextReady()) return
    pinnedPluginEntriesLoaded = true
    val raw = prefs.getString(PINNED_PLUGIN_ENTRIES_KEY, null).orEmpty()
    pinnedPluginEntries = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

internal fun PaintViewModel.savePinnedPluginEntries(keys: List<String>) {
    val clean = keys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    pinnedPluginEntries = clean
    pinnedPluginEntriesLoaded = true
    if (!isAppContextReady()) return
    runCatching {
        prefs.edit().putString(PINNED_PLUGIN_ENTRIES_KEY, clean.joinToString(",")).apply()
    }
}

/** 退出插件工具态, 回到上一个非插件工具 */
internal fun PaintViewModel.exitPluginTool() {
    activePluginToolKey = null
    activePluginToolId = null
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
    if (!pinnedPluginEntriesLoaded) loadPinnedPluginEntries()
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
    val iconSeq = ++pluginToolIconSeq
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
                if (iconSeq != pluginToolIconSeq) return@withContext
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
}

internal fun PaintViewModel.activePluginTool(): PluginToolEntry? =
    pluginTools.firstOrNull { it.key == activePluginToolKey }

/**
 * 选中一个插件工具: 工具身份记在 activePluginToolKey, currentToolId 仍是 Tool.PLUGIN (宏工具不落笔)。
 *
 * 再点一次当前已选中的插件工具 = 取消选中, 回到上一个工具 (胶囊随之收起) —— 否则胶囊没有关闭途径。
 */
internal fun PaintViewModel.selectPluginToolKey(key: String) {
    val tool = pluginTools.firstOrNull { it.key == key } ?: return
    if (activePluginToolKey == key && currentToolId == Tool.PLUGIN.id) {
        exitPluginTool()
        return
    }
    // 先切工具再提交插件状态: applyTool 在文本图层/快速形状编辑时会早退 (只弹提示),
    // 若先写 activePluginToolKey 并开表单, 就会出现胶囊亮着但 currentToolId 没切过去、
    // 再点一次也退不出的半更新状态
    applyTool(Tool.PLUGIN.id, force = true)
    if (currentToolId != Tool.PLUGIN.id) return
    activePluginToolKey = key
    activePluginToolId = tool.pluginId
    openPluginFormForTool(tool)
}
