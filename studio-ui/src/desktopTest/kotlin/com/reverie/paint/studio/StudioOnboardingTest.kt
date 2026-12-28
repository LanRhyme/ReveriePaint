// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class StudioOnboardingTest {
    @Test fun replayUsesTransientPanelsAndLeavesDockAndPinsAlone() {
        for (mode in WorkspaceMode.entries) {
            val state = StudioState()
            state.applyStyle(StudioLayoutStyle(mode, panelPinning = true))
            if (!state.studio) {
                state.showPanel(DockItem.COLOR)
                state.togglePanelPin(DockItem.COLOR)
                state.showPanel(DockItem.BRUSH)
            }
            val workspace = state.workspace
            val pinned = state.pinnedPanels
            val tour = state.onboarding
            fun press(key: Key) = tour.key(KeyEvent(key, KeyEventType.KeyDown))
            assertFalse(press(Key.DirectionRight))
            state.startOnboarding()
            assertNull(state.overlay)
            assertFalse(state.studio)
            for (step in 0..6) {
                assertEquals(step, tour.step)
                assertEquals(step == 2, tour.showTools)
                assertEquals(step == 4, state.panelVisible(DockItem.LAYERS))
                assertTrue(press(Key.Four))
                assertTrue(press(Key.DirectionRight))
            }
            assertFalse(tour.active)
            assertTrue(tour.completed)
            assertEquals(mode == WorkspaceMode.STUDIO, state.studio)
            state.startOnboarding()
            assertTrue(press(Key.Enter))
            assertTrue(press(Key.DirectionLeft))
            assertEquals(0, tour.step)
            assertTrue(press(Key.Escape))
            assertFalse(tour.active)
            assertEquals(pinned, state.pinnedPanels)
            assertEquals(workspace, state.workspace)
        }
    }

    @Test fun theSpotlightFollowsTheLatestMeasuredTargetRelativeToTheWorkspace() {
        val tour = StudioOnboarding()
        val offset = Offset(20f, 38f)
        val rail = Rect(36f, 68f, 78f, 182f)
        tour.start()
        tour.measure(0, rail)
        assertEquals(Rect(16f, 30f, 58f, 144f), tour.target(offset))
        val moved = rail.translate(Offset(40f, 24f))
        tour.measure(0, moved)
        assertEquals(moved, tour.target(Offset.Zero))
        tour.move(2)
        tour.measure(2, rail)
        tour.move(3)
        tour.measure(3, moved)
        tour.move(6)
        assertEquals(moved, tour.target(Offset.Zero))
        tour.move(2)
        assertNull(tour.target(offset))
        tour.finish()
        tour.start()
        assertNull(tour.target(offset))
    }

    @Test fun pinnedLayerPanelStaysOpenAcrossBackAndSkip() {
        val state = StudioState()
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED, panelPinning = true))
        state.showPanel(DockItem.LAYERS)
        state.togglePanelPin(DockItem.LAYERS)
        state.startOnboarding()
        state.onboarding.move(4)
        state.onboarding.move(3)
        assertTrue(state.panelVisible(DockItem.LAYERS))
        state.onboarding.finish()
        assertTrue(state.panelVisible(DockItem.LAYERS))
    }
}
