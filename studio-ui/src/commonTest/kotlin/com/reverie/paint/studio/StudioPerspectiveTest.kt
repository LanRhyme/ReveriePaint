// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.CanvasViewportTransform
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.TransformFrame.Handle
import kotlin.test.*

class StudioPerspectiveTest {
    private val size = IntSize(800, 600)
    private val source = CanvasArea(100, 70, 120, 80)
    private val doc = StudioDocument(400, 300, emptyList(), -1, false, false, false)
    private val box = StudioQuad.from(source)
    private val original = StudioTransform(quad = box)

    @Test fun coordinatesAreImmutableAndStrictlyConvexInEitherWinding() {
        val numbers = floatArrayOf(100f, 70f, 220f, 70f, 220f, 150f, 100f, 150f)
        assertContentEquals(numbers, box.toFloatArray())
        box.toFloatArray().fill(0f)
        assertContentEquals(numbers, box.toFloatArray())
        assertTrue(original.valid)
        assertTrue(box.map { Offset(-it.x, it.y) }.valid)
        assertTrue(box.translated(Offset(1048576f - 220f, 0f)).valid)
        for (quad in listOf(
            box.copy(topLeft = Offset.Unspecified),
            box.copy(topRight = Offset.Infinite),
            box.copy(bottomLeft = Offset(-1048577f, 1f)),
            box.copy(topRight = box.topLeft),
            box.copy(topRight = box.bottomRight, bottomRight = box.topRight),
            box.copy(topLeft = Offset(170f, 120f)),
            box.copy(topLeft = Offset(160f, 110f)),
            box.map { it / 100000f },
        )) {
            val plan = original.copy(quad = quad)
            assertFalse(plan.valid)
            assertFalse(plan.intersects(doc))
        }
    }

    @Test fun strictCanvasOverlapUsesQuadEdgesInsteadOfAffineOrBoundingBox() {
        val diamond = StudioQuad(Offset(0f, -20f), Offset(20f, 0f), Offset(0f, 20f), Offset(-20f, 0f))
        fun overlaps(delta: Float) =
            original.copy(quad = diamond.translated(Offset(delta, delta))).intersects(doc)
        assertFalse(overlaps(-11f))
        assertFalse(overlaps(-10f))
        assertTrue(overlaps(-9.99f))
        assertTrue(original.copy(tx = -3000f, rotation = 95f).intersects(doc))
        assertTrue(original.copy(quad = box.map { Offset(400f - it.x, it.y) }).intersects(doc))
        assertFalse(original.copy(quad = box.translated(Offset(300f, 0f))).intersects(doc))
        assertFalse(original.intersects(doc, source.copy(width = 0)))
    }

    @Test fun closestCornerWinsWithinEighteenDpAndEdgesMoveTheWholeQuad() {
        val view = StudioViewport().also { it.resize(800, 600, 400, 300, fitToEdges = true) }
        val frame = CanvasTransformFrame(view, source, original, size, 1.5f)
        assertEquals(Handle.TopLeft, frame.hit(frame.corners[0] + Offset(26.9f, 0f)))
        assertEquals(Handle.Move, frame.hit(frame.corners[0] + Offset(27f, 0f)))
        assertEquals(Handle.Move, frame.hit(frame.knob))
        assertEquals(Handle.Move, frame.hit((frame.corners[1] + frame.corners[2]) * .5f))
        val tiny = CanvasArea(10, 10, 10, 8)
        val small = CanvasTransformFrame(view, tiny, original.copy(quad = StudioQuad.from(tiny)), size, 1f)
        for (i in 0..3) assertEquals(i, small.hit(small.corners[i]).ordinal)
        val invalid = frame.drag(Handle.TopLeft, frame.corners[0], frame.corners[2], false, false, null)
        assertEquals(original, invalid)
    }

    @Test fun mirroredRotatedViewsPreserveGrabOffsetAndSnapOnlyWholeQuadDrags() {
        for (x in listOf(false, true)) for (y in listOf(false, true)) {
            val view = StudioViewport()
            view.resize(size.width, size.height, doc.width, doc.height, fitToEdges = true)
            view.applyGesture(CanvasViewportTransform(1.25f, 29f, 13f, -17f))
            if (x) view.mirror()
            if (y) view.mirror(vertical = true)
            val frame = CanvasTransformFrame(view, source, original, size, 1f)
            for (i in 0..3) {
                val point = frame.corners[i]
                assertPoint(view.docToScreen(box[i]), point)
                val start = point + Offset(6f, 1f)
                val end = view.docToScreen(box[i] + Offset(13f, 1f)) + Offset(6f, 1f)
                val plan = frame.drag(frame.hit(start), start, end, true, true, null)
                val quad = assertNotNull(plan.quad)
                for (k in 0..3) assertPoint(if (i == k) box[k] + Offset(13f, 1f) else box[k], quad[k])
            }
            val end = view.docToScreen(Offset(197f, 111f))
            val grid = DrawingGuideConfig(mode = GuideMode.GRID_2D, gridSize = 40f, gridRotationDeg = 45f)
            val gridEnd = view.docToScreen(Offset(227f, 175f))
            view.pan(70f, -33f)
            val moved = frame.drag(Handle.Move, frame.center, end, false, true, null)
            val gridded = frame.drag(Handle.Move, frame.center, gridEnd, false, true, grid)
            for (i in 0..3) {
                assertPoint(box[i] + Offset(40f, 0f), assertNotNull(moved.quad)[i])
                assertPoint(box[i] + Offset(68.28427f, 68.28427f), assertNotNull(gridded.quad)[i])
            }
        }
    }

    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, .001f)
        assertEquals(expected.y, actual.y, .001f)
    }

    @Test fun gestureHistoryPreservesQuadsAndRestoresMatchingControlsAcrossModes() {
        val draft = TransformDraft()
        draft.selectMode(TransformMode.PERSPECTIVE, source)
        assertEquals(original, draft.value)
        assertFalse(draft.canUndo)
        val skewed = original.copy(quad = box.moveCorner(2, Offset(12f, -6f)))
        draft.beginGesture()
        draft.update(skewed)
        draft.endGesture(cancelled = true)
        assertEquals(original, draft.value)
        assertFalse(draft.canUndo)
        draft.beginGesture()
        draft.update(skewed)
        draft.endGesture()
        draft.beginGesture()
        repeat(3) { draft.nudge(1f, -1f) }
        draft.endGesture()
        val actual = assertNotNull(draft.value.quad)
        for (i in 0..3) assertEquals(assertNotNull(skewed.quad)[i] + Offset(3f, -3f), actual[i])
        draft.undo()
        assertEquals(skewed, draft.value)
        draft.selectMode(TransformMode.FREE, source)
        assertNull(draft.value.quad)
        draft.undo()
        assertEquals(TransformMode.PERSPECTIVE, draft.mode)
        assertEquals(original, draft.value)
        assertFalse(draft.canUndo)
    }

    @Test fun panelOperationsChangeActualQuadAndResetKeepsSnap() {
        val draft = TransformDraft()
        draft.snap = true
        draft.selectMode(TransformMode.PERSPECTIVE, source)
        draft.flip(true, source)
        assertEquals(box.topRight, assertNotNull(draft.value.quad).topLeft)
        draft.flip(false, source)
        assertEquals(box.bottomRight, assertNotNull(draft.value.quad).topLeft)
        draft.rotate(90f, source)
        assertEquals(Offset(120f, 170f), assertNotNull(draft.value.quad).topLeft)
        draft.rotate(-90f, source)
        draft.rotate(180f, source)
        assertEquals(box, draft.value.quad)
        draft.reset()
        assertEquals(StudioTransform(), draft.value)
        assertEquals(TransformMode.STANDARD, draft.mode)
        assertFalse(draft.canUndo)
        assertTrue(draft.snap)
    }
}
