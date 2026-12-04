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
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType

/** 一个已注册的插件工具 (manifest tools[] 的一条) */
internal data class PluginToolEntry(
    val key: String,
    val pluginId: String,
    val toolId: String,
    val name: String,
    val entry: String,
    val iconPath: String?,
)

internal fun pluginToolKey(pluginId: String, toolId: String): String = "plugin:$pluginId:$toolId"

internal var PaintViewModel.pluginTools: List<PluginToolEntry> by mutableStateOf(emptyList())
internal var PaintViewModel.pluginToolIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())

/** 当前选中的插件工具 key (plugin:<pluginId>:<toolId>); 与 currentToolId == Tool.PLUGIN 一起构成选中态 */
internal var PaintViewModel.activePluginToolKey: String? by mutableStateOf(null)

/** 可注册工具的插件: 启用且已授权 layer_write 的脚本插件 */
private fun PaintViewModel.pluginToolPlugins(): List<InstalledPlugin> =
    installedPlugins.filter {
        !it.isBroken && it.enabled && it.manifest?.type == PluginType.SCRIPT_JS &&
            PluginPermission.LAYER_WRITE in it.granted
    }

/** 按已安装插件重建工具表 (安装/启停/授权/卸载后调用) */
internal fun PaintViewModel.syncPluginTools() {
    val list = ArrayList<PluginToolEntry>()
    for (p in pluginToolPlugins()) {
        val manifest = p.manifest ?: continue
        for (t in manifest.tools) {
            list.add(
                PluginToolEntry(
                    key = pluginToolKey(p.id, t.id),
                    pluginId = p.id,
                    toolId = t.id,
                    name = t.name,
                    entry = t.entry,
                    iconPath = t.iconPath,
                ),
            )
        }
    }
    pluginTools = list
    val icons = HashMap<String, Bitmap>()
    for (e in list) {
        val path = e.iconPath ?: continue
        val plugin = installedPlugins.firstOrNull { it.id == e.pluginId } ?: continue
        val bytes = PluginRepository.readEntryBytes(plugin, path, 512L * 1024) ?: continue
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            .getOrNull()
            ?.let { icons[e.key] = it }
    }
    pluginToolIcons = icons
    // 选中的工具失效 (停用/卸载/改声明) 时回落第一个; 一个都没有就清空
    val active = activePluginToolKey
    if (active == null || list.none { it.key == active }) {
        activePluginToolKey = list.firstOrNull()?.key
    }
    // 一个工具都没有却停在 Tool.PLUGIN (例如上次的持久化工具 id): 回到上一个工具, 不留空胶囊
    if (list.isEmpty() && currentToolId == Tool.PLUGIN.id) {
        applyTool(lastToolId.takeIf { it != Tool.PLUGIN.id } ?: Tool.BRUSH.id)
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
        applyTool(lastToolId.takeIf { it != Tool.PLUGIN.id } ?: Tool.BRUSH.id)
        return
    }
    activePluginToolKey = key
    activePluginToolId = tool.pluginId
    openPluginForm(tool.pluginId)
    applyTool(Tool.PLUGIN.id, force = true)
}
