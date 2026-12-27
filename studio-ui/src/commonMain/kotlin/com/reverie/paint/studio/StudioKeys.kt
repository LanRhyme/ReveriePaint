// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.*

/** Call only from the studio window. Text input, dialogs and active strokes own their keystrokes. */
fun studioKey(
    state: StudioState,
    event: KeyEvent,
    drawing: Boolean,
    cancel: () -> Unit,
    execute: (Command) -> Unit,
): Boolean {
    if (event.key == Key.Spacebar && event.type == KeyEventType.KeyUp && state.handHeld) {
        state.handHeld = false
        return true
    }
    if (state.editingText || event.type != KeyEventType.KeyDown || event.isAltPressed || event.isMetaPressed) {
        return false
    }
    if (event.key == Key.Spacebar && !event.isCtrlPressed) {
        state.handHeld = true
        return true
    }
    if (event.key == Key.Escape && drawing) {
        cancel()
        return true
    }
    if (drawing || state.busy) return false
    val key = event.studioChord() ?: return false
    val action = state.shortcuts.owner(key) ?: return false
    state.activate(action, execute)
    return true
}

internal fun StudioState.activate(action: StudioAction, execute: (Command) -> Unit) {
    when (action) {
        is Command -> {
            // A pending stroke can produce a new undo entry before the next UI snapshot.
            if (action == Command.Undo || action == Command.Redo || available(action)) execute(action)
        }
        is StudioTool -> tool = action
        InkAction.Swap -> selectColor(previousColor)
        InkAction.Smaller -> resizeTip(1f / 1.2f)
        InkAction.Larger -> resizeTip(1.2f)
    }
}
