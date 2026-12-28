// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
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
