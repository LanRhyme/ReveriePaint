// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.awt.AWTEvent
import java.awt.Component
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import javax.swing.SwingUtilities

/** Route a physical Escape press to just one level, even if the first press opens or closes a popup. */
internal class DesktopEscapeKey(private val belongsToWindow: (Component) -> Boolean) : KeyEventDispatcher {
    private var pressed = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.VK_ESCAPE || !belongsToWindow(event.component)) return false
        when (event.id) {
            KeyEvent.KEY_RELEASED -> pressed = false
            KeyEvent.KEY_PRESSED -> {
                if (pressed) return true
                pressed = true
            }
        }
        return false
    }

    fun focusLost(opposite: Component?) {
        // A release outside this window may never reach our dispatcher.
        if (opposite == null || !belongsToWindow(opposite)) pressed = false
    }
}

internal fun Window.installEscapeKey(): AutoCloseable {
    fun owns(component: Component): Boolean {
        var target = component as? Window ?: SwingUtilities.getWindowAncestor(component)
        while (target != null) {
            if (target === this) return true
            target = target.owner
        }
        return false
    }
    val escape = DesktopEscapeKey(::owns)
    val focus = AWTEventListener { event ->
        if (event is WindowEvent && event.id == WindowEvent.WINDOW_LOST_FOCUS && owns(event.window)) {
            escape.focusLost(event.oppositeWindow)
        }
    }
    val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    manager.addKeyEventDispatcher(escape)
    toolkit.addAWTEventListener(focus, AWTEvent.WINDOW_FOCUS_EVENT_MASK)
    return AutoCloseable {
        toolkit.removeAWTEventListener(focus)
        manager.removeKeyEventDispatcher(escape)
    }
}
