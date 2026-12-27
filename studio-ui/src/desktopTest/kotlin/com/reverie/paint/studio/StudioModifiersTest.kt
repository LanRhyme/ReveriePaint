// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import com.reverie.paint.model.ShortcutBehavior
import kotlin.test.*

class StudioModifiersTest {
    private val state = StudioState()
    private val keyboard = state.keyboard
    private var cancelled = false

    private fun send(key: Key, release: Boolean = false, ctrl: Boolean = false, drawing: Boolean = false): Boolean {
        val event = KeyEvent(key, if (release) KeyEventType.KeyUp else KeyEventType.KeyDown, isCtrlPressed = ctrl)
        return studioKey(state, event, drawing, { cancelled = true }) { fail("Unexpected command") }
    }

    @Test fun tapKeepsToolWhereasHoldingAndCancellingRestoreItUnlessManuallyChanged() {
        state.shortcutBehavior = ShortcutBehavior(threshold = 420)
        fun press(key: Key, tool: StudioTool) {
            assertTrue(keyboard.accept(key, tool, 100))
            state.tool = tool
        }
        press(Key.E, StudioTool.Eraser)
        assertTrue(keyboard.release(Key.E, 519))
        assertEquals(StudioTool.Eraser, state.tool)
        press(Key.B, StudioTool.Brush)
        assertTrue(keyboard.release(Key.B, 520))
        assertEquals(StudioTool.Eraser, state.tool)
        press(Key.B, StudioTool.Brush)
        state.tool = StudioTool.Fill
        keyboard.release(Key.B, 950)
        assertEquals(StudioTool.Fill, state.tool)
        assertTrue(send(Key.E))
        assertTrue(send(Key.Escape, drawing = true))
        assertTrue(cancelled)
        assertEquals(StudioTool.Fill, state.tool)
        assertFalse(keyboard.holding)
        state.shortcutBehavior = ShortcutBehavior(holdTemporary = false)
        press(Key.E, StudioTool.Eraser)
        keyboard.release(Key.E, 2000)
        assertEquals(StudioTool.Eraser, state.tool)
    }

    @Test fun oneShotMoveDoesNotBecomeTheBaseOfAHeldToolOrOverwriteAManualChoice() {
        state.tool = StudioTool.Lasso
        state.beginSelectionMove(copy = true)
        assertTrue(keyboard.accept(Key.E, StudioTool.Eraser, 100))
        state.tool = StudioTool.Eraser
        assertTrue(keyboard.release(Key.E, 900))
        assertEquals(StudioTool.Lasso, state.tool)
        assertFalse(state.copySelectionOnMove)

        assertTrue(keyboard.accept(Key.B, StudioTool.Brush, 1000))
        state.tool = StudioTool.Brush
        state.beginSelectionMove(copy = false)
        keyboard.release(Key.B, 1500)
        state.finishSelectionMove()
        assertEquals(StudioTool.Lasso, state.tool)

        state.beginSelectionMove(copy = true)
        state.tool = StudioTool.Fill
        state.finishSelectionMove()
        assertEquals(StudioTool.Fill, state.tool)
    }

    @Test fun releasingModifierBeforeKeyAndEnteringTextCannotLeaveAToolCaptured() {
        state.shortcuts = state.shortcuts.assign(StudioTool.Eraser, 0, "Ctrl+E", transfer = true)
        assertTrue(send(Key.E, ctrl = true))
        assertEquals(StudioTool.Eraser, state.tool)
        keyboard.down(state.tool)
        keyboard.up()
        state.editingText = true
        assertFalse(send(Key.CtrlLeft, release = true))
        assertTrue(send(Key.E, release = true))
        assertEquals(StudioTool.Brush, state.tool)
        assertFalse(send(Key.E, ctrl = true))
        assertFalse(send(Key.Delete))
        assertFalse(send(Key.Backspace))
        assertFalse(send(Key.Spacebar))
        assertFalse(state.handHeld)
    }

    @Test fun discreteActionsNeverRepeatAndContinuousActionsRespectIntervalsAndTheSwitch() {
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 0))
        assertFalse(keyboard.accept(Key.Z, Command.Undo, 199))
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 200))
        assertTrue(keyboard.accept(Key.RightBracket, InkAction.Larger, 201))
        assertFalse(keyboard.accept(Key.RightBracket, InkAction.Larger, 250))
        assertTrue(keyboard.accept(Key.RightBracket, InkAction.Larger, 251))
        assertTrue(keyboard.accept(Key.N, Command.AddLayer, 360))
        assertFalse(keyboard.accept(Key.N, Command.AddLayer, 1000))
        state.shortcutBehavior = ShortcutBehavior(autoRepeat = false)
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 1100))
        assertFalse(keyboard.accept(Key.Z, Command.Undo, 1500))
        keyboard.release(Key.Z, 1600)
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 1700))
    }

    @Test fun canvasDefersRestorationUntilPointerUpAndClearsCapturesWhenFocusIsLost() {
        state.document = StudioDocument(256, 256, emptyList(), -1, false, false, false)
        var focused by mutableStateOf(true)
        val window = object : WindowInfo { override val isWindowFocused get() = focused }
        var toolAtEnd: StudioTool? = null
        val input = object : CanvasInput {
            override fun down(x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long, density: Float) {
                assertEquals(StudioTool.Eraser, tool)
            }
            override fun move(x: Float, y: Float, pressure: Float, time: Long) = Unit
            override fun up() { toolAtEnd = state.tool }
            override fun cancel() { cancelled = true }
        }
        val scene = ImageComposeScene(400, 400) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                StudioCanvas(state, input, {})
            }
        }
        var frame = 0L
        fun render() = repeat(3) {
            Snapshot.sendApplyNotifications()
            scene.render(frame++ * 16_000_000L).close()
        }
        fun down() {
            send(Key.E)
            scene.sendPointerEvent(
                PointerEventType.Press, Offset(200f, 200f), type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary,
            )
        }
        try {
            render()
            down()
            assertTrue(send(Key.E, release = true, drawing = true))
            assertEquals(StudioTool.Eraser, state.tool)
            scene.sendPointerEvent(
                PointerEventType.Release, Offset(200f, 200f), type = PointerType.Mouse,
                buttons = PointerButtons(), button = PointerButton.Primary,
            )
            assertEquals(StudioTool.Eraser, toolAtEnd)
            assertEquals(StudioTool.Brush, state.tool)
            down()
            focused = false
            render()
            assertTrue(cancelled)
            assertEquals(StudioTool.Brush, state.tool)
            assertFalse(keyboard.holding)
        } finally {
            scene.close()
        }
    }
}
