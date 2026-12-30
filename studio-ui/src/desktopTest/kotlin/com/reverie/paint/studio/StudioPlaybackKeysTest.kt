// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.input.key.*
import com.reverie.paint.model.AnimationPlaybackMode.*
import kotlin.test.*

class StudioPlaybackKeysTest {
    private val state = StudioState().apply {
        shortcuts = StudioShortcuts.decode("anim_first\tF2\nanim_last\tF3\nanim_play_pause\tF4\nanim_loop\tF5")
    }
    private val cursor = PlaybackCursor(4)
    private val keys = PlaybackKeys(state, cursor)

    private fun press(key: Key) {
        assertTrue(keys.handle(KeyEvent(key, KeyEventType.KeyDown)))
        assertTrue(keys.handle(KeyEvent(key, KeyEventType.KeyUp)))
    }

    @Test fun seeksPauseThePreviewAndNeverDispatchPaintingCommands() {
        val original = state.document
        press(Key.F3)
        assertEquals(3, cursor.position)
        assertFalse(cursor.playing)
        press(Key.Period)
        assertEquals(3, cursor.position)
        press(Key.Comma)
        assertEquals(2, cursor.position)
        press(Key.F2)
        press(Key.Comma)
        assertEquals(0, cursor.position)
        press(Key.Period)
        assertEquals(1, cursor.position)
        assertFalse(keys.handle(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
        assertFalse(keys.handle(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
        assertSame(original, state.document)
    }

    @Test fun playbackTogglesOnlyOncePerPressAndRestartHonorsTheCurrentMode() {
        repeat(3) { assertTrue(keys.handle(KeyEvent(Key.F4, KeyEventType.KeyDown))) }
        assertFalse(cursor.playing)
        assertTrue(keys.handle(KeyEvent(Key.F4, KeyEventType.KeyUp)))
        press(Key.F5)
        assertEquals(PING_PONG, state.flipbook.mode)
        press(Key.F5)
        assertEquals(ONCE, state.flipbook.mode)
        press(Key.F3)
        press(Key.F4)
        assertEquals(0, cursor.position)
        assertTrue(cursor.playing)
        press(Key.F5)
        assertEquals(LOOP, state.flipbook.mode)
        assertTrue(cursor.playing)
    }
}
