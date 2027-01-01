// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.CanvasViewportTransform
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.studio.TransformFrame.Handle
import kotlin.test.*

class CanvasTransformFrameTest {
    private val size = IntSize(800, 600)
    private val source = CanvasArea(140, 110, 120, 80)

    private fun eachView(test: (StudioViewport) -> Unit) {
        for (flipX in listOf(false, true)) for (flipY in listOf(false, true)) {
            val viewport = StudioViewport()
            viewport.resize(size.width, size.height, 400, 300, fitToEdges = true)
            viewport.applyGesture(CanvasViewportTransform(1.25f, 29f, 13f, -17f))
            if (flipX) viewport.mirror()
            if (flipY) viewport.mirror(vertical = true)
            test(viewport)
        }
    }

    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, .001f)
        assertEquals(expected.y, actual.y, .001f)
    }

    @Test fun signedLayerScaleAndRotationPrecedeTheViewTransform() = eachView { view ->
        val plan = StudioTransform(12f, -8f, -1.25f, 1.5f, 90f)
        val frame = CanvasTransformFrame(view, source, plan, size, 1f)
        assertEquals(2.5f, frame.fit)
        assertPoint(view.docToScreen(Offset(212f, 142f)), frame.center)
        assertEquals(Handle.Pivot, frame.hit(frame.center))
        assertEquals(Handle.Move, frame.hit(frame.center + Offset(22f, 0f)))
        val corners = listOf(Offset(272f, 217f), Offset(272f, 67f), Offset(152f, 67f), Offset(152f, 217f))
        for (i in corners.indices) {
            val corner = view.docToScreen(corners[i])
            assertPoint(corner, frame.corners[i])
            assertEquals(i, frame.hit(corner).ordinal)
            val next = view.docToScreen(corners[(i + 1) % 4])
            assertEquals(i + 4, frame.hit((corner + next) * .5f).ordinal)
        }

        val right = view.docToScreen(Offset(212f, 67f))
        val edge = frame.drag(Handle.Right, right, view.docToScreen(Offset(212f, 52f)), true, false, null)
        assertEquals(-1.5f, edge.scaleX, .001f)
        assertEquals(1.5f, edge.scaleY, .001f)
        val to = view.docToScreen(Offset(242f, 52f))
        val free = frame.drag(Handle.TopRight, frame.corners[1], to, false, false, null)
        assertEquals(-1.5f, free.scaleX, .001f)
        assertEquals(.75f, free.scaleY, .001f)
        val locked = frame.drag(Handle.TopRight, frame.corners[1], to, true, false, null)
        assertEquals(-.625f, locked.scaleX, .001f)
        assertEquals(.75f, locked.scaleY, .001f)
    }

    @Test fun mirroredViewKeepsClockwiseRotationAndSnapInDocumentSpace() = eachView { view ->
        val frame = CanvasTransformFrame(view, source, StudioTransform(), size, 1f)
        assertEquals(Handle.Rotate, frame.hit(frame.knob))
        assertEquals(38f, (frame.controls.rotationAnchor - frame.knob).getDistance(), .001f)
        fun rotate(y: Float, snap: Boolean) = frame.drag(
            Handle.Rotate, frame.knob, view.docToScreen(Offset(260f, y)), true, snap, null,
        ).rotation
        assertEquals(90f, rotate(150f, false), .001f)
        assertTrue(rotate(155f, false) in 94f..95f)
        assertEquals(90f, rotate(155f, true))
        val slot = frame.controls.rotationHandle
        val rotated = CanvasTransformFrame(view, source, StudioTransform(rotation = 175f), size, 1f, slot)
        assertEquals(slot, rotated.controls.rotationHandle)
    }

    @Test fun translationSnapsToDocumentAxesCenterAndRotatedGridAfterViewMirroring() = eachView { view ->
        val bounds = CanvasArea(100, 70, 120, 80)
        val frame = CanvasTransformFrame(view, bounds, StudioTransform(), size, 1f)
        fun move(x: Float, y: Float, guide: DrawingGuideConfig? = null): Offset {
            val point = view.docToScreen(Offset(160f + x, 110f + y))
            val plan = frame.drag(Handle.Move, frame.center, point, true, true, guide)
            return Offset(plan.tx, plan.ty)
        }
        // At 2.5 screen pixels per document pixel, the ten-pixel snap radius spans four document pixels.
        assertPoint(Offset(40f, 0f), move(37f, 1f))
        assertPoint(Offset(35f, 0f), move(35f, 1f))
        assertPoint(Offset(40f, 40f), move(38f, 40f))
        val grid = DrawingGuideConfig(mode = GuideMode.GRID_2D, gridSize = 40f, gridRotationDeg = 45f)
        assertPoint(Offset(68.28427f, 68.28427f), move(67f, 65f, grid))
    }

    @Test fun pointerDownFreezesTheViewAndRejectsNonFiniteOrUnmeasuredDrags() = eachView { view ->
        val plan = StudioTransform(tx = 8f, ty = -3f)
        val frame = CanvasTransformFrame(view, source, plan, size, 1f)
        val end = view.docToScreen(Offset(225f, 140f))
        view.pan(70f, -87f)
        view.mirror()
        view.rotate(true)
        view.zoom(true)
        val moved = frame.drag(Handle.Move, frame.center, end, true, false, null)
        assertPoint(Offset(25f, -10f), Offset(moved.tx, moved.ty))
        assertEquals(plan, frame.drag(Handle.Move, frame.center, Offset.Infinite, true, false, null))
        val empty = CanvasTransformFrame(StudioViewport(), source, plan, IntSize.Zero, 1f)
        assertEquals(plan, empty.drag(Handle.Move, Offset.Zero, end, true, false, null))
    }

    @Test fun numericEditorCopiesThePlanAndOptionsWithoutSharingUndoOrInvalidInput() {
        val draft = TransformDraft()
        draft.constrain(false)
        draft.snap = true
        draft.update(StudioTransform(tx = 3f, scaleX = -1.5f, nearest = true))
        val editor = TransformDraft(draft)
        assertEquals(draft.value, editor.value)
        assertFalse(editor.locked)
        assertTrue(editor.snap)
        assertFalse(editor.canUndo)
        editor.edit(TransformField.X, "-")
        editor.snap = false
        assertFalse(editor.valid)
        assertTrue(draft.valid && draft.snap && draft.canUndo)
        draft.undo()
        assertEquals(StudioTransform(), draft.value)
        assertEquals(3f, editor.value.tx)
    }
}
