// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class LassoDraftTest {
    private val doc = StudioDocument(300, 200, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
    private val draft = LassoDraft().apply { mode = LassoSubMode.POLYLINE }
    private val commits = mutableListOf<List<Int>>()
    private fun publish(xy: IntArray, original: StudioDocument) {
        assertSame(doc, original)
        commits.add(xy.toList())
    }

    private fun tap(x: Int, y: Int, time: Long = 0) {
        draft.start(doc, Offset(x.toFloat(), y.toFloat()), time, 1f, ::publish)
        draft.release(doc, ::publish)
    }

    @Test fun onlyUndoOfACommittedLassoSegmentReportsAHistoryStep() {
        val state = StudioState()
        state.document = doc
        state.tool = StudioTool.Lasso
        val overlay = state.lasso
        overlay.mode = LassoSubMode.HYBRID
        overlay.start(doc, Offset(10f, 10f), 0, 1f, ::publish)
        overlay.release(doc, ::publish)
        overlay.start(doc, Offset(100f, 50f), 600, 1f, ::publish)
        state.finishLasso(::publish)
        assertTrue(overlay.drawing)
        state.undoLassoPoint(fromHistory = true)
        assertFalse(overlay.drawing)
        state.busy = true
        state.finishLasso(::publish)
        state.undoLassoPoint(fromHistory = true)
        assertEquals(1, overlay.count)
        assertNull(state.actions.message)
        state.busy = false
        state.undoLassoPoint(fromHistory = true)
        assertFalse(overlay.active)
        assertEquals(Res.string.toast_undo_lasso_point, state.actions.message)
        assertEquals(Res.drawable.ic_undo, state.actions.icon)
        val revision = state.actions.revision
        state.undoLassoPoint(fromHistory = true)
        state.finishLasso(::publish)
        overlay.start(doc, Offset(100f, 50f), 1200, 1f, ::publish)
        overlay.release(doc, ::publish)
        state.document = doc.copy(width = 400)
        state.finishLasso(::publish)
        assertFalse(overlay.active)
        assertEquals(revision, state.actions.revision)
        assertTrue(commits.isEmpty())
    }

    @Test fun oneHybridSegmentWithThreeSamplesCanFinish() {
        val state = StudioState()
        state.document = doc
        state.tool = StudioTool.Lasso
        state.lasso.mode = LassoSubMode.HYBRID
        state.lasso.start(doc, Offset(10f, 10f), 0, 1f, ::publish)
        state.lasso.move(Offset(180f, 10f))
        state.lasso.move(Offset(180f, 120f))
        state.lasso.release(doc, ::publish)
        assertEquals(1, state.lasso.count)
        state.finishLasso(::publish)
        assertEquals(listOf(10, 10, 180, 10, 180, 120), commits.single())
        assertNull(state.actions.message)
    }

    @Test fun doubleClickAndTapNearOriginCloseWithoutAddingTheFinishingVertex() {
        repeat(2) { i ->
            tap(20, 20, 500)
            tap(250, 20, 1000)
            draft.finish(doc, ::publish)
            assertFalse(draft.canFinish)
            tap(110, 150, 1500)
            assertTrue(draft.canFinish)
            if (i == 0) tap(112, 148, 1720) else tap(36, 20, 2500)
            assertFalse(draft.active)
            assertEquals(i + 1, commits.size)
            assertEquals(listOf(20, 20, 250, 20, 110, 150), commits.last())
        }
    }

    @Test fun outsideTapsDoNotClampToTheDocumentOrCloseAnExistingDraft() {
        tap(-2, 10)
        tap(300, 10)
        tap(20, 200)
        assertFalse(draft.active)
        tap(10, 10)
        tap(200, 10)
        tap(200, 160)
        tap(-1, 10)
        assertEquals(3, draft.count)
        assertTrue(commits.isEmpty())
        draft.invalidateIfChanged(doc.copy())
        assertFalse(draft.active)
    }

    @Test fun hybridStrokesUndoOneSegmentAndCancelledStrokesLeaveOthersAlone() {
        draft.mode = LassoSubMode.HYBRID
        tap(10, 10)
        draft.start(doc, Offset(90f, 30f), 600, 1f, ::publish)
        draft.move(Offset(91f, 30f))
        draft.move(Offset(150f, 80f))
        draft.move(Offset(220f, 110f))
        draft.release(doc, ::publish)
        assertEquals(2, draft.count)
        assertTrue(draft.canFinish)
        draft.undo()
        assertEquals(1, draft.count)
        assertFalse(draft.canFinish)
        draft.start(doc, Offset(100f, 50f), 1200, 1f, ::publish)
        draft.cancelStroke()
        tap(160, 10, 1600)
        tap(130, 90, 2000)
        draft.finish(doc, ::publish)
        assertEquals(listOf(10, 10, 160, 10, 130, 90), commits.single())
    }

    @Test fun firstHybridLoopPublishesEverySampleExactlyOnceOnRelease() {
        draft.mode = LassoSubMode.HYBRID
        draft.start(doc, Offset(30f, 30f), 0, 1f, ::publish)
        draft.move(Offset(220f, 30f))
        draft.move(Offset(220f, 150f))
        draft.move(Offset(30f, 150f))
        draft.move(Offset(33f, 32f))
        assertTrue(commits.isEmpty())
        draft.release(doc, ::publish)
        draft.release(doc, ::publish)
        assertEquals(listOf(30, 30, 220, 30, 220, 150, 30, 150, 33, 32), commits.single())
        assertFalse(draft.active)
    }

    @Test fun hybridLoopIncludesTheClosingStrokeWhenThereWereOnlyOneOrTwoEarlierVertices() {
        draft.mode = LassoSubMode.HYBRID
        for (vertices in 1..2) {
            tap(30, 30, 0)
            if (vertices == 2) tap(220, 30, 600)
            draft.start(doc, Offset(190f, 80f), 1200, 1f, ::publish)
            draft.move(Offset(180f, 150f))
            draft.move(Offset(20f, 150f))
            draft.move(Offset(30f, 30f))
            draft.release(doc, ::publish)
            val prefix = listOf(30, 30, 220, 30).take(vertices * 2)
            assertEquals(prefix + listOf(190, 80, 180, 150, 20, 150, 30, 30), commits.last())
            assertEquals(vertices, commits.size)
            assertFalse(draft.active)
        }
    }

    @Test fun releaseNearTheStartOfAnExistingTriangleDoesNotAddAnotherSegment() {
        draft.mode = LassoSubMode.HYBRID
        draft.start(doc, Offset(30f, 30f), 0, 1f, ::publish)
        draft.move(Offset(220f, 30f))
        draft.move(Offset(220f, 150f))
        draft.release(doc, ::publish)
        assertEquals(1, draft.count)
        assertTrue(draft.canFinish)
        draft.start(doc, Offset(120f, 150f), 600, 1f, ::publish)
        draft.move(Offset(70f, 100f))
        draft.move(Offset(54f, 30f))
        draft.release(doc, ::publish)
        assertEquals(listOf(30, 30, 220, 30, 220, 150), commits.single())
        assertFalse(draft.active)
    }

    @Test fun polylineThirdVertexInsideSnapRadiusStillBelongsToTheResult() {
        tap(30, 30, 0)
        tap(220, 30, 600)
        draft.start(doc, Offset(160f, 150f), 1200, 1f, ::publish)
        draft.move(Offset(30f, 54f))
        draft.release(doc, ::publish)
        assertEquals(listOf(30, 30, 220, 30, 30, 54), commits.single())
        assertFalse(draft.active)
    }

    @Test fun hybridStrokeOutsideSnapRadiusStaysOpenUntilExplicitFinish() {
        draft.mode = LassoSubMode.HYBRID
        draft.start(doc, Offset(30f, 30f), 0, 1f, ::publish)
        draft.move(Offset(220f, 30f))
        draft.move(Offset(220f, 150f))
        draft.move(Offset(30f, 55f))
        draft.release(doc, ::publish)
        assertTrue(commits.isEmpty())
        assertEquals(1, draft.count)
        assertTrue(draft.canFinish)
        draft.finish(doc, ::publish)
        assertEquals(listOf(30, 30, 220, 30, 220, 150, 30, 55), commits.single())
    }

    @Test fun cancelledOrOverflowingReturnStrokePreservesThePreviousDraft() {
        draft.mode = LassoSubMode.HYBRID
        tap(30, 30, 0)
        tap(220, 30, 600)
        tap(220, 150, 1200)
        for (overflow in listOf(false, true)) {
            draft.start(doc, Offset(60f, 150f), 1800, 1f, ::publish)
            if (overflow) {
                repeat(SelectionShape.MAX_POINTS) { draft.move(Offset(if (it % 2 == 0) 40f else 80f, 90f)) }
            }
            draft.move(Offset(30f, 30f))
            if (!overflow) draft.cancelStroke()
            draft.release(doc, ::publish)
            assertTrue(commits.isEmpty())
            assertEquals(3, draft.count)
            assertTrue(draft.canFinish)
        }
        draft.finish(doc, ::publish)
        assertEquals(listOf(30, 30, 220, 30, 220, 150), commits.single())
    }

    @Test fun unfinishedLassoBlocksSavingOrInvertingThePreviousSelection() {
        val state = StudioState()
        state.document = doc.copy(selection = CanvasArea(5, 5, 20, 25))
        state.tool = StudioTool.Lasso
        state.lasso.mode = LassoSubMode.POLYLINE
        assertTrue(state.available(Command.SaveSelection))
        state.lasso.start(state.document, Offset(76f, 35f), 0, 1f, ::publish)
        state.lasso.release(state.document, ::publish)
        assertTrue(state.lasso.active)
        assertFalse(state.available(Command.SaveSelection))
        assertFalse(state.available(Command.InvertSelection))
        state.lasso.clear()
        assertTrue(state.available(Command.SaveSelection))
        assertTrue(state.available(Command.InvertSelection))
    }

    @Test fun savedSelectionEditsKeepVerticesAndUndoSegmentsOnTheUpdatedMask() {
        tap(20, 20)
        tap(250, 20)
        val loaded = doc.copy(selection = CanvasArea(8, 6, 40, 50))
        draft.afterSavedSelectionEdit(doc, loaded)
        draft.invalidateIfChanged(loaded)
        assertEquals(2, draft.count)
        draft.undo()
        assertTrue(draft.addVertex(loaded, Offset(230f, 20f)))
        assertTrue(draft.addVertex(loaded, Offset(100f, 160f)))
        draft.finish(loaded) { points, current ->
            assertSame(loaded, current)
            commits.add(points.toList())
        }
        assertEquals(listOf(20, 20, 230, 20, 100, 160), commits.single())
    }

    @Test fun staleOrResizedSavedSelectionResultsCannotTransferTheDraft() {
        val loaded = doc.copy(selection = CanvasArea(5, 5, 20, 25))
        tap(20, 20)
        draft.afterSavedSelectionEdit(doc.copy(), loaded)
        draft.invalidateIfChanged(loaded)
        assertFalse(draft.active)
        tap(20, 20)
        val resized = doc.copy(width = 420)
        draft.afterSavedSelectionEdit(doc, resized)
        draft.invalidateIfChanged(resized)
        assertFalse(draft.active)
        tap(20, 20)
        draft.clear()
        draft.afterSavedSelectionEdit(doc, loaded)
        assertFalse(draft.active)
    }

    @Test fun polygonSubmissionTruncatesFractionalVerticesAfterUndoAndSelectionEdits() {
        assertTrue(draft.addVertex(doc, Offset(20.75f, 20.5f)))
        assertTrue(draft.addVertex(doc, Offset(250.5f, 20.875f)))
        assertTrue(draft.addVertex(doc, Offset(200.5f, 100.25f)))
        draft.undo()
        val loaded = doc.copy(selection = CanvasArea(5, 6, 40, 50))
        draft.afterSavedSelectionEdit(doc, loaded)
        assertTrue(draft.addVertex(loaded, Offset(110.625f, 150.75f)))
        draft.finish(loaded) { points, current ->
            assertSame(loaded, current)
            commits.add(points.toList())
        }
        assertEquals(listOf(20, 20, 250, 20, 110, 150), commits.single())
        assertFalse(draft.active)
    }

    @Test fun changingModeToolOrDocumentInvalidatesDraft() {
        tap(20, 20)
        tap(250, 20)
        tap(110, 150)
        draft.finish(doc.copy(), ::publish)
        assertFalse(draft.active)
        assertTrue(commits.isEmpty())
        tap(20, 20)
        draft.mode = LassoSubMode.HYBRID
        assertFalse(draft.active)
        val state = StudioState()
        state.tool = StudioTool.Lasso
        state.lasso.mode = LassoSubMode.POLYLINE
        state.lasso.start(doc, Offset(76f, 35f), 0, 1f, ::publish)
        state.tool = StudioTool.Move
        assertFalse(state.lasso.active)
        assertEquals(StudioTool.Move, state.tool)
    }

    @Test fun selectionPanelAvoidsTheSameStackOfFloatingRailsOnBothHosts() {
        val host = FloatingUiConfig(enabled = true)
        val bottom = PanelPosition(PanelEdge.BOTTOM)
        assertEquals(24, host.toolPanelBottomDp())
        val stacked = host.copy(sliderRailPosition = bottom, topBarPosition = bottom)
        assertEquals(host.marginDp + 96, stacked.toolPanelBottomDp())
        assertEquals(24, stacked.toolPanelBottomDp(false))
    }
}
