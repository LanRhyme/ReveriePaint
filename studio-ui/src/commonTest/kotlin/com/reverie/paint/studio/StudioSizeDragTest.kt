// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import kotlin.test.*

class StudioSizeDragTest {
    private val state = StudioState().apply {
        document = document.copy(width = 200, height = 100)
        restoreBrushDiameter(350f)
    }

    @Test fun cancellingOnSmallCanvasRestoresTheUncappedChoice() {
        assertEquals(100f, state.diameter)
        val keyboard = state.keyboard
        keyboard.beginSizeDrag(240f, 1f)
        keyboard.dragSize(120f)
        assertEquals(36.78794f, state.diameter, .0001f)
        assertFalse(keyboard.accept(Key.LeftBracket, InkAction.Smaller))
        state.cancelShortcutInput()
        assertEquals(350f, state.requestedDiameter)
        assertFalse(state.cancelShortcutDrag())
        state.document = state.document.copy(width = 1000)
        assertEquals(350f, state.diameter)
    }

    @Test fun clampingIsReversibleAndOnlyTheLastMovementIsCommitted() {
        state.diameter = 25f
        val keyboard = state.keyboard
        keyboard.beginSizeDrag(300f, 1.5f)
        keyboard.dragSize(720f)
        assertEquals(100f, state.diameter)
        keyboard.dragSize(-600f)
        assertEquals(1f, state.diameter)
        keyboard.dragSize(300f)
        assertEquals(25f, state.diameter)
        keyboard.dragSize(480f)
        keyboard.up()
        keyboard.dragSize(240f)
        state.cancelShortcutInput()
        assertEquals(67.95705f, state.requestedDiameter, .0001f)
    }
}
