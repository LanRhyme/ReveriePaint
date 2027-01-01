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
import com.reverie.paint.model.PenTilt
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
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioFilterWorkspaceSceneTest {
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            fail("Filter controls must not paint")
        }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = Unit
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
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED))
        val targets = state.filterTargets()
        assertEquals(listOf(0, 2), targets)
        workspace().use { panel ->
            edit = StudioCanvasFilter(state.document, targets, { null }, {}, {}, { edit = null })
            panel.settleDialog()
            panel.text(runBlocking { getPluralString(Res.plurals.filter_library_multi_layers, 2, 2) })
            panel.click(Res.string.common_back)
            panel.settleDialog()
            assertNull(edit)
            assertTrue(state.panelVisible(DockItem.LAYERS))
            panel.text("Group")
            assertEquals(3, state.document.active)
        }
    }

    @Test fun aSoleChildTargetCannotOpenCommandsForItsParentOrAReplacementDocument() {
        val child = StudioLayer(7, "Paint", true, false, 255, node = LayerNode(depth = 1))
        val parent = StudioLayer(8, "Group", true, false, 255, node = LayerNode(LayerKind.Group))
        state.document = state.document.copy(layers = listOf(child, parent), active = 1)
        val targets = state.filterTargets()
        assertEquals(listOf(0), targets)
        val library = StudioCanvasFilter(state.document, targets, { null }, {}, {}, { edit = null })
        assertEquals(child.id, assertNotNull(library.layerReturn(state.document)).detailId)
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED))
        val edits = mutableListOf<LayerEdit>()
        Panel(640, 1120) {
            StudioTheme(state, painting = true) {
                StudioWorkspace(
                    state, "Page", ColorPainter(Color.Black), input, {},
                    onCommand = { fail("Command $it would act on the active group") },
                    onLayerEdit = edits::add, edit = edit,
                )
            }
        }.use { panel ->
            edit = library
            panel.settleDialog()
            panel.click(Res.string.common_back)
            panel.settleDialog()
            assertNull(edit)
            assertEquals(parent, state.document.current)
            val title = runBlocking { getString(Res.string.layer_settings_title) }
            panel.text(title)
            panel.click(Res.string.layer_label_blue)
            assertEquals(LayerEdit.ColorLabel(0, 5), edits.single())
            panel.click(Res.string.style_blend)
            panel.settleDialog()
            panel.click(Res.string.blend_multiply)
            assertEquals(LayerEdit.Blend(0, LayerMode.Multiply), edits.last())
            panel.click(Res.string.common_back)
            panel.settleDialog()
            panel.text(title)

            edits.clear()
            panel.click(Res.string.layer_clear)
            panel.click(Res.string.layer_op_flip_h)
            panel.click(Res.string.layer_op_flip_v)
            panel.click(Res.string.layer_op_duplicate)
            val commands = listOf(Command.Clear, Command.FlipLayerH, Command.FlipLayerV, Command.Duplicate)
            assertEquals<List<LayerEdit>>(commands.map { LayerEdit.Action(0, child.id, it) }, edits)
            assertEquals(parent, state.document.current)

            state.showPanel(DockItem.LAYERS, false)
            panel.settleDialog()
            edit = library
            panel.settleDialog()
            state.document = state.document.copy(layers = listOf(child.copy(id = 9), parent))
            panel.settleDialog()
            panel.click(Res.string.common_back)
            panel.settleDialog()
            assertNull(edit)
            assertFalse(state.panelVisible(DockItem.LAYERS))
            assertEquals(parent, state.document.current)
        }
    }

    @Test fun libraryBackOpensDetailsThenListWithoutMovingTheDockOrLeavingAStaleRequest() {
        val title = runBlocking { getString(Res.string.layer_settings_title) }
        for (mode in WorkspaceMode.entries) {
            state.applyStyle(StudioLayoutStyle(mode, panelPinning = true))
            val dock = Workspace(Tabs(listOf(DockItem.CANVAS, DockItem.LAYERS), DockItem.CANVAS), locked = true)
            state.workspace = dock
            workspace().use { panel ->
                fun openLibrary() {
                    edit = StudioCanvasFilter(state.document, listOf(1), { null }, {}, {}, { edit = null })
                    panel.settleDialog()
                }
                openLibrary()
                panel.click(Res.string.common_back)
                panel.settleDialog()
                assertNull(edit)
                panel.text(title)
                assertEquals(dock, state.workspace)
                panel.click(Res.string.common_back)
                panel.settleDialog()
                panel.text("Effect")
                assertEquals(dock, state.workspace)
                panel.click(450f, 290f)
                panel.settleDialog()
                assertFalse(state.panelVisible(DockItem.LAYERS))
                if (!state.studio) {
                    state.showPanel(DockItem.LAYERS)
                    panel.settleDialog()
                    panel.text("Effect")
                    state.showPanel(DockItem.LAYERS, false)
                    panel.settleDialog()
                }
                openLibrary()
                panel.click(450f, 290f)
                panel.settleDialog()
                assertNull(edit)
                assertNull(panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == title } == true
                })
                assertEquals(dock, state.workspace)
            }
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
