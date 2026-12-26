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
        assertTrue(frame.showKnob)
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
}
