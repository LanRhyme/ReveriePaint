// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import androidx.compose.ui.unit.dp
import kotlin.test.*

class PaintingToolsTest {
    @Test fun everyToolIsReachableOnceAndGroupsUseAndroidOrder() {
        assertEquals(studioToolbar.size, studioToolbar.map { it.id }.distinct().size)
        val tools = studioToolbar.filterIsInstance<StudioToolbarEntry.Tool>().map { it.tool }
        val shapes = ShapeType.entries.map { it.studioTool }
        assertEquals(9, shapes.distinct().size)
        assertEquals(ShapeType.entries, shapes.map { it.shapeType })
        assertEquals(StudioTool.entries.toSet(), (tools + shapes).toSet())
        assertTrue(tools.none { it in shapes })
        assertSame(StudioToolbarEntry.Shapes, studioToolbar.single { it.group == ToolGroup.SHAPES })
        val pinned = StudioLayoutStyle().tools
        val groups = paintingToolGroups(studioToolbar, pinned) { it.group }
        assertEquals(ToolGroup.entries.drop(1), groups.keys.toList())
        assertEquals(studioToolbar.filterNot { it in pinned }, groups.values.flatten())
        assertTrue(paintingToolGroups(studioToolbar, studioToolbar) { it.group }.isEmpty())
    }

    @Test fun shapeEntryReopensTheLastTypeWhileIndividualPinsAndShortcutsStayDirect() {
        val state = StudioState()
        val pins = restoreToolPins("shapes,rectangle,ellipse,line,star,select_polygon")
        assertEquals(listOf("shapes", "rectangle", "ellipse", "line", "star", "select_polygon"), pins)
        val buttons = StudioLayoutStyle(pinnedTools = pins).tools
        val shapes = buttons.first()
        assertEquals(listOf("tool_shapes"), supportedTopBarActions(listOf("tool_shapes")))
        shapes.activate(state) { fail() }
        assertEquals(StudioTool.Rectangle, state.tool)
        state.tool = StudioTool.Bezier
        assertTrue(shapes.selected(state))
        state.tool = StudioTool.Brush
        shapes.activate(state) { fail() }
        assertEquals(StudioTool.Bezier, state.tool)
        buttons.single { it.id == "star" }.activate(state) { fail() }
        assertEquals(StudioTool.Star, state.tool)
        assertEquals(StudioTool.Ellipse, state.shortcuts.owner("O"))
        buttons.last().activate(state) { fail() }
        assertEquals(StudioTool.SelectPolygon, state.tool)
        assertFalse(shapes.selected(state))
    }

    @Test fun reorderCancelAndBulkActionsKeepStableSelectionAndOrder() {
        val draft = ToolbarDraft(listOf("a", "b", "c"), listOf("c", "c", "a", "x"))
        assertEquals(listOf("c", "a", "b"), draft.ordered.toList())
        draft.begin("c")
        assertTrue(draft.move(2))
        assertFalse(draft.move(-1))
        assertEquals(listOf("c", "a"), draft.result())
        draft.finish(cancel = true)
        assertEquals(listOf("c", "a", "b"), draft.ordered.toList())
        draft.begin("c")
        draft.move(2)
        draft.finish()
        draft.toggle("b", true)
        assertEquals(listOf("a", "b", "c"), draft.result())
        draft.enableAll(false)
        assertTrue(draft.result().isEmpty())
        draft.enableAll(true)
        assertEquals(draft.ordered.toList(), draft.result())
        draft.reset(listOf("b", "a"))
        assertEquals(listOf("b", "a"), draft.result())
    }

    @Test fun toolActionsReuseBrushEditorAndWorkspaceLock() {
        val state = StudioState()
        val mixer = studioToolbar.single { it.id == "mixing_palette" }
        val brush = studioToolbar.single { it.id == "brush" }
        val gradients = studioToolbar.single { it.id == "radial_gradient" }
        val commands = mutableListOf<Command>()
        for (mode in WorkspaceMode.entries) {
            state.applyStyle(state.style.copy(mode = mode))
            state.showPanel(DockItem.BRUSH, false)
            state.showPanel(DockItem.MIXING, false)
            gradients.activate(state, commands::add)
            assertEquals(StudioTool.RadialGradient, state.tool)
            assertEquals(1, state.gradient.kind)
            brush.activate(state, commands::add)
            assertFalse(state.panelVisible(DockItem.BRUSH))
            brush.activate(state, commands::add)
            assertTrue(state.panelVisible(DockItem.BRUSH))
            mixer.activate(state, commands::add)
            assertTrue(mixer.selected(state))
            mixer.activate(state, commands::add)
            assertFalse(mixer.selected(state))
        }
        state.applyStyle(StudioLayoutStyle())
        state.workspace = state.workspace.hide(DockItem.MIXING).copy(locked = true)
        assertFalse(mixer.enabled(state))
        mixer.activate(state, commands::add)
        assertFalse(mixer.selected(state))
        val transform = studioToolbar.single { it.id == "transform" }
        transform.activate(state, commands::add)
        assertTrue(commands.isEmpty())
        state.document = StudioDocument(12, 16, listOf(StudioLayer(1, "A", true, false, 255)), 0, false, false, false)
        transform.activate(state, commands::add)
        assertEquals(listOf(Command.Transform), commands)
    }

    @Test fun pinnedPanelsSurviveTemporaryEditorsAndCloseInReverseOrder() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            val state = StudioState()
            val original = state.workspace
            val panels = listOf(DockItem.COLOR, DockItem.BRUSH, DockItem.LAYERS)
            state.applyStyle(StudioLayoutStyle(mode))
            state.showPanel(DockItem.COLOR)
            state.togglePanelPin(DockItem.COLOR)
            assertTrue(state.pinnedPanels.isEmpty())
            state.applyStyle(state.style.copy(panelPinning = true))
            for (item in panels) {
                state.showPanel(item)
                state.togglePanelPin(item)
                assertTrue(state.panelVisible(item))
                assertNull(state.overlay)
            }
            state.showPanel(DockItem.MIXING)
            state.togglePanelPin(DockItem.MIXING)
            assertEquals(panels, state.pinnedPanels)
            assertTrue(state.dismissOverlayPanel())
            assertNull(state.overlay)
            for (item in panels.reversed()) {
                assertTrue(state.panelVisible(item))
                assertTrue(state.dismissOverlayPanel())
                assertFalse(state.panelVisible(item))
            }
            assertFalse(state.dismissOverlayPanel())
            state.showPanel(DockItem.LAYERS)
            state.togglePanelPin(DockItem.LAYERS)
            state.applyStyle(state.style.selectMode(WorkspaceMode.STUDIO))
            assertTrue(state.pinnedPanels.isEmpty())
            assertEquals(original, state.workspace)
            assertFalse(state.dismissOverlayPanel())
            state.applyStyle(state.style.selectMode(mode))
            assertTrue(state.style.panelPinning)
            assertFalse(state.panelVisible(DockItem.LAYERS))
        }
    }

    @Test fun popupIncludesBarsSharingItsSlotAndUsesToolSpecificInset() {
        for (edge in PanelEdge.entries) for (alignment in PanelAlignment.entries) {
            val position = PanelPosition(edge, alignment)
            val config = FloatingUiConfig(
                enabled = true, sliderRailPosition = position, topBarPosition = position, toolRailPosition = position,
            )
            val expected = paintingPopupPlacement(position, config.popupInwardMarginDp(position).dp, 24.dp)
            assertEquals(expected, allToolsPlacement(config, leftHand = true))
        }
    }
}
