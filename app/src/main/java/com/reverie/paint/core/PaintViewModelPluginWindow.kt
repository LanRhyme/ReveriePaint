/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginWindow.kt - 插件快捷悬浮小窗的开关/持久化/启动恢复 (ViewModel partial, AGENTS.md §6)
 *
 * 坐标记忆与夹取模式照 countdown/quick_action 窗: 横竖屏独立槽位 + 未定位哨兵 (-1,-1)
 */
package com.reverie.paint.core

import com.reverie.paint.model.isFloatingWindowPositioned
import com.reverie.paint.model.workspace.DockItem

internal fun PaintViewModel.togglePluginWindow() {
    pluginWindowOpen = !pluginWindowOpen
    persistPluginWindowState()
}

internal fun PaintViewModel.persistPluginWindowState() {
    if (!isAppContextReady()) return
    try {
        if (isLandscapeMode) {
            pluginWindowX_land = pluginWindowX
            pluginWindowY_land = pluginWindowY
        } else {
            pluginWindowX_port = pluginWindowX
            pluginWindowY_port = pluginWindowY
        }
        val p = prefs.edit()
        if (!studioQuickActive) p.putBoolean("plugin_window_open", pluginWindowOpen)
        p.putFloat("plugin_window_x_land", pluginWindowX_land)
        p.putFloat("plugin_window_y_land", pluginWindowY_land)
        p.putFloat("plugin_window_x_port", pluginWindowX_port)
        p.putFloat("plugin_window_y_port", pluginWindowY_port)
        p.putFloat("plugin_window_x", pluginWindowX)
        p.putFloat("plugin_window_y", pluginWindowY)
        p.putFloat("plugin_window_width", pluginWindowWidth)
        p.putFloat("plugin_window_height", pluginWindowHeight)
        p.apply()
    } catch (_: Exception) {}
}

/** 启动恢复: 由 PaintViewModelSettingsPersist 在方向标记确定后调用 */
internal fun PaintViewModel.restorePluginWindowState() {
    if (!isAppContextReady()) return
    pluginWindowWasOpen = restoreLegacyWindow(DockItem.PLUGINS, prefs.getBoolean("plugin_window_open", false))
    val legacyX = prefs.getFloat("plugin_window_x", -1f)
    val legacyY = prefs.getFloat("plugin_window_y", -1f)
    pluginWindowX_land = prefs.getFloat("plugin_window_x_land", legacyX)
    pluginWindowY_land = prefs.getFloat("plugin_window_y_land", legacyY)
    pluginWindowX_port = prefs.getFloat("plugin_window_x_port", -1f)
    pluginWindowY_port = prefs.getFloat("plugin_window_y_port", -1f)
    val positioned = if (isLandscapeMode) {
        isFloatingWindowPositioned(pluginWindowX_land, pluginWindowY_land)
    } else {
        isFloatingWindowPositioned(pluginWindowX_port, pluginWindowY_port)
    }
    pluginWindowX = if (positioned) {
        if (isLandscapeMode) pluginWindowX_land else pluginWindowX_port
    } else {
        legacyX
    }
    pluginWindowY = if (positioned) {
        if (isLandscapeMode) pluginWindowY_land else pluginWindowY_port
    } else {
        legacyY
    }
    pluginWindowWidth = prefs.getFloat("plugin_window_width", 0f)
    pluginWindowHeight = prefs.getFloat("plugin_window_height", 0f)
}