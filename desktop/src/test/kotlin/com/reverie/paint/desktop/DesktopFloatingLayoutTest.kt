// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.workspace.FloatingRailSlots
import com.reverie.paint.model.workspace.StudioTopAction
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.model.workspace.topBarActions
import com.reverie.paint.studio.StudioLayoutStyle
import com.reverie.paint.studio.StudioState
import java.util.Properties
import kotlin.test.*

class DesktopFloatingLayoutTest {
    @Test fun customizedOrderSurvivesEveryModeAndResetOnlyAffectsTheCurrentLayout() {
        val target = PanelPosition(PanelEdge.RIGHT)
        val ids = listOf("copy", "zoom_in", "tool_enclose_fill", "brush_size_dec")
        val config = FloatingUiConfig(
            enabled = true, topBarPosition = target, sliderRailPosition = target, toolRailPosition = target,
            scale = 1.3f, marginDp = 21, topBarActionIds = ids, panelOrder = listOf("TOPBAR", "SLIDERRAIL", "TOOLRAIL"),
        )
        val layout = StudioLayoutStyle(WorkspaceMode.FLOATING, leftHand = true, floating = config)
        val state = StudioState()
        val locked = state.workspace.copy(locked = true)
        state.workspace = locked
        for (mode in WorkspaceMode.entries) {
            val style = layout.selectMode(mode)
            val stored = Properties().apply { storeLayoutStyle(style) }
            val restored = stored.restoreLayoutStyle()
            assertEquals(style, restored)
            assertEquals(mode != WorkspaceMode.ATTACHED, restored.floating.enabled)
            assertEquals(if (mode == WorkspaceMode.ATTACHED) emptyList() else ids, mode.topBarActions(restored.floating))
            val slots = FloatingRailSlots(restored.floating)
            assertEquals(listOf(0, 1, 2), config.panelOrder.map(slots::layer))
            state.applyStyle(restored)
            state.resetLayout()
            assertEquals(locked, state.workspace)
            when (mode) {
                WorkspaceMode.FLOATING -> assertEquals(layout.copy(floating = FloatingUiConfig(enabled = true)), state.style)
                WorkspaceMode.ATTACHED -> assertEquals(style.copy(leftHand = false), state.style)
                WorkspaceMode.STUDIO -> assertEquals(layout.floating, state.style.floating)
            }
        }
    }

    @Test fun invalidIdsAndDuplicateRailsCannotCreateMissingOrRepeatedButtons() {
        val properties = Properties().apply {
            setProperty("floating_top_bar_actions", "undo,missing,zoom_in,copy,zoom_in,redo")
            setProperty("floating_panel_order", "TOPBAR,TOOLRAIL,TOPBAR")
        }
        val config = properties.restoreLayoutStyle().floating
        assertEquals(FloatingUiConfig.DEFAULT_PANEL_ORDER, config.panelOrder)
        assertEquals(listOf("zoom_in", "copy"), config.topBarActionIds)
        properties.setProperty("floating_top_bar_actions", "missing,redo")
        val empty = properties.restoreLayoutStyle().floating
        assertTrue(WorkspaceMode.FLOATING.topBarActions(empty).isEmpty())
        assertEquals(StudioTopAction.entries.map { it.id }, WorkspaceMode.STUDIO.topBarActions(empty))
    }
}
