/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.KeyEvent
import com.reverie.paint.model.DragAction

/** Alt or Ctrl+Alt can predate the frame, e.g. when changing tools with the keyboard. */
internal fun PaintViewModel.prepareTransformShortcuts() {
    if (shortcutInput.action == DragAction.PICK || shortcutInput.action == DragAction.SIZE) {
        shortcutInput.drag.reset()
        syncShortcutDrag()
    }
}

/** Some pens provide only motion metadata, while external tablets may omit it entirely. */
internal class TransformModifierKeys {
    private var held = 0
    private var reported = 0
    val shift get() = (held or reported) and KeyEvent.META_SHIFT_MASK != 0
    val ctrl get() = (held or reported) and KeyEvent.META_CTRL_MASK != 0
    val alt get() = (held or reported) and KeyEvent.META_ALT_MASK != 0

    fun motion(metaState: Int) {
        reported = metaState
    }

    fun change(code: Int, down: Boolean, metaState: Int): Boolean {
        val side = when (code) {
            KeyEvent.KEYCODE_CTRL_LEFT -> KeyEvent.META_CTRL_LEFT_ON
            KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.META_CTRL_RIGHT_ON
            KeyEvent.KEYCODE_ALT_LEFT -> KeyEvent.META_ALT_LEFT_ON
            KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.META_ALT_RIGHT_ON
            KeyEvent.KEYCODE_SHIFT_LEFT -> KeyEvent.META_SHIFT_LEFT_ON
            KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.META_SHIFT_RIGHT_ON
            else -> return false
        }
        held = if (down) held or side else held and side.inv()
        // On key-up the generic bit may still describe the old chord. Keep the other physical side.
        val group = when {
            side and KeyEvent.META_CTRL_MASK != 0 -> KeyEvent.META_CTRL_MASK
            side and KeyEvent.META_ALT_MASK != 0 -> KeyEvent.META_ALT_MASK
            else -> KeyEvent.META_SHIFT_MASK
        }
        reported = metaState and group.inv()
        return true
    }

    fun clear() {
        held = 0
        reported = 0
    }
}

internal fun TransformSessionState.handleTransformKey(
    code: Int,
    down: Boolean,
    metaState: Int,
    repeat: Boolean,
): Boolean {
    val state = frameState?.takeIf { it.active } ?: return false
    when (code) {
        KeyEvent.KEYCODE_ESCAPE -> if (down && !repeat) cancelHook?.invoke()
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (down && !repeat) commitHook?.invoke()
        else -> {
            if (!state.hasFrame || !state.modifierKeys.change(code, down, metaState)) return false
            state.freeDrag?.update()
        }
    }
    return true
}
