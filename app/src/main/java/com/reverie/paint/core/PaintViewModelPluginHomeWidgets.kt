/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginHomeWidgets.kt - 插件声明式主页小组件 (ViewModel partial, AGENTS.md §6)
 *
 * 插件在 manifest 的 homeWidgets[] 里声明的每一条都可作为画室主页卡片展示:
 * - 控件树小组件按无状态重入协议调用入口 (surface == "home_widget")，与面板共用运行令牌与忙碌位
 * - HTML 小组件直接复用沙盒 WebView 宿主，不经过控件树状态机
 * - 小组件与内建卡片共用 home_card_layout 的排序/显隐配置 (键为 plugin:<pluginId>:<widgetId>)
 * - 只有当前可见的小组件才会创建常驻沙盒；隐藏/离开主页立即回收，插件停用/升级/卸载同步清理
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.core.plugin.PluginSurfaceSandbox
import com.reverie.paint.model.HomeCardKey
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val PLUGIN_HOME_WIDGET_SURFACE = "home_widget"
private const val PLUGIN_HOME_WIDGET_PREFIX = "home_widget:"

/** 一个已注册的插件主页小组件 (manifest homeWidgets[] 的一条) */
internal data class PluginHomeWidgetEntry(
    val key: String,
    val pluginId: String,
    val widgetId: String,
    val pluginName: String,
    val name: String,
    val entry: String,
    val description: String = "",
    val iconPath: String? = null,
    val htmlPath: String? = null,
    val height: Int? = null,
) {
    val cardKey: HomeCardKey.PluginWidget get() = HomeCardKey.PluginWidget(pluginId, widgetId)
    val usesHtml: Boolean get() = htmlPath != null
}

internal fun pluginHomeWidgetKey(pluginId: String, widgetId: String): String =
    "$PLUGIN_HOME_WIDGET_PREFIX$pluginId:$widgetId"

private fun pluginHomeWidgetKeyPrefix(pluginId: String): String = "$PLUGIN_HOME_WIDGET_PREFIX$pluginId:"

internal var PaintViewModel.pluginHomeWidgets: List<PluginHomeWidgetEntry>
    get() = pluginHomeWidgetsState.pluginHomeWidgets
    set(value) { pluginHomeWidgetsState.pluginHomeWidgets = value }
internal var PaintViewModel.pluginHomeWidgetIcons: Map<String, Bitmap>
    get() = pluginHomeWidgetsState.pluginHomeWidgetIcons
    set(value) { pluginHomeWidgetsState.pluginHomeWidgetIcons = value }
internal var PaintViewModel.pluginHomeWidgetSurfaces: Map<String, PluginSurfaceState>
    get() = pluginHomeWidgetsState.pluginHomeWidgetSurfaces
    set(value) { pluginHomeWidgetsState.pluginHomeWidgetSurfaces = value }


/** 当前主页布局里实际可见的插件小组件卡片键 */
internal fun PaintViewModel.visiblePluginHomeWidgetCardKeys(): List<HomeCardKey.PluginWidget> =
    homeCardLayout
        .visibleCards(pluginHomeWidgets.map { it.cardKey })
        .filterIsInstance<HomeCardKey.PluginWidget>()

internal fun PaintViewModel.isPluginHomeWidgetVisible(key: String): Boolean {
    val entry = pluginHomeWidgets.firstOrNull { it.key == key } ?: return false
    return entry.cardKey in visiblePluginHomeWidgetCardKeys()
}

/** 按已安装插件重建主页小组件表 (安装/启停/升级/卸载后调用) */
internal fun PaintViewModel.syncPluginHomeWidgets() {
    val list = ArrayList<PluginHomeWidgetEntry>()
    for (p in installedPlugins) {
        if (p.isBroken || !p.enabled || p.needsPermissionConfirm) continue
        val manifest = p.manifest ?: continue
        if (manifest.type != PluginType.SCRIPT_JS) continue
        val texts = pluginTexts[p.id]
        val pluginName = texts?.name ?: p.displayName
        for (d in manifest.homeWidgets) {
            list.add(
                PluginHomeWidgetEntry(
                    key = pluginHomeWidgetKey(p.id, d.id),
                    pluginId = p.id,
                    widgetId = d.id,
                    pluginName = pluginName,
                    name = texts?.homeWidgetNames?.get(d.id) ?: d.name,
                    entry = d.entry,
                    description = d.description,
                    iconPath = d.iconPath,
                    htmlPath = d.htmlPath,
                    height = d.height,
                ),
            )
        }
    }
    pluginHomeWidgets = list

    val valid = list.map { it.key }.toSet()
    val stale = pluginHomeWidgetSurfaces.keys.filter { it !in valid }
    for (key in stale) {
        clearPendingSurfaceAction(key)
        PluginSurfaceSandbox.destroy(key)
    }
    pluginHomeWidgetSurfaces = pluginHomeWidgetSurfaces.filterKeys { it in valid }

    val iconTasks = list.mapNotNull { entry ->
        val path = entry.iconPath ?: return@mapNotNull null
        val plugin = installedPlugins.firstOrNull { it.id == entry.pluginId } ?: return@mapNotNull null
        Triple(entry, plugin, path)
    }
    val iconSeq = ++pluginHomeWidgetsState.pluginHomeWidgetIconSeq
    if (iconTasks.isEmpty()) {
        pluginHomeWidgetIcons = emptyMap()
    } else {
        pluginHomeWidgetIcons = pluginHomeWidgetIcons.filterKeys { it in valid }
        viewModelScope.launch(Dispatchers.IO) {
            val icons = HashMap<String, Bitmap>(iconTasks.size)
            for ((entry, plugin, path) in iconTasks) {
                decodePluginEntryIcon(plugin, path, 64)?.let { icons[entry.key] = it }
            }
            withContext(Dispatchers.Main) {
                if (iconSeq != pluginHomeWidgetsState.pluginHomeWidgetIconSeq) return@withContext
                pluginHomeWidgetIcons = icons
            }
        }
    }
}

/**
 * 主页布局可见集合或视口可见集合变化时调用:
 * - 布局已隐藏/移除: 丢弃控件树缓存与常驻沙盒
 * - 仍在布局但滚出视口: 保留控件树缓存以稳定布局高度, 仅销毁沙盒并丢弃排队交互
 * - 进入视口且尚未渲染: 首次调用脚本入口
 * 覆盖升级通过清空 surface 后再次进入本函数触发刷新。
 */
internal fun PaintViewModel.refreshPluginHomeWidgets(
    layoutVisibleKeys: List<String>,
    onScreenKeys: List<String>,
) {
    pluginHomeWidgetsState.pluginHomeWidgetHostActive = true
    val layoutVisible = layoutVisibleKeys.toSet()
    val onScreen = onScreenKeys.toSet()
    val removed = pluginHomeWidgetSurfaces.keys.filter { it !in layoutVisible }
    for (key in removed) {
        clearPendingSurfaceAction(key)
        PluginSurfaceSandbox.destroy(key)
    }
    pluginHomeWidgetSurfaces = pluginHomeWidgetSurfaces.filterKeys { it in layoutVisible }

    for (key in pluginHomeWidgetSurfaces.keys) {
        if (key in onScreen) continue
        clearPendingSurfaceAction(key)
        PluginSurfaceSandbox.destroy(key)
    }

    for (entry in pluginHomeWidgets) {
        if (entry.key !in onScreen) continue
        if (entry.usesHtml) continue
        if (entry.key in pluginHomeWidgetSurfaces) continue
        refreshPluginHomeWidgetSurface(entry.key)
    }
}

/** 重新执行控件树小组件入口; [force] 为 true 时即使已有控件树也会重新渲染 */
internal fun PaintViewModel.refreshPluginHomeWidgetSurface(key: String, force: Boolean = false) {
    val entry = pluginHomeWidgets.firstOrNull { it.key == key } ?: return
    if (entry.usesHtml) return
    if (!force && pluginHomeWidgetSurfaces.containsKey(key)) return
    if (!pluginHomeWidgetsState.pluginHomeWidgetHostActive) return
    if (!isPluginHomeWidgetVisible(key)) return
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceActionByKind(PENDING_SURFACE_HOME_WIDGET, key, null, null)
        return
    }
    val prev = pluginHomeWidgetSurfaces[key]?.stateJson ?: "{}"
    runPluginSurface(key, entry.pluginId, entry.entry, PLUGIN_HOME_WIDGET_SURFACE, entry.widgetId, null, null, prev) { st ->
        if (pluginHomeWidgetsState.pluginHomeWidgetHostActive && isPluginHomeWidgetVisible(key)) {
            pluginHomeWidgetSurfaces = pluginHomeWidgetSurfaces + (key to st)
        }
    }
}

/** 把控件树小组件内的交互回传给脚本入口 */
internal fun PaintViewModel.dispatchPluginHomeWidgetAction(key: String, actionId: String, value: Any?) {
    val entry = pluginHomeWidgets.firstOrNull { it.key == key } ?: return
    if (entry.usesHtml) return
    if (!pluginHomeWidgetsState.pluginHomeWidgetHostActive) return
    if (!isPluginHomeWidgetVisible(key)) return
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceActionByKind(PENDING_SURFACE_HOME_WIDGET, key, actionId, value)
        return
    }
    val prev = pluginHomeWidgetSurfaces[key]?.stateJson ?: "{}"
    runPluginSurface(key, entry.pluginId, entry.entry, PLUGIN_HOME_WIDGET_SURFACE, entry.widgetId, actionId, value, prev) { st ->
        if (pluginHomeWidgetsState.pluginHomeWidgetHostActive && isPluginHomeWidgetVisible(key)) {
            pluginHomeWidgetSurfaces = pluginHomeWidgetSurfaces + (key to st)
        }
    }
}

/** 离开主页时立即回收所有插件小组件沙盒，避免与绘画页的引擎内存争用 */
internal fun PaintViewModel.releasePluginHomeWidgetSurfaces() {
    pluginHomeWidgetsState.pluginHomeWidgetHostActive = false
    for (entry in pluginHomeWidgets) {
        clearPendingSurfaceAction(entry.key)
    }
    val keys = pluginHomeWidgetSurfaces.keys.toList()
    if (keys.isEmpty()) return
    for (key in keys) {
        clearPendingSurfaceAction(key)
        PluginSurfaceSandbox.destroy(key)
    }
    pluginHomeWidgetSurfaces = emptyMap()
}

/** 覆盖升级时丢弃旧版本的小组件控件树与图标，等待主页重新渲染 */
internal fun PaintViewModel.invalidatePluginHomeWidgets(pluginId: String) {
    val prefix = pluginHomeWidgetKeyPrefix(pluginId)
    val stale = pluginHomeWidgetSurfaces.keys.filter { it.startsWith(prefix) }
    for (key in stale) {
        clearPendingSurfaceAction(key)
        PluginSurfaceSandbox.destroy(key)
    }
    pluginHomeWidgetSurfaces = pluginHomeWidgetSurfaces.filterKeys { !it.startsWith(prefix) }
    pluginHomeWidgetIcons = pluginHomeWidgetIcons.filterKeys { !it.startsWith(prefix) }
}

internal fun PaintViewModel.isPluginHomeWidgetHostActive(): Boolean = pluginHomeWidgetsState.pluginHomeWidgetHostActive

/** 卸载插件时从持久化主页布局中移除它的小组件位置与显隐配置 */
internal fun PaintViewModel.prunePluginHomeWidgetCards(pluginId: String) {
    val current = homeCardLayout
    val next = current.withoutPluginWidgets(pluginId)
    if (next != current) {
        updateHomeCardLayout(next)
    }
}

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginHomeWidgetsState {
    var pluginHomeWidgets: List<PluginHomeWidgetEntry> by mutableStateOf(emptyList())
    var pluginHomeWidgetIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())
    var pluginHomeWidgetSurfaces: Map<String, PluginSurfaceState> by mutableStateOf(emptyMap())
    /** 主页当前是否处于展示状态 (控件小组件沙盒只在展示期间允许运行) */
    @Volatile var pluginHomeWidgetHostActive: Boolean = false
    var pluginHomeWidgetIconSeq = 0L
}
