// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.PaletteAnchor
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.model.FloatingEdgeAnchor
import kotlin.test.*

class StudioDragInputTest {
    private val state = StudioState()
    private val drag = state.keyboard.drag
    private val commands = mutableListOf<Command>()

    private fun key(key: Key, release: Boolean = false, ctrl: Boolean = false, alt: Boolean = false) =
        studioKey(
            state, KeyEvent(
                key, if (release) KeyEventType.KeyUp else KeyEventType.KeyDown,
                isCtrlPressed = ctrl, isAltPressed = alt,
            ), false, { fail() }, commands::add,
        )

    @Test fun disablingFollowUsesThePointerOnlyUntilThereIsASavedRailPosition() {
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED))
        state.quickColorFollowsStylus = false
        drag.pointer = Offset(88f, 49f)
        assertTrue(key(Key.Q))
        assertEquals(PaletteAnchor(88f, 49f), state.windows.temporaryColor)
        assertTrue(key(Key.Q, release = true))
        state.quickColorPlacement.restore(false, null, FloatingEdgeAnchor(true, false, 30f, 10f))
        assertTrue(key(Key.Q))
        assertEquals(PaletteAnchor(), state.windows.temporaryColor)
        assertTrue(key(Key.Q, release = true))
        assertNull(state.windows.temporaryColor)
    }

    @Test fun normalBindingsTakePrecedenceAndModifiedCommandsDoNotOpenThePalette() {
        assertTrue(key(Key.Q, ctrl = true))
        key(Key.Q, release = true)
        assertEquals(listOf(Command.Close), commands)
        assertNull(state.windows.temporaryColor)
        assertEquals(DragAction.OFF, drag.action)
        val custom = StudioShortcuts.Default.assign(StudioTool.Rectangle, 0, "R")
        state.shortcuts = StudioShortcuts.decode(custom.encode())
        assertTrue(key(Key.R))
        assertEquals(StudioTool.Rectangle, state.tool)
        assertEquals(DragAction.OFF, drag.action)
        key(Key.R, release = true)
        state.editingText = true
        assertFalse(key(Key.Q))
        assertFalse(key(Key.AltLeft, alt = true))
        assertEquals(DragAction.OFF, drag.action)
    }

    @Test fun paletteCapturesThePointerOnlyOnActivationAndNeverOwnsAPermanentPanel() {
        state.workspace = state.workspace.hide(DockItem.QUICK_COLOR).copy(locked = true)
        val original = state.workspace
        drag.pointer = Offset(88f, 49f)
        assertTrue(key(Key.Q))
        drag.pointer = Offset(429f, 103f)
        assertTrue(key(Key.Q))
        assertEquals(PaletteAnchor(88f, 49f), state.windows.temporaryColor)
        assertSame(original, state.workspace)
        state.editingText = true
        assertTrue(key(Key.Q, release = true))
        state.editingText = false
        assertNull(state.windows.temporaryColor)
        assertSame(original, state.workspace)
        state.workspace = original.copy(locked = false).focus(DockItem.QUICK_COLOR)
        assertTrue(key(Key.Q))
        assertNull(state.windows.temporaryColor)
        state.cancelShortcutInput()
        assertTrue(state.panelVisible(DockItem.QUICK_COLOR))
    }

    @Test fun releasingPaletteKeyWhileEditingADirectValueWaitsForConfirmationOrCancel() {
        assertTrue(key(Key.Q))
        val anchor = assertNotNull(state.windows.temporaryColor)
        drag.editPalette(true)
        state.editingText = true
        assertTrue(key(Key.Q, release = true))
        assertEquals(DragAction.OFF, drag.action)
        assertSame(anchor, state.windows.temporaryColor)
        state.editingText = false
        drag.editPalette(false)
        assertNull(state.windows.temporaryColor)
        assertTrue(key(Key.Q))
        drag.editPalette(true)
        drag.editPalette(false)
        assertNotNull(state.windows.temporaryColor)
        assertTrue(key(Key.Q, release = true))
        assertNull(state.windows.temporaryColor)
    }

    @Test fun scopeAndChordTransitionsRespectContactBoundariesAndCancellation() {
        state.shortcutDrags = mapOf(
            "brush:R" to DragAction.ERASE, "eraser:R" to DragAction.OFF, "global:R" to DragAction.PICK,
        )
        assertTrue(key(Key.R))
        assertEquals(DragAction.ERASE, drag.action)
        state.keyboard.down(StudioTool.Eraser)
        assertTrue(key(Key.R, release = true))
        assertTrue(key(Key.Q))
        assertEquals(DragAction.ERASE, drag.action)
        assertNull(state.windows.temporaryColor)
        state.keyboard.up()
        assertNotNull(state.windows.temporaryColor)
        assertTrue(key(Key.Escape))
        assertNull(state.windows.temporaryColor)
        state.tool = StudioTool.Eraser
        assertFalse(key(Key.R))
        assertEquals(DragAction.OFF, drag.action)
        key(Key.R, release = true)
        state.tool = StudioTool.Fill
        assertTrue(key(Key.R))
        assertEquals(DragAction.PICK, drag.action)
        state.cancelShortcutInput()
        assertTrue(key(Key.Spacebar))
        assertTrue(key(Key.CtrlLeft, ctrl = true))
        assertEquals(DragAction.ZOOM, drag.action)
        assertTrue(key(Key.CtrlLeft, release = true))
        assertEquals(DragAction.PAN, drag.action)
        state.cancelShortcutInput()
        assertEquals(DragAction.OFF, drag.action)
    }
}
