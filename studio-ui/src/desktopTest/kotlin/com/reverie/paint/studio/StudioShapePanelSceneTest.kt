// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.ShapePivot
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioShapePanelSceneTest {
    private fun state(mode: WorkspaceMode = WorkspaceMode.STUDIO) = StudioState().apply {
        applyStyle(StudioLayoutStyle(mode))
        appearance.speed = UiAnimationSpeed.OFF
        document = StudioDocument(
            640, 420, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, false, false,
        )
        tool = StudioTool.Rectangle
        shape.reset(initialPos = Offset(108f, 70f))
        shape.p2 = Offset(215f, 175f)
    }

    private fun Panel.hasLabel(id: StringResource): Boolean {
        val label = runBlocking { getString(id) }
        return findControl {
            it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        } != null
    }

    @Test fun everyWorkspaceCanDuplicateCancelAndCommitWithoutDrawingUnderThePanel() {
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) = fail("Shape panel click reached the canvas")
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() = Unit
            override fun cancel() = Unit
        }
        for (mode in WorkspaceMode.entries) {
            val state = state(mode)
            val events = mutableListOf<Boolean>()
            state.onShapeCommit = { copy ->
                events += copy
                if (copy) state.shape.duplicate() else state.shape.clear()
            }
            Panel(1240, 750) {
                StudioTheme(state, painting = true) {
                    StudioWorkspace(state, "Ink", ColorPainter(Color.Black), input, {}, {}, {})
                }
            }.use { panel ->
                panel.click(Res.string.shape_duplicate)
                assertEquals(listOf(true), events, mode.name)
                assertTrue(state.shape.centeredCopy)
                panel.click(Res.string.cancel)
                assertEquals(listOf(true), events, mode.name)
                assertFalse(state.shape.active)
                assertFalse(panel.hasLabel(Res.string.shape_duplicate))
                state.shape.reset(initialPos = Offset(32f, 24f))
                state.shape.p2 = Offset(174f, 96f)
                panel.settleDialog()
                panel.click(Res.string.common_confirm)
                assertEquals(listOf(true, false), events, mode.name)
                assertFalse(state.shape.active)
            }
        }
    }

    @Test fun pivotAndNodeControlsEditTheSameShapeAcrossTypeChanges() {
        val state = state()
        val shape = state.shape
        shape.duplicate()
        Panel(1080, 760) {
            CompositionLocalProvider(LocalToolPopupCount provides state.toolPopupCount) {
                StudioTheme(state, painting = true) { StudioShapePanel(state) }
            }
        }.use { panel ->
            fun selectMenuItem(trigger: StringResource, item: StringResource) {
                panel.click(trigger)
                // The popup is mounted and positioned in separate frames even with motion disabled.
                panel.settleDialog()
                assertTrue(state.toolPopupOpen)
                panel.click(item)
                panel.settleDialog()
                assertFalse(state.toolPopupOpen)
            }

            selectMenuItem(Res.string.shape_pivot, Res.string.shape_pivot_bottom_left)
            assertEquals(ShapePivot.BOTTOM_LEFT, shape.effectivePivot)
            assertFalse(shape.centeredCopy)
            selectMenuItem(Res.string.shape_type_rect, Res.string.shape_type_polyline)
            assertEquals(StudioTool.Polyline, state.tool)
            assertEquals(ShapeType.POLYLINE, shape.type)
            assertFalse(panel.hasLabel(Res.string.shape_pivot))
            assertFalse(panel.hasLabel(Res.string.shape_style_stroke))
            assertEquals(2, shape.nodes.size)
            panel.text(runBlocking { getPluralString(Res.plurals.shape_node_count, 2, 2) })
            panel.click(Res.string.shape_close)
            assertTrue(shape.closed)
            selectMenuItem(Res.string.shape_type_polyline, Res.string.shape_type_polygon)
            assertEquals(StudioTool.Polygon, state.tool)
            assertFalse(panel.hasLabel(Res.string.shape_close))
            assertTrue(shape.closed)
            selectMenuItem(Res.string.shape_type_polygon, Res.string.shape_type_bezier)
            assertEquals(StudioTool.Bezier, state.tool)
            panel.click(Res.string.selection_undo_point)
            assertEquals(0, shape.selectedNodeIndex)
            panel.text(runBlocking { getPluralString(Res.plurals.shape_node_count, 1, 1) })
            var duplicated = false
            state.onShapeCommit = { duplicated = true }
            panel.click(Res.string.shape_duplicate)
            assertFalse(duplicated)
            panel.click(Res.string.selection_undo_point)
            assertEquals(-1, shape.selectedNodeIndex)
            assertFalse(panel.hasLabel(Res.string.selection_undo_point))
        }
    }

    @Test fun shapeShortcutsPreserveTheSubtypeAndDoNotConfirmDuringADrag() {
        val state = state()
        state.cancelShape()
        state.tool = StudioTool.Brush
        state.shortcuts = StudioShortcuts.decode("tool_shapes\tF6\ntool_bezier\tF7\ntool_polygon\tF8")
        fun press(key: Key, drawing: Boolean = false) {
            assertTrue(studioKey(state, KeyEvent(key, KeyEventType.KeyDown), drawing, { fail() }) { fail() })
            studioKey(state, KeyEvent(key, KeyEventType.KeyUp), drawing, { fail() }) { fail() }
        }
        press(Key.F7)
        assertEquals(StudioTool.Bezier, state.tool)
        state.tool = StudioTool.Brush
        press(Key.F6)
        assertEquals(StudioTool.Bezier, state.tool)
        press(Key.F8)
        assertEquals(StudioTool.Polygon, state.tool)
        assertEquals(StudioTool.Brush, state.lastTool)
        state.shape.reset()
        press(Key.Enter, drawing = true)
        assertTrue(state.shape.active)
        press(Key.Escape, drawing = true)
        assertFalse(state.shape.active)
        state.tool = StudioTool.Star
        state.shape.reset()
        state.shape.p2 = Offset(100f, 100f)
        press(Key.NumPadEnter)
        assertFalse(state.shape.active)
    }
}
