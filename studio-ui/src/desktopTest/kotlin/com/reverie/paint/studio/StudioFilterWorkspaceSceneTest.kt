// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.Tabs
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getPluralString
import kotlin.test.*

class StudioFilterWorkspaceSceneTest {
    private val input = object : CanvasInput {
        override fun down(x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long, density: Float, isStylus: Boolean) {
            fail("Filter controls must not paint")
        }
        override fun move(x: Float, y: Float, pressure: Float, time: Long, isStylus: Boolean) = Unit
        override fun up() = Unit
        override fun cancel() = Unit
    }

    private val state = StudioState().apply {
        appearance.speed = UiAnimationSpeed.OFF
        val effect = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())
        document = StudioDocument(
            720, 480, listOf(
                StudioLayer(1, "Ink", true, false, 255),
                StudioLayer(2, "Effect", true, false, 255, node = effect),
            ), 1, false, false, false,
        )
    }
    private var edit by mutableStateOf<StudioCanvasFilter?>(null)
    private fun workspace() = Panel(950, 620) {
        StudioTheme(state, painting = true) {
            StudioWorkspace(state, "Page", ColorPainter(Color.Black), input, {}, {}, {}, edit = edit)
        }
    }

    private fun Panel.checkFullCanvas() {
        assertEquals(950, state.viewport.width)
        assertEquals(620, state.viewport.height)
        assertEquals(Offset.Zero, assertNotNull(edit).canvasOrigin)
        assertNull(findControl {
            it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Effect" } == true
        })
    }

    @Test fun libraryCountsOnlyEditablePaintInsideTheSelectedGroup() {
        val paint = LayerNode(depth = 1)
        state.document = state.document.copy(
            layers = listOf(
                StudioLayer(1, "A", true, false, 255, node = paint),
                StudioLayer(2, "B", true, true, 255, node = paint),
                StudioLayer(3, "C", true, false, 255, node = paint),
                StudioLayer(4, "Group", true, false, 255, node = LayerNode(LayerKind.Group)),
            ),
            active = 3,
        )
        val targets = state.filterTargets()
        assertEquals(listOf(0, 2), targets)
        workspace().use { panel ->
            edit = StudioCanvasFilter(state.document, targets, { null }, {}, {}, { edit = null })
            panel.settleDialog()
            panel.text(runBlocking { getPluralString(Res.plurals.filter_library_multi_layers, 2, 2) })
            panel.click(Res.string.common_back)
            assertNull(edit)
        }
    }

    @Test fun libraryAndDirectShortcutWorkWhenTheLayersTabCoversTheCanvas() {
        val layout = Workspace(Tabs(listOf(DockItem.CANVAS, DockItem.LAYERS), DockItem.LAYERS))
        state.workspace = layout
        val previews = mutableListOf<PixelFilterPreview>()
        val applied = mutableListOf<PixelFilterPlan>()
        fun open(command: Command) {
            edit = StudioCanvasFilter(
                state.document, state.filterTargets(), { null }, previews::add,
                apply = { applied += it; edit = null }, dismiss = { edit = null }, entry = command,
            )
        }
        workspace().use { panel ->
            panel.text("Effect")
            open(Command.FilterCategoryBlur)
            panel.settleDialog()
            assertTrue(previews.isEmpty())
            panel.click(Res.string.filter_name_gaussian_blur)
            panel.settleDialog()
            panel.checkFullCanvas()
            assertEquals(LayerAdjustment.Gaussian.encode(), previews.last().filter.value)
            panel.click(Res.string.common_discard)
            assertNull(edit)
            assertTrue(applied.isEmpty())
            assertEquals(layout, state.workspace)
            panel.text("Effect")

            open(Command.FilterHsv)
            panel.settleDialog()
            panel.checkFullCanvas()
            panel.click(Res.string.common_apply)
            assertNull(edit)
            assertEquals(LayerAdjustment.Hsv.encode(), applied.single().value)
            assertEquals(layout, state.workspace)
            panel.text("Effect")
        }
    }

    @Test fun zenModeRestoresWorkspacePinsAndCanvasCoordinatesInEveryLayout() {
        for (mode in WorkspaceMode.entries) {
            state.applyStyle(StudioLayoutStyle(mode, status = true, panelPinning = true))
            if (!state.studio) {
                state.showPanel(DockItem.LAYERS)
                state.togglePanelPin(DockItem.LAYERS)
            }
            val layout = state.workspace
            val pins = state.pinnedPanels
            workspace().use { panel ->
                panel.text("Effect")
                val viewport = state.viewport
                val width = viewport.width
                val height = viewport.height
                viewport.reset()
                viewport.mirror()
                viewport.applyGesture(viewport.view.copy(zoom = 1.3f, panX = -21f, panY = 31f, rotation = 42f))
                val marker = Offset(120f, 320f)
                val original = viewport.docToScreen(marker)
                state.toggleZenMode()
                panel.settleDialog()
                assertEquals(950, viewport.width)
                assertEquals(620, viewport.height)
                assertNull(panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Effect" } == true
                })
                state.toggleZenMode()
                panel.settleDialog()
                panel.text("Effect")
                assertEquals(layout, state.workspace)
                assertEquals(pins, state.pinnedPanels)
                assertEquals(width, viewport.width)
                assertEquals(height, viewport.height)
                assertTrue(viewport.mirrored)
                assertTrue((viewport.docToScreen(marker) - original).getDistance() < .01f, mode.name)
            }
        }
    }

    @Test fun onlyEnteringAdjustmentClosesTheLayerPopupAndOtherPinsSurvive() {
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED, panelPinning = true))
        state.showPanel(DockItem.BRUSH)
        state.togglePanelPin(DockItem.BRUSH)
        state.showPanel(DockItem.LAYERS)
        fun open(entry: Command) {
            edit = StudioCanvasFilter(
                state.document, state.filterTargets(), { null }, {},
                apply = { edit = null }, dismiss = { edit = null }, entry = entry,
            )
        }
        workspace().use { panel ->
            open(Command.FilterCategoryBlur)
            panel.settleDialog()
            panel.click(Res.string.common_back)
            panel.settleDialog()
            assertTrue(state.panelVisible(DockItem.LAYERS))
            open(Command.FilterCategoryBlur)
            panel.settleDialog()
            panel.click(Res.string.filter_name_gaussian_blur)
            panel.settleDialog()
            panel.click(Res.string.common_apply)
            panel.settleDialog()
            assertNull(edit)
            assertFalse(state.panelVisible(DockItem.LAYERS))
            assertEquals(listOf(DockItem.BRUSH), state.pinnedPanels)

            state.showPanel(DockItem.LAYERS)
            open(Command.FilterHsv)
            panel.settleDialog()
            panel.click(Res.string.common_discard)
            panel.settleDialog()
            assertNull(edit)
            assertFalse(state.panelVisible(DockItem.LAYERS))
            assertEquals(listOf(DockItem.BRUSH), state.pinnedPanels)
        }
    }

    @Test fun adjustingLayerHidesDockRailsAndStatusThenRestoresTheViewInEveryLayout() {
        for (mode in WorkspaceMode.entries) {
            state.applyStyle(StudioLayoutStyle(mode, status = true, panelPinning = true))
            if (!state.studio) {
                state.showPanel(DockItem.LAYERS)
                state.togglePanelPin(DockItem.LAYERS)
            }
            val layout = state.workspace
            val pins = state.pinnedPanels
            workspace().use { panel ->
                panel.text("Effect")
                val viewport = state.viewport
                val width = viewport.width
                val height = viewport.height
                viewport.reset()
                viewport.mirror()
                viewport.applyGesture(viewport.view.copy(zoom = 1.3f, panX = 21f, panY = -18f, rotation = 27f))
                val marker = Offset(320f, 130f)
                val original = viewport.docToScreen(marker)
                edit = StudioCanvasFilter.layer(
                    state.document, 1, { null }, {}, { fail("Unexpected commit") }, { edit = null },
                )
                panel.settleDialog()
                panel.checkFullCanvas()
                panel.click(Res.string.common_discard)
                panel.settleDialog()
                assertNull(edit)
                assertEquals(layout, state.workspace)
                assertEquals(pins - DockItem.LAYERS, state.pinnedPanels)
                if (state.studio) panel.text("Effect") else assertFalse(state.panelVisible(DockItem.LAYERS))
                assertEquals(width, viewport.width)
                assertEquals(height, viewport.height)
                assertTrue(viewport.mirrored)
                assertTrue((viewport.docToScreen(marker) - original).getDistance() < .01f, mode.name)
            }
        }
    }
}
