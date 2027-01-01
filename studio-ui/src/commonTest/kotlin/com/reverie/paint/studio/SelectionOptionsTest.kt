// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.workspace.WorkspaceMode
import kotlin.test.*

class SelectionOptionsTest {
    @Test fun settingsClampToEngineRangesAndKeepReferenceOnlyWhereSupported() {
        assertEquals(SelectionOptions(24, 1, 4, 0, 0, 0), SelectionOptions())
        val invalid = SelectionOptions(-10, -1, 99, Int.MIN_VALUE, 54, -2)
        assertEquals(SelectionOptions(1, 1, 16, -64, 32, 0), invalid.normalized())
        val reference = SelectionOptions(sampleLayers = LayerSampling.REFERENCE)
        assertSame(reference, reference.normalized(allowReference = true))
        assertEquals(SelectionOptions(), reference.normalized())
        val state = StudioState()
        state.selectionOptions = SelectionOptions(101, 0, -1, 85, -3, 88)
        assertEquals(SelectionOptions(100, 0, 0, 64, 0, 32), state.selectionOptions)
    }

    @Test fun toleranceUsesScreenDensityRatherThanZoomAndClampsToLimits() {
        assertFalse(startsToleranceDrag(23f, 0f, 2f))
        assertTrue(startsToleranceDrag(0f, 24f, 2f))
        assertTrue(startsToleranceDrag(18f, 18f, 2f))
        assertFalse(startsToleranceDrag(Float.NaN, 0f, 1f))
        assertEquals(34, draggedTolerance(24, 50f, 2f))
        assertEquals(14, draggedTolerance(24, -50f, 2f))
        assertEquals(1, draggedTolerance(24, -Float.MAX_VALUE, 1f))
        assertEquals(100, draggedTolerance(24, Float.MAX_VALUE, 1f))
        assertEquals(24, draggedTolerance(24, Float.NaN, 1f))
        assertEquals(24, draggedTolerance(24, 50f, 0f))
    }

    @Test fun androidToolIdsRestoreAndActivateInEveryLayout() {
        val pins = restoreToolPins("select_polygon,magicwand,select_similar")
        assertEquals(listOf("select_polygon", "magicwand", "select_similar"), pins)
        for (mode in WorkspaceMode.entries) {
            val state = StudioState()
            state.applyStyle(state.style.copy(mode = mode, pinnedTools = pins))
            assertEquals(pins, state.style.tools.map { it.id })
            for (entry in state.style.tools) {
                assertEquals(ToolGroup.SELECTION, entry.group)
                entry.activate(state) { fail("Expected tool selection") }
                assertTrue(state.tool.selects)
                assertEquals("tool_" + entry.id, state.tool.bindingId)
                assertEquals(entry.id != "select_polygon", state.tool.colorSelects)
            }
        }
    }

    @Test fun startingAPolygonOrMultipartLassoDismissesTheUndoBarAndDisarmsItsTarget() {
        val state = StudioState()
        state.document = StudioDocument(200, 200, emptyList(), -1, false, false, false)
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) =
                fail("Draft must own the gesture")
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = fail("Unexpected move")
            override fun up() = fail("Unexpected release")
            override fun cancel() = fail("Unexpected cancel")
        }
        val adapter = LassoInput(state, input) { _, _ -> fail("Unexpected selection") }
        val history = state.history.session
        for (mode in listOf(LassoSubMode.FREEHAND, LassoSubMode.POLYLINE, LassoSubMode.HYBRID)) {
            state.tool = if (mode == LassoSubMode.FREEHAND) StudioTool.SelectPolygon else StudioTool.Lasso
            state.lasso.mode = mode
            history.recordAction(0L, fromPanel = true)
            history.align(2, 1, 0L)
            history.dragTo(3)
            assertEquals(1, history.nextStep())
            adapter.down(-1f, 30f, 1f, state.tool)
            adapter.up()
            assertTrue(history.visible)
            adapter.down(30f, 30f, 1f, state.tool)
            assertFalse(history.needsCounts)
            assertFalse(state.canShowUndoBar)
            adapter.up()
            assertEquals(1, state.lasso.count)
            assertFalse(state.canShowUndoBar)
            history.align(2, 1, 1L)
            assertFalse(history.visible)
            state.lasso.undo()
            assertTrue(state.canShowUndoBar)
            history.recordAction(2L, fromPanel = true)
            history.align(2, 1, 2L)
            assertTrue(history.visible)
            assertEquals(0, history.nextStep())
        }
    }

    @Test fun polygonUsesDownCoordinatesAndExplicitClosureRegardlessOfSavedLassoMode() {
        val state = StudioState()
        val doc = StudioDocument(200, 200, emptyList(), -1, false, false, false)
        state.document = doc
        state.lasso.mode = LassoSubMode.HYBRID
        state.tool = StudioTool.SelectPolygon
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) =
                fail("Polygon tool should own the gesture")
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = fail("Unexpected move")
            override fun up() = fail("Unexpected release")
            override fun cancel() = fail("Unexpected cancel")
        }
        val commits = mutableListOf<List<Int>>()
        val adapter = LassoInput(state, input) { points, original ->
            assertSame(doc, original)
            commits += points.toList()
        }
        fun vertex(x: Int, y: Int, cancel: Boolean = false) {
            adapter.down(x.toFloat(), y.toFloat(), 1f, state.tool)
            adapter.move(123f, 145f, 1f)
            if (cancel) adapter.cancel() else adapter.up()
        }
        vertex(30, 30)
        vertex(120, 30, cancel = true)
        vertex(-1, 0, cancel = true)
        vertex(100, 30)
        assertEquals(2, state.lasso.count)
        assertFalse(state.lasso.canFinish)
        vertex(100, 115)
        vertex(31, 33)
        assertEquals(4, state.lasso.count)
        assertTrue(commits.isEmpty())
        state.lasso.undo()
        state.lasso.finish(doc) { points, _ -> commits += points.toList() }
        assertEquals(listOf(30, 30, 100, 30, 100, 115), commits.single())
        state.tool = StudioTool.Lasso
        assertEquals(LassoSubMode.HYBRID, state.lasso.mode)
        assertFalse(state.lasso.active)
    }
}
