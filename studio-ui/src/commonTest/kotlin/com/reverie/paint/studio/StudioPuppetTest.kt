// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.CanvasViewportTransform
import com.reverie.paint.model.PuppetMeshData
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.TransformMode
import kotlin.math.PI
import kotlin.test.*

class StudioPuppetTest {
    private val source = CanvasArea(10, 10, 260, 120)
    private val empty = StudioPuppet()
    private val anchor = PuppetPin(60f, 40f, 60f, 40f)
    private val pinned = StudioPuppet(listOf(anchor))
    private val folded = StudioPuppetPreview(
        empty,
        PuppetMeshData(
            6, 2,
            floatArrayOf(10f, 10f, 110f, 10f, 10f, 110f, 160f, 10f, 260f, 10f, 160f, 110f),
            intArrayOf(0, 1, 2, 3, 4, 5),
        ),
        floatArrayOf(20f, 20f, 120f, 20f, 20f, 120f, 20f, 20f, 120f, 20f, 20f, 120f),
        intArrayOf(0, 1),
    )
    private val missing = StudioPuppetPreview(
        empty, PuppetMeshData(0, 0, FloatArray(0), IntArray(0)), FloatArray(0), IntArray(0),
    )

    @Test fun pinBoundsDensityAndControlTypeAreValidated() {
        val value = StudioTransform(puppet = pinned)
        assertTrue(value.valid)
        assertFalse(value.affine)
        assertFalse(value.copy(quad = StudioQuad.from(source)).valid)
        assertFalse(value.copy(mesh = StudioMesh.from(source)).valid)
        assertFalse(value.copy(puppet = pinned.copy(density = 3)).valid)
        for (pin in listOf(
            anchor.copy(restX = Float.NaN), anchor.copy(restY = Float.NEGATIVE_INFINITY),
            anchor.copy(curX = 1048577f), anchor.copy(curY = -1048577f),
            anchor.copy(rotationRad = Float.NaN), anchor.copy(rotationRad = 4f),
            anchor.copy(depth = 11), anchor.copy(depth = -11),
        )) assertFalse(value.copy(puppet = StudioPuppet(listOf(pin))).valid)
        val full = StudioPuppet(List(256) { anchor })
        assertTrue(full.valid)
        assertFalse(StudioPuppet(full.pins + anchor).valid)
        assertNull(PuppetGesture.begin(full, -1, folded.copy(plan = full), Offset(30f, 30f), 1f))
        assertNotNull(PuppetGesture.begin(full, -1, null, Offset(60f, 40f), 1f))
    }

    @Test fun placementUsesLatestTriangleOrderAndKeepsTheRestAnchorOnDrag() {
        val start = Offset(45f, 45f)
        val gesture = assertNotNull(PuppetGesture.begin(empty, -1, folded, start, 1f))
        assertEquals(0, gesture.index)
        assertEquals(PuppetPin(185f, 35f, 45f, 45f), gesture.initial.pins.single())
        assertEquals(PuppetPin(185f, 35f, 56f, 47f), gesture.drag(Offset(56f, 47f)).pins.single())
        val reversed = folded.copy(order = intArrayOf(1, 0))
        val lower = assertNotNull(PuppetGesture.begin(empty, -1, reversed, start, 1f))
        assertEquals(PuppetPin(35f, 35f, 45f, 45f), lower.initial.pins.single())
        assertNull(PuppetGesture.begin(empty, -1, folded, Offset(200f, 40f), 1f))
        assertNotNull(PuppetGesture.begin(empty, -1, folded, Offset(3f, 20f), 1f))
        assertNull(PuppetGesture.begin(empty, -1, folded, Offset(1f, 20f), 1f))
    }

    @Test fun missingEmptyOrStaleSolutionsBlockNewPinsAndApplyButNotExistingGrips() {
        val start = Offset(45f, 45f)
        val state = StudioState().apply {
            val ink = StudioLayer(1L, "Ink", true, false, 255)
            document = StudioDocument(400, 300, listOf(ink), 0, false, false, false)
        }
        var preview: StudioPuppetPreview? = null
        fun editor(advanced: Boolean) = StudioCanvasTransform(source, { null }, {}, {}, {}, advanced) { preview }
        val edit = editor(true)
        edit.draft.selectMode(TransformMode.PUPPET, source)
        for (bad in listOf(null, missing, folded.copy(plan = pinned), folded.copy(plan = empty.copy(density = 2)))) {
            preview = bad
            assertFalse(edit.canApply(state))
            assertNull(PuppetGesture.begin(empty, -1, bad, start, 1f))
            assertNotNull(PuppetGesture.begin(pinned, -1, bad, Offset(61f, 41f), 1f))
        }
        preview = folded
        assertTrue(edit.canApply(state))
        val copy = editor(false)
        copy.draft.selectMode(TransformMode.PUPPET, source)
        assertFalse(copy.canApply(state))
    }

    @Test fun hitsPreferNearestPinThenSelectedRotationRingAtDocumentScale() {
        val center = Offset(60f, 40f)
        fun press(x: Float) = PuppetGesture.begin(pinned, 0, null, center + Offset(x, 0f), .5f)
        val move = assertNotNull(press(9f))
        assertEquals(anchor.copy(curX = 65f), move.drag(center + Offset(14f, 0f)).pins.single())
        assertNull(press(9.9f))
        assertNotNull(press(10f))
        assertNotNull(press(22f))
        assertNull(press(22.1f))
        val second = anchor.copy(curX = 76f)
        val pair = StudioPuppet(listOf(anchor, second))
        val hit = assertNotNull(PuppetGesture.begin(pair, 0, null, center + Offset(16f, 0f), .5f))
        assertEquals(1, hit.index)
        val ring = assertNotNull(press(16f))
        assertEquals(pinned, ring.drag(center + Offset(16f, 0f)))
        val turn = ring.drag(center + Offset(0f, 16f)).pins.single()
        assertTrue(turn.rotationLocked)
        assertEquals((PI / 2).toFloat(), turn.rotationRad, .0001f)
        assertEquals(anchor.curX, turn.curX)
        val rotated = StudioPuppet(listOf(anchor.copy(rotationRad = PI.toFloat())))
        val wrap = assertNotNull(PuppetGesture.begin(rotated, 0, null, center + Offset(32f, 0f), 1f))
        assertEquals((-PI / 2).toFloat(), wrap.drag(center + Offset(0f, 32f)).pins.single().rotationRad, .0001f)
    }

    @Test fun rotatedMirroredViewportPreservesPointerOffsetIfViewMovesDuringDrag() {
        val view = StudioViewport().apply {
            resize(800, 600, 400, 300, fitToEdges = true)
            applyGesture(CanvasViewportTransform(1.25f, 29f, 13f, -17f))
            mirror()
        }
        val frame = CanvasTransformFrame(view, source, StudioTransform(puppet = pinned), IntSize(800, 600), 1f)
        val start = view.docToScreen(Offset(62f, 41f))
        val end = view.docToScreen(Offset(70f, 83f))
        val gesture = assertNotNull(PuppetGesture.begin(pinned, -1, null, frame.toDocument(start), 1f / frame.fit))
        view.pan(23f, 17f)
        val result = gesture.drag(frame.toDocument(end)).pins.single()
        assertEquals(68f, result.curX, .001f)
        assertEquals(82f, result.curY, .001f)
    }

    private fun TransformDraft.add(at: Offset): PuppetGesture {
        val plan = assertNotNull(value.puppet)
        val gesture = assertNotNull(PuppetGesture.begin(plan, selectedPin, folded.copy(plan = plan), at, 1f))
        startPinGesture(gesture)
        return gesture
    }

    @Test fun focusLossRevertsPinAndSelectionAndOneUndoRevertsCreationWithDrag() {
        val draft = TransformDraft()
        draft.selectMode(TransformMode.PUPPET, source)
        val gesture = draft.add(Offset(40f, 40f))
        draft.update(draft.value.copy(puppet = gesture.drag(Offset(42f, 47f))))
        draft.update(draft.value.copy(puppet = gesture.drag(Offset(33f, 31f))))
        draft.endGesture()
        val before = draft.value
        draft.add(Offset(98f, 27f))
        assertEquals(1, draft.selectedPin)
        draft.endGesture(cancelled = true)
        assertEquals(before, draft.value)
        assertEquals(0, draft.selectedPin)
        draft.undo()
        assertEquals(StudioTransform(puppet = empty), draft.value)
        assertEquals(-1, draft.selectedPin)
        assertFalse(draft.canUndo)
    }

    @Test fun selectionDepthDeletionAndDensityUndoUseIndependentSnapshots() {
        val draft = TransformDraft()
        draft.selectMode(TransformMode.PUPPET, source)
        draft.add(Offset(40f, 40f))
        draft.endGesture()
        repeat(11) { draft.changePinDepth(1) }
        assertEquals(10, draft.value.puppet?.pins?.single()?.depth)
        draft.undo()
        assertEquals(9, draft.value.puppet?.pins?.single()?.depth)
        repeat(20) { draft.changePinDepth(-1) }
        assertEquals(-10, draft.value.puppet?.pins?.single()?.depth)
        draft.showPuppetMesh = false
        draft.setPuppetDensity(PuppetWarpGeometry.DENSITY_DENSE)
        val dense = draft.value
        draft.deletePin()
        assertEquals(-1, draft.selectedPin)
        assertTrue(assertNotNull(draft.value.puppet).pins.isEmpty())
        draft.selectMode(TransformMode.DISTORT, source)
        assertNull(draft.value.puppet)
        draft.undo()
        assertEquals(TransformMode.PUPPET, draft.mode)
        assertEquals(dense, draft.value)
        assertEquals(0, draft.selectedPin)
        draft.undo()
        assertEquals(PuppetWarpGeometry.DENSITY_NORMAL, draft.value.puppet?.density)
        assertFalse(draft.showPuppetMesh)
        draft.reset()
        assertEquals(-1, draft.selectedPin)
        assertEquals(StudioTransform(), draft.value)
        assertFalse(draft.canUndo)
    }

    @Test fun nudgeMovesSelectedPinOrAllPinsIfDeselected() {
        val draft = TransformDraft()
        draft.selectMode(TransformMode.PUPPET, source)
        draft.add(Offset(40f, 40f))
        draft.endGesture()
        draft.add(Offset(96f, 29f))
        draft.endGesture()
        draft.nudge(1f, -1f)
        assertEquals(listOf(40f, 97f), draft.value.puppet?.pins?.map { it.curX })
        draft.startPinGesture(null)
        draft.nudge(10f, 0f)
        assertEquals(listOf(50f, 107f), draft.value.puppet?.pins?.map { it.curX })
        draft.undo()
        assertEquals(-1, draft.selectedPin)
        draft.undo()
        assertEquals(1, draft.selectedPin)
    }
}
