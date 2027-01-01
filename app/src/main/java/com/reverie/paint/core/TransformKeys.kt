/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.KeyEvent
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.TransformModifier
import com.reverie.paint.model.TransformModifiers

/** Alt or Ctrl+Alt can predate the frame, e.g. when changing tools with the keyboard. */
internal fun PaintViewModel.prepareTransformShortcuts() {
    if (shortcutInput.action == DragAction.PICK || shortcutInput.action == DragAction.SIZE) {
        shortcutInput.drag.reset()
        syncShortcutDrag()
    }
}

internal fun TransformModifiers.motion(metaState: Int) {
    report(
        metaState and KeyEvent.META_CTRL_MASK != 0,
        metaState and KeyEvent.META_ALT_MASK != 0,
        metaState and KeyEvent.META_SHIFT_MASK != 0,
    )
}

private fun TransformModifiers.change(code: Int, down: Boolean, metaState: Int): Boolean {
    val key = when (code) {
        KeyEvent.KEYCODE_CTRL_LEFT -> TransformModifier.ControlLeft
        KeyEvent.KEYCODE_CTRL_RIGHT -> TransformModifier.ControlRight
        KeyEvent.KEYCODE_ALT_LEFT -> TransformModifier.AltLeft
        KeyEvent.KEYCODE_ALT_RIGHT -> TransformModifier.AltRight
        KeyEvent.KEYCODE_SHIFT_LEFT -> TransformModifier.ShiftLeft
        KeyEvent.KEYCODE_SHIFT_RIGHT -> TransformModifier.ShiftRight
        else -> return false
    }
    motion(metaState)
    change(key, down)
    return true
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
