// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.StudioLayoutStyle
import com.reverie.paint.studio.restoreToolPins
import com.reverie.paint.studio.supportedTopBarActions
import java.util.Properties

internal fun Properties.restoreLayoutStyle(): StudioLayoutStyle {
    fun position(key: String, fallback: PanelPosition): PanelPosition {
        val value = getProperty(key) ?: return fallback
        val edge = PanelEdge.entries.find { it.name == value.substringBefore('.') } ?: return fallback
        val align = PanelAlignment.entries.find { it.name == value.substringAfter('.') } ?: return fallback
        return PanelPosition(edge, align)
    }
    val defaults = FloatingUiConfig()
    return StudioLayoutStyle(
        mode = WorkspaceMode.entries.find { it.name == getProperty("workspace_layout_mode") } ?: WorkspaceMode.STUDIO,
        leftHand = getProperty("left_hand_mode") == "true",
        panelPinning = getProperty("panelPinningEnabled") == "true",
        status = getProperty("show_status_bar") == "true",
        pinnedTools = restoreToolPins(getProperty("pinned_tools")),
        floating = defaults.copy(
            enabled = getProperty("floating_enabled") == "true",
            panelOrder = getProperty("floating_panel_order")?.split(',')?.takeIf {
                it.size == defaults.panelOrder.size && it.containsAll(defaults.panelOrder)
            } ?: defaults.panelOrder,
            topBarActionIds = supportedTopBarActions(getProperty("floating_top_bar_actions").orEmpty().split(',')),
            topBarPosition = position("floating_top_bar", defaults.topBarPosition),
            toolRailPosition = position("floating_tool_rail", defaults.toolRailPosition),
            sliderRailPosition = position("floating_slider_rail", defaults.sliderRailPosition),
            marginDp = getProperty("floating_margin_dp")?.toIntOrNull()?.takeIf { it in 8..48 } ?: defaults.marginDp,
            scale = getProperty("floating_scale")?.toFloatOrNull()?.takeIf { it in .7f..1.4f } ?: defaults.scale,
        ),
    )
}

internal fun Properties.storeLayoutStyle(style: StudioLayoutStyle) {
    fun storePosition(key: String, position: PanelPosition) {
        setProperty(key, position.edge.name + "." + position.alignment.name)
    }
    setProperty("workspace_layout_mode", style.mode.name)
    setProperty("left_hand_mode", style.leftHand.toString())
    setProperty("panelPinningEnabled", style.panelPinning.toString())
    setProperty("show_status_bar", style.status.toString())
    setProperty("pinned_tools", style.pinnedTools.joinToString(","))
    with(style.floating) {
        setProperty("floating_enabled", enabled.toString())
        setProperty("floating_panel_order", panelOrder.joinToString(","))
        setProperty("floating_top_bar_actions", supportedTopBarActions(topBarActionIds).joinToString(","))
        storePosition("floating_top_bar", topBarPosition)
        storePosition("floating_tool_rail", toolRailPosition)
        storePosition("floating_slider_rail", sliderRailPosition)
        setProperty("floating_margin_dp", marginDp.toString())
        setProperty("floating_scale", scale.toString())
    }
}
