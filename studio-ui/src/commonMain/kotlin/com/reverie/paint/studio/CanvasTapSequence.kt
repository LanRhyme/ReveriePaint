// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.workspace.DockItem
import kotlin.time.TimeSource

/** A double tap is timed between the final lifts. A bound single tap always wins immediately. */
internal class CanvasTapSequence(private val state: StudioState) {
    private val slide = CanvasBrushSlide(state)
    var hold: CanvasMultiHold? = null
        private set
    var captured = false
        private set
    private var contact: CanvasMultiTap? = null
    val awaitingPairMotion get() = contact?.awaitingPairMotion == true
    private var bindings: GestureConfig? = null
    private var previous = 0
    private var previousUp = 0L

    fun cancel() {
        hold = null
        contact?.cancel()
        contact = null
        bindings = null
        previous = 0
    }

    fun begin(config: GestureConfig?) {
        captured = false
        if (config == null) return cancel()
        if (config != bindings) cancel()
        bindings = config
        hold = null
        contact = CanvasMultiTap(slide)
    }

    fun update(event: PointerEvent, density: Float, config: GestureConfig): GestureAction? {
        if (config != bindings) {
            cancel()
            return null
        }
        val group = contact ?: return null
        // A running history gesture may only stop. It cannot turn into a slide or a new tap.
        val repeating = hold?.takeIf { it.repeating }
        if (repeating != null && event.changes.size != repeating.fingers) {
            cancel()
            return null
        }
        val count = group.update(event, density)
        if (repeating != null && group.holdingCount != repeating.fingers) {
            cancel()
            return null
        }
        if (event.changes.size >= 3) captured = true
        if (event.changes.any { it.pressed }) {
            val fingers = group.holdingCount
            if (hold?.fingers != fingers) {
                hold = holdAction(fingers, config)?.let { CanvasMultiHold(fingers, it) }
            }
            return null
        }
        hold = null
        contact = null
        if (group.releaseTrigger != null) {
            cancel()
            return group.releaseTrigger?.let(config::getActionForTrigger)
        }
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

    private fun holdAction(fingers: Int, config: GestureConfig): GestureAction? {
        if (fingers !in 2..3) return null
        val pair = fingers == 2
        val trigger = if (pair) GestureTrigger.TWO_FINGER_LONG_PRESS else GestureTrigger.THREE_FINGER_LONG_PRESS
        if (!config.isTapConflict(trigger)) return config.getActionForTrigger(trigger)
        if (!state.sampling.continuousUndo) return null
        val tap = if (pair) GestureTrigger.TWO_FINGER_TAP else GestureTrigger.THREE_FINGER_TAP
        val history = if (pair) GestureAction.UNDO else GestureAction.REDO
        return history.takeIf { config.getActionForTrigger(tap) == it }
    }

    fun fireHold(timer: CanvasMultiHold, input: CanvasInput, execute: (Command) -> Unit) {
        if (timer !== hold) return
        val group = contact ?: return cancel()
        val action = timer.action
        val config = state.sampling.multiFinger
        if (!state.acceptsCanvasGesture || config != bindings || holdAction(group.holdingCount, config) != action) {
            return cancel()
        }
        previous = 0
        captured = true
        slide.finish()
        val command = when (action) {
            GestureAction.UNDO -> Command.Undo
            GestureAction.REDO -> Command.Redo
            else -> null
        }
        if (command == null) {
            cancel()
            state.dispatchCanvasTap(action, input, execute, group.anchor)
        } else {
            if (!state.available(command)) return cancel()
            if (state.canShowUndoBar) state.history.session.requestShow()
            timer.repeat()
            execute(command)
        }
    }
}

internal class CanvasMultiHold(val fingers: Int, val action: GestureAction) {
    private var start = TimeSource.Monotonic.markNow()
    private var delay = if (action == GestureAction.UNDO) 560L else 420L
    val repeating get() = delay <= 260L
    val remaining get() = delay - start.elapsedNow().inWholeMilliseconds

    fun repeat() {
        delay = if (delay > 260L) 260L else 120L
        start = TimeSource.Monotonic.markNow()
    }
}

private val StudioState.acceptsCanvasGesture get() = !busy && !touchDisabled && !quickShape.active &&
    !typography.active && !gradientDraft.active && !lasso.active

internal fun StudioState.dispatchCanvasTap(
    action: GestureAction, input: CanvasInput, execute: (Command) -> Unit, anchor: Offset? = null,
) {
    if (!acceptsCanvasGesture) return
    when (action) {
        GestureAction.UNDO -> execute(Command.Undo)
        GestureAction.REDO -> execute(Command.Redo)
        GestureAction.FULLSCREEN -> toggleZenMode()
        GestureAction.QUICK_MENU -> openCanvasMenu(input, anchor)
        GestureAction.EYEDROPPER -> showPanel(DockItem.COLOR)
        GestureAction.CLEAR_LAYER -> execute(Command.Clear)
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
