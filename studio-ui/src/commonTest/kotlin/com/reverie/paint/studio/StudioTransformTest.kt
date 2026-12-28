// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.studio.TransformField.*
import com.reverie.paint.studio.TransformFrame.Handle
import kotlin.test.*

class StudioTransformTest {
    private val doc = StudioDocument(400, 300, emptyList(), -1, false, false, false)
    private val source = CanvasArea(20, 30, 100, 40)

    private fun frame(value: StudioTransform = StudioTransform()) =
        TransformFrame(400, 300, source, value, IntSize(864, 664), 1f)

    @Test fun edgeContactUsesThePaintedFrameEvenWhenTheSelectionIsLarger() {
        val doc = StudioDocument(400, 300, emptyList(), -1, false, false, false, selection = CanvasArea(0, 0, 200, 200))
        val area = CanvasArea(20, 30, 40, 10)
        val plan = StudioTransform(tx = -60f)
        assertTrue(plan.intersects(doc))
        assertFalse(plan.intersects(doc, area))
        assertTrue(plan.copy(tx = -59.5f).intersects(doc, area))
        assertFalse(plan.copy(tx = -46f, rotation = 90f).intersects(doc, area))
        assertTrue(plan.copy(tx = -44f, rotation = 90f).intersects(doc, area))
    }

    @Test fun finiteDomainIncludesEndpointsButRejectsZeroScaleAndNonNumbers() {
        val limits = StudioTransform(-32768f, 32768f, -.01f, 16f, -180f)
        assertTrue(limits.valid)
        assertTrue(limits.copy(rotation = 180f).valid)
        for (bad in listOf(
            limits.copy(tx = Float.NaN), limits.copy(ty = Float.POSITIVE_INFINITY),
            limits.copy(tx = 32769f), limits.copy(ty = -32769f), limits.copy(scaleY = .009f),
            limits.copy(scaleX = -16.01f), limits.copy(scaleX = 0f), limits.copy(scaleY = Float.NaN),
            limits.copy(rotation = Float.NEGATIVE_INFINITY), limits.copy(rotation = 181f),
        )) {
            assertFalse(bad.valid)
            assertFalse(bad.intersects(doc))
        }
    }

    @Test fun intersectionTestsTheRotatedRectangleAndRejectsGrazingEdges() {
        assertFalse(StudioTransform(tx = 400f).intersects(doc))
        assertFalse(StudioTransform(tx = -400f, rotation = -180f).intersects(doc))
        assertTrue(StudioTransform(ty = 299.99f).intersects(doc))
        val selected = doc.copy(selection = source)
        assertFalse(StudioTransform(tx = -120f, scaleX = -1f).intersects(selected))
        assertFalse(StudioTransform(ty = -100f, rotation = 90f).intersects(selected))
        assertTrue(StudioTransform(ty = -99.99f, rotation = -90f).intersects(selected))
        // The bounding box overlaps the canvas at (0,0), but the thin diagonal misses it.
        val diagonal = doc.copy(selection = CanvasArea(0, 0, 100, 4))
        val miss = StudioTransform(-70f, -22f, -1f, 1f, -45f)
        assertFalse(miss.intersects(diagonal))
        assertTrue(miss.copy(rotation = 45f).intersects(diagonal))
        assertFalse(StudioTransform().intersects(doc.copy(width = 0)))
        assertFalse(StudioTransform().intersects(doc.copy(selection = source.copy(x = -1))))
    }

    @Test fun oddHeightFromFontMetricsKeepsTheCanvasAndDragOnIdenticalWindowPixels() {
        val source = CanvasArea(42, 84, 410, 312)
        fun view(height: Int) = TransformFrame(720, 480, source, StudioTransform(), IntSize(466, height), 1f)
        val even = view(446)
        val odd = view(445)
        val offset = Offset(0f, 1f)
        assertEquals(Offset(32f, 89f), even.canvas.topLeft)
        assertEquals(even.canvas.topLeft, odd.canvas.topLeft + offset)
        val a = Offset(284f, 310f)
        val b = Offset(238f, 275f)
        assertEquals(even.hit(a), odd.hit(a - offset))
        assertEquals(
            even.drag(even.hit(a), a, b, true, false, null),
            odd.drag(odd.hit(a - offset), a - offset, b - offset, true, false, null),
        )
    }

    @Test fun mirroredOutlinesDrawTheSameEdgesWithoutChangingTheirHandleIds() {
        val base = frame(StudioTransform(rotation = 30f))
        for (x in listOf(1f, -1f)) for (y in listOf(1f, -1f)) {
            val flipped = frame(StudioTransform(scaleX = x, scaleY = y, rotation = 30f))
            for (i in 0..3) {
                assertEquals(base.corners[i], flipped.corners[flipped.outlineCorner(i)])
                val mid = (base.corners[i] + base.corners[(i + 1) % 4]) / 2f
                assertEquals(flipped.hit(mid).ordinal, flipped.outlineEdge(i) + 4)
            }
        }
    }

    @Test fun signedScaleRotatesAroundTheSelectionCenterBeforeTranslation() {
        val frame = frame(StudioTransform(15f, 22f, -2f, 3f, 90f))
        assertEquals(2f, frame.fit)
        assertEquals(Offset(202f, 176f), frame.center)
        assertEquals(Offset(322f, 376f), frame.corners[0])
        assertEquals(Offset(82f, -24f), frame.corners[2])
        assertEquals(Handle.Move, frame.hit(frame.center))
        assertEquals(Handle.Rotate, frame.hit(frame.knob))
        assertEquals(Handle.BottomRight, frame.hit(frame.corners[2]))
    }

    @Test fun translateUsesDocumentPixelsAndOptionalAndroidGuideSnapping() {
        val frame = frame()
        fun drag(dx: Float, dy: Float, snap: Boolean = true, grid: DrawingGuideConfig? = null) =
            frame.drag(Handle.Move, frame.center, frame.center + Offset(dx, dy), true, snap, grid)
        assertEquals(StudioTransform(128.5f, 5f), drag(257f, 10f, snap = false))
        assertEquals(StudioTransform(130f, 0f), drag(257f, 10f))
        val guide = DrawingGuideConfig(mode = GuideMode.GRID_2D, gridSize = 50f)
        assertEquals(StudioTransform(30f, 50f), drag(87f, 71f, grid = guide))
        assertEquals(StudioTransform(32768f, -32768f), drag(1e6f, -1e6f, snap = false))
    }

    @Test fun localScaleHandlesRespectMirrorsAspectLockAndLimits() {
        val frame = frame(StudioTransform(scaleX = -1f, rotation = 90f))
        val corner = frame.corners[2]
        fun drag(target: Offset, locked: Boolean = false) =
            frame.drag(Handle.BottomRight, corner, target, locked, false, null)
        val free = drag(corner + Offset(-40f, 50f))
        assertEquals(-.5f, free.scaleX, 1e-5f)
        assertEquals(2f, free.scaleY, 1e-5f)
        val locked = drag(frame.center + (corner - frame.center) * 1.2f, true)
        assertEquals(-1.2f, locked.scaleX, 1e-5f)
        assertEquals(1.2f, locked.scaleY, 1e-5f)
        assertEquals(-.01f, drag(frame.center, true).scaleX)
        assertEquals(16f, drag(frame.center - (corner - frame.center) * 25f, true).scaleX)
        val tiny = frame(StudioTransform(scaleX = .01f, scaleY = .01f))
        assertEquals(Handle.Move, tiny.hit(tiny.center))
    }

    @Test fun shortWindowsLeaveRoomToGrabTheRotationHandle() {
        val frame = TransformFrame(400, 300, doc.transformSource, StudioTransform(), IntSize(354, 126), 1.5f)
        assertTrue(frame.knob.x in 0f..354f && frame.knob.y in 0f..126f)
        assertTrue(frame.knob.y > 7 * 1.5f)
        assertEquals(Handle.Rotate, frame.hit(frame.knob))
    }

    @Test fun rotationTracksClockwisePointerDirectionAndWraps() {
        val frame = frame()
        val start = frame.knob
        fun rotate(point: Offset, snap: Boolean) =
            frame.drag(Handle.Rotate, start, point, true, snap, null).rotation
        assertEquals(90f, rotate(frame.center + Offset(100f, 0f), false), .001f)
        assertEquals(-75f, rotate(frame.center + Offset(-100f, -20f), true))
        assertEquals(0f, rotate(frame.center, false))
        assertEquals(-170f, wrappedRotation(190f))
        assertEquals(170f, wrappedRotation(-190f))
    }

    @Test fun transientTextNeverBecomesACommandAndLockPreservesIndependentSigns() {
        val draft = TransformDraft()
        draft.edit(X, "-14,25")
        draft.edit(ScaleX, "-62.5")
        assertEquals(StudioTransform(-14.25f, 0f, -.625f, .625f), draft.value)
        assertEquals("62.5", draft.display(ScaleY))
        draft.edit(ScaleY, "-120")
        assertEquals(-1.2f, draft.value.scaleX)
        assertEquals(-1.2f, draft.value.scaleY)
        val safe = draft.value
        for (input in listOf("", "-", ".", "-0.9", "1600.1", "Inf", "NaN", "2e1", "--3")) {
            draft.edit(ScaleX, input)
            assertFalse(draft.valid)
            assertEquals(safe, draft.value)
        }
        draft.edit(ScaleX, "1600")
        assertTrue(draft.valid)
        draft.constrain(false)
        draft.edit(ScaleY, "-1")
        assertEquals(16f, draft.value.scaleX)
        assertEquals(-.01f, draft.value.scaleY)
        draft.constrain(true)
        assertEquals(-16f, draft.value.scaleY)
        draft.edit(Rotation, "180.001")
        assertFalse(draft.valid)
        draft.reset()
        assertTrue(draft.valid)
        assertEquals(StudioTransform(), draft.value)
        assertEquals("0", draft.display(X))
    }

    @Test fun allFourEdgesStretchOnlyTheirAxisEvenWhenRotatedOrMirrored() {
        for (angle in listOf(0f, 37f, 90f, -121f)) {
            val frame = frame(StudioTransform(scaleX = -1.5f, rotation = angle))
            for (i in 0..3) {
                val midpoint = (frame.corners[i] + frame.corners[(i + 1) % 4]) / 2f
                val handle = frame.hit(midpoint)
                assertEquals(Handle.entries[4 + i], handle)
                val end = frame.center + (midpoint - frame.center) * 1.25f
                val result = frame.drag(handle, midpoint, end, true, false, null)
                assertEquals(if (i % 2 == 0) -1.5f else -1.875f, result.scaleX, .001f)
                assertEquals(if (i % 2 == 0) 1.25f else 1f, result.scaleY, .001f)
                assertEquals(angle, result.rotation)
            }
        }
    }

    @Test fun standardCornerFollowsTheLargerRelativeChangeAndFreeCornerUsesBoth() {
        val frame = frame()
        val start = frame.corners[2]
        val end = start + Offset(20f, -16f)
        assertEquals(
            StudioTransform(scaleX = .6f, scaleY = .6f),
            frame.drag(Handle.BottomRight, start, end, true, false, null),
        )
        assertEquals(
            StudioTransform(scaleX = 1.2f, scaleY = .6f),
            frame.drag(Handle.BottomRight, start, end, false, false, null),
        )
    }

    @Test fun rotationMovesToAVisibleEdgeAndKeepsThatSlotDuringTheGesture() {
        val clipped = frame(StudioTransform(ty = -36f))
        val slot = clipped.controls.rotationHandle
        assertTrue(clipped.knob.y > clipped.center.y)
        assertEquals(Handle.Rotate, clipped.hit(clipped.knob))
        val locked = TransformFrame(400, 300, source, StudioTransform(), IntSize(864, 664), 1f, slot)
        assertEquals(slot, locked.controls.rotationHandle)
        assertTrue(locked.knob.y > locked.center.y)
        assertTrue(frame().knob.y < frame().center.y)
    }

    @Test fun nudgeHoldAndCancelledDragDoNotCreateIntermediateUndoSteps() {
        val draft = TransformDraft()
        draft.snap = true
        draft.beginGesture()
        repeat(4) { draft.nudge(0f, -1f) }
        draft.nudge(0f, -10f)
        draft.endGesture()
        assertEquals(-14f, draft.value.ty)
        draft.beginGesture()
        draft.update(draft.value.copy(scaleX = 4f, tx = 123f))
        draft.endGesture(cancelled = true)
        assertEquals(StudioTransform(ty = -14f), draft.value)
        assertTrue(draft.locked)
        draft.undo()
        assertEquals(StudioTransform(), draft.value)
        assertFalse(draft.canUndo)
        draft.beginGesture()
        draft.endGesture()
        assertFalse(draft.canUndo)
        draft.edit(X, "32768")
        draft.beginGesture()
        draft.nudge(1f, 0f)
        draft.endGesture()
        assertEquals(32768f, draft.value.tx)
        draft.undo()
        assertEquals(StudioTransform(), draft.value)
        draft.reset()
        assertTrue(draft.snap)
    }

    @Test fun previewHistoryIsBoundedAndResetDropsIt() {
        val draft = TransformDraft()
        repeat(55) { draft.nudge(1f, 0f) }
        repeat(50) { draft.undo() }
        assertFalse(draft.canUndo)
        assertEquals(5f, draft.value.tx)
        draft.update(draft.value.copy(rotation = 180f))
        draft.reset()
        assertFalse(draft.canUndo)
        assertEquals(StudioTransform(), draft.value)
    }
}
