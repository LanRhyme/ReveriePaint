// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.model.TransformMode
import com.reverie.paint.model.TransformModifier
import com.reverie.paint.model.TransformModifiers

/** A key event can arrive between two pointer samples. Both streams own one geometry and one undo step. */
internal class StudioTransformInput(private val draft: TransformDraft, val copyOnly: Boolean) {
    private class Active(
        val frame: TransformFrame,
        val drag: PaintingTransformDrag,
        var published: StudioTransform,
    )

    private var active: Active? = null
    private val keys = TransformModifiers()
    val published get() = active?.published
    var operation by mutableStateOf<TransformOperation?>(null)
        private set
    var centered by mutableStateOf(false)
        private set

    fun key(event: KeyEvent): Boolean {
        val key = when (event.key) {
            Key.CtrlLeft -> TransformModifier.ControlLeft
            Key.CtrlRight -> TransformModifier.ControlRight
            Key.AltLeft -> TransformModifier.AltLeft
            Key.AltRight -> TransformModifier.AltRight
            Key.ShiftLeft -> TransformModifier.ShiftLeft
            Key.ShiftRight -> TransformModifier.ShiftRight
            else -> return false
        }
        if (event.type != KeyEventType.KeyDown && event.type != KeyEventType.KeyUp) return false
        keys.report(event.isCtrlPressed, event.isAltPressed, event.isShiftPressed)
        keys.change(key, event.type == KeyEventType.KeyDown)
        active?.let { update(it, it.drag.last) }
        return true
    }

    fun begin(frame: TransformFrame, drag: PaintingTransformDrag, modifiers: PointerKeyboardModifiers) {
        val current = Active(frame, drag, draft.value)
        active = current
        read(modifiers)
        update(current, drag.down)
    }

    fun move(point: Offset, modifiers: PointerKeyboardModifiers) {
        val current = active ?: return
        read(modifiers)
        update(current, current.frame.toDocument(point))
    }

    private fun read(modifiers: PointerKeyboardModifiers) {
        keys.report(modifiers.isCtrlPressed, modifiers.isAltPressed, modifiers.isShiftPressed)
    }

    private fun update(current: Active, point: Offset) {
        if (current.published != draft.value) return
        val next = current.drag.update(
            point, draft.mode == TransformMode.STANDARD, draft.snap,
            keys.ctrl, keys.alt, keys.shift,
        )
        operation = current.drag.operation
        centered = current.drag.centered
        current.published = current.frame.placed(next)
        draft.update(current.published)
    }

    fun finish() {
        active = null
        operation = null
        centered = false
        keys.endMotion()
    }

    fun clearKeys() = keys.clear()
}
