// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.reverie.paint.model.ShortcutBehavior
import java.awt.Canvas
import java.awt.event.InputEvent
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class StudioTemporaryToolTimingTest {
    private val epoch = 1_750_000_000_000L
    private val state = StudioState().apply {
        tool = StudioTool.Brush
        shortcutBehavior = ShortcutBehavior(threshold = 280)
    }
    private val keyboard = state.keyboard

    private fun press(nativeTime: Long? = epoch) {
        assertTrue(keyboard.accept(Key.G, StudioTool.LinearGradient, time = 100, nativeTime = nativeTime))
        state.activate(StudioTool.LinearGradient) { fail() }
    }

    @Test fun delayedDispatchOfTwentyMillisecondTapKeepsGradient() {
        press()
        assertTrue(keyboard.release(Key.G, time = 600, nativeTime = epoch + 20))
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertFalse(keyboard.holding)
    }

    @Test fun holdAtThresholdRestoresBrushEvenWhenQueuedEventsArriveTogether() {
        press()
        assertTrue(keyboard.release(Key.G, time = 100, nativeTime = epoch + 280))
        assertEquals(StudioTool.Brush, state.tool)
    }

    @Test fun repeatingTheHeldKeyAfterAnotherCommandPreservesTheOriginalToolAndTime() {
        press()
        assertTrue(keyboard.accept(Key.Z, Command.Undo, time = 120))
        keyboard.release(Key.Z, time = 130)
        assertFalse(keyboard.accept(Key.G, StudioTool.LinearGradient, time = 350, nativeTime = epoch + 250))
        assertTrue(keyboard.release(Key.G, time = 380, nativeTime = epoch + 280))
        assertEquals(StudioTool.Brush, state.tool)
        assertFalse(keyboard.holding)
    }

    @Test fun releaseWhileDraggingAnotherControlUsesTheFirstKeyUpNotTheEndOfTheDrag() {
        press(null)
        keyboard.beginSizeDrag(10f, 1f)
        assertTrue(keyboard.release(Key.G, time = 120))
        assertTrue(keyboard.release(Key.G, time = 500))
        keyboard.up()
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertFalse(keyboard.holding)
    }

    @Test fun usingToolDuringShortTapStillRestoresBrushAfterContactEnds() {
        press()
        keyboard.down(StudioTool.LinearGradient)
        assertTrue(keyboard.release(Key.G, time = 110, nativeTime = epoch + 10))
        assertEquals(StudioTool.LinearGradient, state.tool)
        keyboard.up()
        assertEquals(StudioTool.Brush, state.tool)
        assertFalse(keyboard.holding)
    }

    @Test fun invalidPairsFallBackToBothDispatchTimesWithoutMixingClocks() {
        val pairs = listOf(null to epoch, epoch to null, 0L to epoch, epoch to -1L, epoch to epoch - 1)
        for ((start, end) in pairs) {
            press(start)
            assertTrue(keyboard.release(Key.G, time = 600, nativeTime = end))
            assertEquals(StudioTool.Brush, state.tool)
            press(start)
            assertTrue(keyboard.release(Key.G, time = 120, nativeTime = end))
            assertEquals(StudioTool.LinearGradient, state.tool)
            state.tool = StudioTool.Brush
        }
    }

    @Test fun shiftGUsesAwtTimesEvenIfShiftIsReleasedFirst() {
        val canvas = Canvas()
        fun send(down: Boolean, at: Long) {
            val id = if (down) AwtKeyEvent.KEY_PRESSED else AwtKeyEvent.KEY_RELEASED
            val modifiers = if (down) InputEvent.SHIFT_DOWN_MASK else 0
            val native = AwtKeyEvent(canvas, id, at, modifiers, AwtKeyEvent.VK_G, 'G')
            val type = if (down) KeyEventType.KeyDown else KeyEventType.KeyUp
            val event = KeyEvent(Key.G, type, isShiftPressed = down, nativeEvent = native)
            assertEquals(at, event.temporaryToolTime)
            assertTrue(studioKey(state, event, false, { fail() }) { fail() })
        }
        send(true, epoch)
        assertEquals(StudioTool.LinearGradient, state.tool)
        send(false, epoch + 300)
        assertEquals(StudioTool.Brush, state.tool)
        send(true, epoch + 500)
        send(false, epoch + 500)
        assertEquals(StudioTool.LinearGradient, state.tool)
    }
}
