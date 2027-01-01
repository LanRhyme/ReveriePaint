/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.MAX_TRANSFORM_SIZE
import com.reverie.paint.studio.MIN_TRANSFORM_SCALE
import com.reverie.paint.studio.TransformHandle
import com.reverie.paint.studio.TransformOperation
import com.reverie.paint.studio.TransformValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FreeTransformDragTest {
    private val bounds = Rect(10f, 20f, 110f, 100f)
    private val state = TransformState().apply {
        reset(this@FreeTransformDragTest.bounds)
        mode = TransformMode.FREE
    }
    private val session = TransformSessionState().apply {
        bindHooks({}, state = state) { state.popGestureUndo() }
    }
    private val ctrl = KeyEvent.KEYCODE_CTRL_LEFT
    private val alt = KeyEvent.KEYCODE_ALT_LEFT
    private val shift = KeyEvent.KEYCODE_SHIFT_LEFT

    private fun key(code: Int, down: Boolean = true, meta: Int = 0) {
        assertTrue(session.handleTransformKey(code, down, meta, false))
    }

    private fun point(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0.001f)
        assertEquals(expected.y, actual.y, 0.001f)
    }

    private fun begin(
        handle: Int,
        down: Offset = tfHandles(state)[handle],
        outside: Boolean = false,
        copyOnly: Boolean = false,
    ): FreeTransformDrag {
        state.captureGestureStart()
        state.handle = handle
        state.dragStart = down
        return FreeTransformDrag(state, outside, copyOnly, 500, 500, 3f, null).also {
            state.freeDrag = it
            it.update()
        }
    }

    private fun end() {
        state.pushGestureUndo()
        state.finishDrag()
    }

    @Test
    fun `shift inverts aspect lock immediately without moving the pointer or accumulating edits`() {
        begin(2).update(Offset(160f, 108f))
        point(bounds.topLeft, tfHandles(state)[0])
        point(Offset(160f, 108f), tfHandles(state)[2])
        key(shift)
        assertEquals(TransformOperation.UNIFORM, state.operation)
        point(Offset(160f, 140f), tfHandles(state)[2])
        key(shift, false, KeyEvent.META_SHIFT_ON)
        point(Offset(160f, 108f), tfHandles(state)[2])
        end()
        assertTrue(state.popGestureUndo())
        assertFalse(state.popGestureUndo())
        state.mode = TransformMode.STANDARD
        begin(2).update(Offset(160f, 108f))
        assertEquals(state.scaleX, state.scaleY, 0f)
        key(shift)
        assertEquals(1.1f, state.scaleY, 0.001f)
        point(bounds.topLeft, tfHandles(state)[0])
    }

    @Test
    fun `dragged pivot anchors alt shift scale and 15 degree exterior rotation`() {
        val pivot = Offset(35f, 40f)
        begin(TransformHandle.PIVOT, bounds.center).update(pivot)
        end()
        point(pivot, state.pose.reference)
        assertFalse(session.needsAffineCommit(state))
        key(alt)
        key(shift)
        begin(2).update(Offset(185f, 104f))
        assertTrue(state.centered)
        point(pivot, state.pose.reference)
        point(Offset(-15f, 0f), tfHandles(state)[0])
        assertEquals(2f, state.scaleY, 0.001f)
        state.cancelDrag()
        key(alt, false)
        begin(TransformHandle.MOVE, pivot + Offset(200f, 0f), outside = true)
            .update(pivot + Offset(200f, 100f))
        assertEquals(30f, state.rotation, 0.001f)
        point(pivot, state.pose.reference)
        key(shift, false)
        assertEquals(TransformOperation.MOVE, state.operation)
        assertEquals(0f, state.rotation, 0f)
        state.cancelDrag()
        assertTrue(state.popGestureUndo())
        point(bounds.center, state.pose.reference)
    }

    @Test
    fun `rotation knob switches between snapped and continuous angles at rest`() {
        begin(TransformHandle.ROTATE, Offset(160f, 60f)).update(Offset(160f, 100f))
        assertEquals(21.80141f, state.rotation, 0.001f)
        key(shift)
        assertEquals(15f, state.rotation, 0f)
        key(shift, false)
        assertEquals(21.80141f, state.rotation, 0.001f)
        point(bounds.center, state.pose.reference)
    }

    @Test
    fun `ctrl moves a single corner and every modifier change is recomputed from down`() {
        val q = tfHandles(state)
        begin(0).update(Offset(25f, 24f))
        key(ctrl)
        assertTrue(state.usesQuad)
        assertEquals(TransformMode.FREE, state.mode)
        point(Offset(25f, 24f), tfHandles(state)[0])
        for (i in 1..3) point(q[i], tfHandles(state)[i])
        key(alt)
        point(Offset(95f, 96f), tfHandles(state)[2])
        point(bounds.center, state.pose.reference)
        key(shift)
        assertEquals(TransformOperation.PERSPECTIVE, state.operation)
        val trapezoid = tfHandles(state)
        assertEquals(25f, trapezoid[0].x, 0.001f)
        assertEquals(95f, trapezoid[1].x, 0.001f)
        assertTrue(trapezoid[2].x > q[2].x)
        assertEquals(trapezoid[0].y, trapezoid[1].y, 0.001f)
        point(bounds.center, state.pose.reference)
        key(ctrl, false)
        assertFalse(state.usesQuad)
        assertEquals(TransformOperation.UNIFORM, state.operation)
        key(ctrl)
        assertEquals(trapezoid, tfHandles(state))
        end()
        assertTrue(state.popGestureUndo())
        assertFalse(state.usesQuad)
        assertEquals(q, tfHandles(state))
        assertFalse(state.popGestureUndo())
    }

    @Test
    fun `ctrl and ctrl shift skew each edge parallel to the opposite edge in a rotated reflected frame`() {
        state.scaleX = -1.25f
        state.scaleY = 0.9f
        state.rotation = 33f
        key(ctrl)
        for (i in 0..3) {
            key(shift, i % 2 == 0)
            val q = tfHandles(state)
            val mid = (q[i] + q[(i + 1) % 4]) * 0.5f
            val delta = (q[(i + 1) % 4] - q[i]) * 0.2f
            begin(4 + i, mid).update(mid + delta)
            val moved = tfHandles(state)
            assertEquals(TransformOperation.SHEAR, state.operation)
            point(q[i] + delta, moved[i])
            point(q[(i + 1) % 4] + delta, moved[(i + 1) % 4])
            for (j in 2..3) point(q[(i + j) % 4], moved[(i + j) % 4])
            end()
        }
        assertTrue(abs(state.shape.shearX) > 0.001f || abs(state.shape.shearY) > 0.001f)
    }

    @Test
    fun `pivot survives centered distort and vertical perspective before one gesture rollback`() {
        val pivot = Offset(40f, 55f)
        begin(TransformHandle.PIVOT, bounds.center).update(pivot)
        end()
        key(ctrl)
        key(alt)
        val drag = begin(2)
        drag.update(Offset(112f, 115f))
        point(Offset(112f, 115f), tfHandles(state)[2])
        point(pivot, state.pose.reference)
        key(shift)
        assertEquals(115f, tfHandles(state)[2].y, 0.001f)
        point(pivot, state.pose.reference)
        val projected = state.pose
        drag.update(Offset(Float.NaN, 100f))
        assertEquals(projected, state.pose)
        state.cancelDrag()
        point(pivot, state.pose.reference)
        assertFalse(state.usesQuad)
        assertEquals(null, state.operation)
    }

    @Test
    fun `a distorted frame supports later moves rotation resizing and undo`() {
        key(ctrl)
        begin(1).update(Offset(95f, 10f))
        end()
        key(ctrl, false)
        val warped = tfHandles(state)
        begin(TransformHandle.MOVE, bounds.center).update(bounds.center + Offset(42f, 7f))
        end()
        for (i in warped.indices) point(warped[i] + Offset(42f, 7f), tfHandles(state)[i])
        val pivot = state.pose.reference
        state.setValue(TransformValue.ROTATION, 90f)
        state.setValue(TransformValue.WIDTH, 135f)
        point(pivot, state.pose.reference)
        assertTrue(state.usesQuad)
        repeat(3) { assertTrue(state.popGestureUndo()) }
        assertEquals(warped, tfHandles(state))
    }

    @Test
    fun `numeric fields match affine mapping preserve signs and ignore invalid numbers`() {
        state.scaleX = -1f
        state.mode = TransformMode.STANDARD
        state.setValue(TransformValue.WIDTH, 200f)
        assertEquals(-2f, state.scaleX, 0f)
        assertEquals(160f, state.pose.value(TransformValue.HEIGHT), 0f)
        state.mode = TransformMode.FREE
        state.setValue(TransformValue.HEIGHT, 40f)
        state.setValue(TransformValue.X, -5.5f)
        state.setValue(TransformValue.Y, 33f)
        state.setValue(TransformValue.SHEAR_X, 45f)
        state.setValue(TransformValue.SHEAR_Y, -45f)
        state.setValue(TransformValue.ROTATION, 90f)
        point(Offset(-5.5f, 33f), state.pose.reference)
        point(Offset(100f, 100f), state.pose.linear(Offset(-50f, 0f)))
        point(Offset(-50f, 40f), state.pose.inverseDelta(state.pose.linear(Offset(-50f, 40f))))
        val before = state.pose
        state.setValue(TransformValue.WIDTH, 0f)
        state.setValue(TransformValue.X, Float.NaN)
        state.setValue(TransformValue.ROTATION, Float.POSITIVE_INFINITY)
        assertEquals(before, state.pose)
        state.reset(this@FreeTransformDragTest.bounds)
        state.setValue(TransformValue.SHEAR_Y, 30f)
        assertTrue(session.needsAffineCommit(state))
    }

    @Test
    fun `locking a stretched mirrored frame preserves the ratio at both size limits`() {
        state.scaleX = -2f
        state.scaleY = 0.5f
        state.switchMode(TransformMode.STANDARD)
        state.setValue(TransformValue.WIDTH, 0.01f)
        assertEquals(MIN_TRANSFORM_SCALE, state.scaleY, 0.0001f)
        assertEquals(-4f, state.scaleX / state.scaleY, 0.0001f)
        state.setValue(TransformValue.HEIGHT, 100_000f)
        assertEquals(MAX_TRANSFORM_SIZE, state.pose.value(TransformValue.WIDTH), 0.01f)
        assertEquals(-4f, state.scaleX / state.scaleY, 0.0001f)
        val q = tfHandles(state)
        begin(2).update(q[0])
        assertEquals(-4f, state.scaleX / state.scaleY, 0.0001f)
        point(q[0], tfHandles(state)[0])
    }

    @Test
    fun `aspect mode changes retain the quad and undo while separate modes release held modifiers`() {
        key(ctrl)
        begin(1).update(Offset(95f, 10f))
        end()
        val warped = tfHandles(state)
        state.switchMode(TransformMode.STANDARD)
        assertEquals(warped, tfHandles(state))
        assertTrue(state.popGestureUndo())
        assertFalse(state.usesQuad)
        begin(2).update(Offset(130f, 107f))
        assertEquals(TransformOperation.DISTORT, state.operation)
        state.switchMode(TransformMode.PERSPECTIVE)
        assertFalse(state.modifierKeys.ctrl)
        assertEquals(null, state.freeDrag)
        assertFalse(session.handleTransformKey(ctrl, false, 0, false))
        state.switchMode(TransformMode.FREE)
        assertFalse(state.usesQuad)
        begin(2).update(Offset(130f, 107f))
        assertEquals(TransformOperation.SCALE, state.operation)
    }

    @Test
    fun `copy only cannot silently change the source with projective transforms`() {
        key(ctrl)
        begin(1, copyOnly = true).update(Offset(92f, 12f))
        assertEquals(TransformOperation.COPY_RESTRICTED, state.operation)
        assertFalse(state.usesQuad)
        key(alt)
        key(shift)
        assertFalse(state.usesQuad)
        key(ctrl, false)
        assertTrue(session.needsAffineCommit(state))
    }

    @Test
    fun `degenerate or folded geometry is rejected and both sides of the keyboard are tracked`() {
        val original = state.pose
        key(ctrl)
        key(KeyEvent.KEYCODE_CTRL_RIGHT)
        key(ctrl, false)
        assertTrue(state.modifierKeys.ctrl)
        begin(0).update(bounds.bottomRight)
        assertEquals(original, state.pose)
        key(KeyEvent.KEYCODE_CTRL_RIGHT, false)
        assertFalse(state.modifierKeys.ctrl)
        state.cancelDrag()
        state.modifierKeys.motion(KeyEvent.META_ALT_ON or KeyEvent.META_SHIFT_ON)
        assertTrue(state.modifierKeys.alt && state.modifierKeys.shift)
        state.reset(Rect.Zero)
        assertFalse(state.modifierKeys.alt || state.modifierKeys.shift)
        begin(0).update(Offset(10f, 10f))
        assertEquals(1f, state.scaleX, 0f)
    }

    @Test
    fun `enter numpad enter and escape respect active sessions key repeats and hook disposal`() {
        var committed = 0
        var cancelled = 0
        val cancel: () -> Unit = { cancelled++ }
        session.bindHooks(cancel, state = state, commit = { committed++ }) { false }
        for (code in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_ESCAPE)) {
            key(code)
            assertTrue(session.handleTransformKey(code, true, 0, true))
            key(code, false)
        }
        assertEquals(2, committed)
        assertEquals(1, cancelled)
        assertFalse(session.handleTransformKey(KeyEvent.KEYCODE_Z, true, KeyEvent.META_CTRL_ON, false))
        session.unbindHooks(cancel)
        assertFalse(session.handleTransformKey(KeyEvent.KEYCODE_ENTER, true, 0, false))
    }
}
