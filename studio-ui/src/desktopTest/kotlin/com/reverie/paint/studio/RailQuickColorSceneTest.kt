// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.common_close
import com.reverie.paint.studio.resources.quick_color
import kotlin.test.*

class RailQuickColorSceneTest {
    private val color = DockItem.QUICK_COLOR
    private val entry = studioToolbar.filterIsInstance<StudioToolbarEntry.Panel>().single { it.item == color }

    @Test fun bothRailsKeepTheWindowBehindPopupDismissTargetsAndTheCloseButtonTogglesTheTool() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            val state = StudioState().apply {
                applyStyle(StudioLayoutStyle(mode))
                appearance.speed = UiAnimationSpeed.OFF
                railQuickColorOpen = true
            }
            PaintingPanelSceneTest.Panel(1400, 800) {
                StudioTheme(state, painting = true) {
                    PaintingRails(state, emptyMap()) { item, _ ->
                        if (item == DockItem.BRUSH) Box(Modifier.fillMaxSize())
                    }
                }
            }.use { panel ->
                panel.settleDialog()
                assertTrue(entry.selected(state))
                assertNull(state.overlay)
                state.showPanel(DockItem.BRUSH)
                panel.settleDialog()
                // The same screen point dismisses the brush first, then the quick window underneath it.
                panel.click(Res.string.common_close)
                assertNull(state.overlay)
                assertTrue(state.railQuickColorOpen)
                panel.click(Res.string.common_close)
                assertFalse(entry.selected(state))
                assertFalse(state.railQuickColorOpen)
                entry.activate(state) { fail() }
                panel.settleDialog()
                panel.click(Res.string.quick_color)
                assertTrue(state.quickColorPlacement.collapsed)
                entry.activate(state) { fail() }
                assertFalse(state.railQuickColorOpen)
            }
        }
    }

    @Test fun documentChangesWalkthroughAndProfessionalDockLeaveTheRailPreferenceIntact() {
        val state = StudioState()
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED))
        state.showPanel(color)
        state.quickColorPlacement.collapsed = true
        state.showPanel(DockItem.LAYERS)
        state.clearOverlayPanels()
        state.document = state.document.copy(width = 960, height = 540)
        assertTrue(state.panelVisible(color))
        state.startOnboarding()
        assertFalse(state.panelVisible(color))
        assertFalse(state.dismissOverlayPanel())
        state.onboarding.finish()
        assertTrue(state.panelVisible(color))

        state.applyStyle(state.style.selectMode(WorkspaceMode.STUDIO))
        state.showPanel(color, false)
        assertFalse(state.panelVisible(color))
        assertTrue(state.railQuickColorOpen)
        state.showPanel(color)
        assertFalse(state.dismissOverlayPanel())
        assertTrue(state.panelVisible(color))
        state.applyStyle(state.style.selectMode(WorkspaceMode.FLOATING))
        assertTrue(state.quickColorPlacement.collapsed)
        assertTrue(state.panelVisible(color))
        assertTrue(state.dismissOverlayPanel())
        assertFalse(state.railQuickColorOpen)
        assertTrue(state.workspace.visible(color))
    }

    @Test fun escapeDismissesOverlayThenPinsThenQuickWindowAndHeldQDoesNotReplaceIt() {
        val state = StudioState()
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.FLOATING, panelPinning = true))
        fun q(type: KeyEventType) = studioKey(state, KeyEvent(Key.Q, type), false, { fail() }, { fail() })
        assertTrue(q(KeyEventType.KeyDown))
        assertNotNull(state.windows.temporaryColor)
        state.openEditor(color)
        assertNull(state.windows.temporaryColor)
        assertTrue(q(KeyEventType.KeyUp))
        assertTrue(q(KeyEventType.KeyDown))
        assertNull(state.windows.temporaryColor)
        assertTrue(q(KeyEventType.KeyUp))
        state.showPanel(DockItem.BRUSH)
        state.togglePanelPin(DockItem.BRUSH)
        state.showPanel(DockItem.LAYERS)
        assertTrue(state.dismissOverlayPanel())
        assertFalse(state.panelVisible(DockItem.LAYERS))
        assertTrue(state.panelVisible(DockItem.BRUSH))
        assertTrue(state.dismissOverlayPanel())
        assertFalse(state.panelVisible(DockItem.BRUSH))
        assertTrue(state.panelVisible(color))
        assertTrue(state.dismissOverlayPanel())
        assertFalse(state.panelVisible(color))
        assertFalse(state.dismissOverlayPanel())
    }
}
