// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.workspace.WorkspaceMode
import kotlin.test.*

class SelectionDragTest {
    private val layer = StudioLayer(1, "Ink", true, false, 255)
    private val doc = StudioDocument(120, 64, listOf(layer), 0, false, false, false)

    @Test fun lassoUsesAndroidSamplingAndKeepsEarlierPreviewsStable() {
        val drag = SelectionDrag(doc, 8f, 9f, false, StudioTool.Lasso)
        val start = drag.preview(8f, 9f)
        assertSame(start, drag.preview(10f, 11f))
        val first = drag.preview(11f, 9f)
        val second = drag.preview(-100f, 200f)
        assertEquals(SelectionShape.Lasso(listOf(8, 9)), start.shape)
        assertEquals(SelectionShape.Lasso(listOf(8, 9, 11, 9)), first.shape)
        assertEquals(SelectionShape.Lasso(listOf(8, 9, 11, 9, 0, 64)), second.shape)
        repeat(SelectionShape.MAX_POINTS) { drag.preview(if (it % 2 == 0) 0f else 20f, 10f) }
        assertTrue(drag.overflow)
        assertEquals(SelectionShape.Lasso(listOf(8, 9, 11, 9)), first.shape)
    }

    @Test fun ellipseTracksEndpointDistanceAndMovingRetainsShapeAtCanvasEdges() {
        val drag = SelectionDrag(doc, 84.5f, 22.7f, false, StudioTool.SelectEllipse)
        val ellipse = drag.preview(4.8f, 10.3f)
        assertEquals(CanvasArea(4, 10, 80, 12, SelectionShape.Ellipse), ellipse)
        assertEquals(CanvasArea(84, 22, 36, 42, SelectionShape.Ellipse), drag.preview(200f, 200f))
        val move = SelectionDrag(doc.copy(selection = ellipse), 5f, 11f, true)
        assertEquals(ellipse.copy(x = 40, y = 0), move.preview(1000f, -500f))
        assertEquals(CanvasArea(4, 10, 81, 13), SelectionDrag(doc, 84.5f, 22.7f, false).preview(4.8f, 10.3f))
    }

    @Test fun lassoIsPinnedByDefaultAndExistingPinsSurviveAllLayouts() {
        assertEquals("lasso", defaultToolPins.last())
        val pins = restoreToolPins("select_rect,select_ellipse,lasso")
        assertEquals(listOf("select_rect", "select_ellipse", "lasso"), pins)
        for (mode in WorkspaceMode.entries) {
            val state = StudioState().apply {
                document = doc.copy(selection = CanvasArea(1, 2, 15, 9, SelectionShape.Ellipse))
                applyStyle(StudioLayoutStyle(mode, pinnedTools = pins))
            }
            for (item in state.style.tools) {
                item.activate(state) { fail("Selection should activate a tool") }
                assertTrue(state.tool.selects)
                assertTrue(item.selected(state))
            }
            assertTrue(state.available(Command.Copy))
            assertTrue(state.available(Command.Cut))
            assertTrue(state.available(Command.Clear))
            assertTrue(state.available(Command.Filters))
            assertFalse(state.available(Command.Transform))
            assertFalse(state.available(Command.ResizeImage))
            assertFalse(state.available(Command.ResizeCanvas))
            assertFalse(state.available(Command.FlipLayerH))
            assertFalse(state.available(Command.FlipLayerV))
        }
    }
}
