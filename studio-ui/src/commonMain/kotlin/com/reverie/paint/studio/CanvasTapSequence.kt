// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.pointer.PointerEvent
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger

/** A double tap is timed between the final lifts. A bound single tap always wins immediately. */
internal class CanvasTapSequence {
    private var contact: CanvasMultiTap? = null
    private var bindings: GestureConfig? = null
    private var previous = 0
    private var previousUp = 0L

    fun cancel() {
        contact = null
        bindings = null
        previous = 0
    }

    fun begin(config: GestureConfig) {
        if (config != bindings) cancel()
        bindings = config
        contact = CanvasMultiTap()
    }

    fun update(event: PointerEvent, density: Float, config: GestureConfig): GestureAction? {
        if (config != bindings) {
            cancel()
            return null
        }
        val count = contact?.update(event, density) ?: return null
        if (event.changes.any { it.pressed }) return null
        contact = null
        val single = when (count) {
            2 -> GestureTrigger.TWO_FINGER_TAP
            3 -> GestureTrigger.THREE_FINGER_TAP
            4 -> GestureTrigger.FOUR_FINGER_TAP
            else -> null
        }?.let(config::getActionForTrigger)
        if (single != null || count !in 2..3) {
            cancel()
            return single
        }
        val double = if (count == 2) GestureTrigger.TWO_FINGER_DOUBLE_TAP else GestureTrigger.THREE_FINGER_DOUBLE_TAP
        val action = config.getActionForTrigger(double)
        val up = event.changes.maxOf { it.uptimeMillis }
        if (action == null || count == previous && up - previousUp in 0L..<350L) {
            cancel()
            return action
        }
        previous = count
        previousUp = up
        return null
    }
}

internal fun StudioState.dispatchCanvasTap(action: GestureAction, input: CanvasInput, execute: (Command) -> Unit) {
    if (busy || touchDisabled || quickShape.active || typography.active || gradientDraft.active || lasso.active) return
    when (action) {
        GestureAction.UNDO -> execute(Command.Undo)
        GestureAction.REDO -> execute(Command.Redo)
        GestureAction.FULLSCREEN -> toggleZenMode()
        GestureAction.QUICK_MENU -> openCanvasMenu(input, null)
        GestureAction.FLIP_CANVAS_H -> execute(Command.Mirror)
        GestureAction.FLIP_CANVAS_V -> execute(Command.FlipVertical)
        GestureAction.FIT_CANVAS -> execute(Command.Fit)
        GestureAction.RESET_ROTATION -> execute(Command.ResetRotation)
        GestureAction.TOGGLE_ERASER -> activate(InkAction.ToggleEraser, execute)
        GestureAction.LOCK_VIEW -> execute(Command.LockView)
        GestureAction.NEW_LAYER -> execute(Command.AddLayer)
        else -> Unit
    }
}
