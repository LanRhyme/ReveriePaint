// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.awt.Canvas
import java.awt.Component
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal fun escapeEvent(pressed: Boolean, target: Component = Canvas(), code: Int = KeyEvent.VK_ESCAPE) =
    KeyEvent(target, if (pressed) KeyEvent.KEY_PRESSED else KeyEvent.KEY_RELEASED, 0L, 0, code, KeyEvent.CHAR_UNDEFINED)

class DesktopEscapeKeyTest {
    @Test fun heldEscapeCannotDismissTheNewPopupOrReachThroughIt() {
        val editor = Canvas()
        val popup = Canvas()
        val escape = DesktopEscapeKey { it === editor || it === popup }
        assertFalse(escape.dispatchKeyEvent(escapeEvent(true, editor)))
        escape.focusLost(popup)
        repeat(4) { assertTrue(escape.dispatchKeyEvent(escapeEvent(true, popup))) }
        assertFalse(escape.dispatchKeyEvent(escapeEvent(false, popup)))
        assertFalse(escape.dispatchKeyEvent(escapeEvent(true, popup)))
        escape.focusLost(editor)
        assertTrue(escape.dispatchKeyEvent(escapeEvent(true, editor)))
        assertFalse(escape.dispatchKeyEvent(escapeEvent(false, editor)))
        assertFalse(escape.dispatchKeyEvent(escapeEvent(true, editor)))
    }

    @Test fun focusOutsideWindowClearsCaptureAndOtherShortcutsStillRepeat() {
        val editor = Canvas()
        val other = Canvas()
        val escape = DesktopEscapeKey { it === editor }
        assertFalse(escape.dispatchKeyEvent(escapeEvent(true, editor)))
        repeat(3) {
            assertFalse(escape.dispatchKeyEvent(escapeEvent(true, editor, KeyEvent.VK_Z)))
            assertFalse(escape.dispatchKeyEvent(escapeEvent(true, other)))
        }
        assertFalse(escape.dispatchKeyEvent(escapeEvent(false, editor, KeyEvent.VK_Z)))
        assertTrue(escape.dispatchKeyEvent(escapeEvent(true, editor)))
        escape.focusLost(other)
        assertFalse(escape.dispatchKeyEvent(escapeEvent(true, editor)))
        escape.focusLost(null)
        assertFalse(escape.dispatchKeyEvent(escapeEvent(true, editor)))
    }
}
