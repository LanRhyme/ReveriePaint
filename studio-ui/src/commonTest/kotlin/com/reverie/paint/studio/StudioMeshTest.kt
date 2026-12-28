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

class StudioMeshTest {
    private val source = CanvasArea(100, 70, 120, 80)
    private val size = IntSize(800, 600)
    private val layer = StudioLayer(1L, "Ink", true, false, 255)
    private val document = StudioDocument(400, 300, listOf(layer), 0, false, false, false)
    private val mesh = StudioMesh.from(source)
    private val plan = StudioTransform(mesh = mesh)

    @Test fun immutableRowMajorCoordinatesAndMutuallyExclusiveDestinations() {
        val points = MutableList(16) { mesh[it] }
        val copy = StudioMesh(points)
        points.clear()
        copy.toFloatArray().fill(0f)
        assertEquals(mesh, copy)
        assertEquals(mesh.hashCode(), copy.hashCode())
        assertEquals(32, copy.toFloatArray().size)
        for (i in 0..15) {
            val p = Offset(100f + i % 4 * 40f, 70f + i / 4 * (80f / 3f))
            assertPoint(p, copy[i])
            assertPoint(p, Offset(copy.toFloatArray()[2 * i], copy.toFloatArray()[2 * i + 1]))
        }
        assertTrue(plan.valid)
        assertFalse(plan.copy(quad = StudioQuad.from(source)).valid)
        assertTrue(mesh.movePoint(0, Offset(1048576f - mesh[0].x, 0f)).valid)
        for (invalid in listOf(
            StudioMesh(List(15) { mesh[it] }),
            StudioMesh(List(17) { mesh[it % 16] }),
            mesh.map { Offset.Zero },
            StudioMesh(List(16) { Offset(it.toFloat(), it * 2f) }),
            mesh.map { Offset.Unspecified },
            mesh.map { Offset.Infinite },
            mesh.movePoint(15, Offset(-1048577f - mesh[15].x, 0f)),
        )) {
            assertFalse(plan.copy(mesh = invalid).valid)
            assertFalse(plan.copy(mesh = invalid).intersects(document, source))
        }
        assertTrue(plan.copy(tx = -3000f).intersects(document, source))
        assertFalse(plan.copy(mesh = mesh.map { it + Offset(300f, 0f) }).intersects(document, source))
    }

    @Test fun eachMlsCurvePassesThroughFourHandlesInTwentyOneSegments() {
        val moved = mesh.movePoint(5, Offset(7f, -21f))
        var line = -1
        var count = 0
        moved.trace(source, mesh, DoubleArray(16)) { border, first, p ->
            if (first) line++
            val i = count++ % 22
            assertEquals(i == 0, first)
            assertEquals(line % 4 == 0 || line % 4 == 3, border)
            if (i % 7 == 0) {
                val index = if (line < 4) line * 4 + i / 7 else line % 4 + i / 7 * 4
                assertPoint(moved[index], p)
            }
            if (line == 1 && i == 6) assertTrue(p.y < mesh[5].y)
        }
        assertEquals(8 * 22, count)
    }

    @Test fun closestOfSixteenHandlesWinsWithinEighteenDp() {
        val view = StudioViewport().also { it.resize(800, 600, 400, 300, fitToEdges = true) }
        val frame = CanvasTransformFrame(view, source, plan, size, 1.5f)
        val corner = frame.screen(mesh[0])
        assertEquals(Handle.Mesh0, frame.hit(corner - Offset(26.9f, 0f)))
        assertEquals(Handle.Move, frame.hit(corner - Offset(27f, 0f)))
        val tiny = CanvasArea(10, 20, 9, 9)
        val close = StudioMesh.from(tiny)
        val crowded = CanvasTransformFrame(view, tiny, plan.copy(mesh = close), size, 1f)
        for (i in 0..15) assertEquals(i, crowded.activeIndex(crowded.hit(view.docToScreen(close[i]))))
    }

    @Test fun mirroredRotatedCanvasPreservesGrabOffsetAndOnlySnapsWholeMesh() {
        val view = StudioViewport()
        view.resize(800, 600, 400, 300, fitToEdges = true)
        view.applyGesture(CanvasViewportTransform(1.25f, 29f, 13f, -17f))
        view.mirror()
        val frame = CanvasTransformFrame(view, source, plan, size, 1f)
        val offset = Offset(6f, 1f)
        val delta = Offset(13f, 1f)
        for (i in 0..15) {
            val start = view.docToScreen(mesh[i]) + offset
            val end = view.docToScreen(mesh[i] + delta) + offset
            val next = frame.drag(frame.hit(start), start, end, true, true, null)
            val result = assertNotNull(next.mesh)
            for (k in 0..15) assertPoint(if (i == k) mesh[k] + delta else mesh[k], result[k])
        }
        val handle = frame.hit(frame.center)
        assertEquals(Handle.Move, handle)
        assertTrue(frame.activeIndex(handle) > 15)
        val end = view.docToScreen(Offset(197f, 111f))
        val gridEnd = view.docToScreen(Offset(227f, 175f))
        val grid = DrawingGuideConfig(mode = GuideMode.GRID_2D, gridSize = 40f, gridRotationDeg = 45f)
        view.pan(42f, 11f)
        val moved = assertNotNull(frame.drag(handle, frame.center, end, true, true, null).mesh)
        val gridded = assertNotNull(frame.drag(handle, frame.center, gridEnd, true, true, grid).mesh)
        for (i in 0..15) {
            assertPoint(mesh[i] + Offset(40f, 0f), moved[i])
            assertPoint(mesh[i] + Offset(68.28427f, 68.28427f), gridded[i])
        }
    }

    @Test fun groupedNudgeCancelUndoAndModeSwitchKeepMatchingControls() {
        val draft = TransformDraft()
        draft.selectMode(TransformMode.DISTORT, source)
        assertEquals(plan, draft.value)
        val moved = plan.copy(mesh = mesh.movePoint(5, Offset(1f, 12f)))
        draft.beginGesture()
        draft.update(moved)
        draft.endGesture(cancelled = true)
        assertEquals(plan, draft.value)
        assertFalse(draft.canUndo)
        draft.update(moved)
        draft.beginGesture()
        repeat(3) { draft.nudge(1f, -1f) }
        draft.endGesture()
        assertEquals(moved.mesh?.map { it + Offset(3f, -3f) }, draft.value.mesh)
        draft.selectMode(TransformMode.PERSPECTIVE, source)
        assertNull(draft.value.mesh)
        assertEquals(StudioQuad.from(source), draft.value.quad)
        draft.undo()
        assertEquals(TransformMode.DISTORT, draft.mode)
        assertEquals(moved, draft.value)
        draft.selectMode(TransformMode.FREE, source)
        assertTrue(draft.value.affine)
        draft.undo()
        assertEquals(plan, draft.value)
        assertFalse(draft.canUndo)
    }

    @Test fun quickActionsUseTranslatedPivotAndResetPreservesSnap() {
        val draft = TransformDraft()
        draft.snap = true
        draft.selectMode(TransformMode.DISTORT, source)
        draft.nudge(5f, 6f)
        draft.flip(true, source)
        assertPoint(Offset(225f, 76f), assertNotNull(draft.value.mesh)[0])
        draft.flip(false, source)
        draft.rotate(90f, source)
        assertPoint(Offset(125f, 176f), assertNotNull(draft.value.mesh)[0])
        draft.rotate(-90f, source)
        draft.rotate(180f, source)
        for (i in 0..15) assertPoint(mesh[i] + Offset(5f, 6f), assertNotNull(draft.value.mesh)[i])
        draft.reset()
        assertEquals(StudioTransform(), draft.value)
        assertEquals(TransformMode.STANDARD, draft.mode)
        assertFalse(draft.canUndo)
        assertTrue(draft.snap)
    }

    @Test fun copyInPlaceCannotApplyAdvancedModesEvenIfDraftChanges() {
        val state = StudioState().also { it.document = document }
        val editor = StudioCanvasTransform(source, { null }, {}, {}, {}, allowAdvanced = false)
        assertTrue(editor.canApply(state))
        for (mode in listOf(TransformMode.PERSPECTIVE, TransformMode.DISTORT)) {
            editor.draft.selectMode(mode, source)
            assertFalse(editor.canApply(state))
        }
        editor.draft.selectMode(TransformMode.FREE, source)
        assertTrue(editor.canApply(state))
    }

    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, .001f)
        assertEquals(expected.y, actual.y, .001f)
    }
}
