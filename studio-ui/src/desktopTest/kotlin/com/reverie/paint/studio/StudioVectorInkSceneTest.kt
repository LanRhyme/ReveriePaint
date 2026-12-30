// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import java.util.Locale
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

class StudioVectorInkSceneTest {
    private val edits = mutableListOf<LayerEdit>()
    private val lines = StudioLayer(32, "Lines", true, false, 255, node = LayerNode(LayerKind.Vector))
    private val state = StudioState().also {
        it.document = StudioDocument(32, 32, listOf(lines), 0, false, false, false)
    }

    private fun Panel.addVector() {
        click(Res.string.layer_more_types)
        settleBrushTab()
        click(Res.string.layer_type_vector)
    }

    @Test fun menuCreatesLocalizedVectorLayersAndIncludesLocalizedToolsAndWarnings() {
        val original = Locale.getDefault()
        val display = Locale.getDefault(Locale.Category.DISPLAY)
        val format = Locale.getDefault(Locale.Category.FORMAT)
        try {
            val warnings = mutableSetOf<String>()
            for (language in listOf("en", "zh-CN", "zh-TW", "ja", "cat")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                state.appLanguage = language
                val label = runBlocking { getString(Res.string.layer_type_vector) }
                val tag = runBlocking { getString(Res.string.layer_tag_vector_prefix) }
                val modes = runBlocking {
                    listOf(
                        Res.string.vector_ink_draw, Res.string.vector_ink_trim, Res.string.vector_ink_join,
                        Res.string.vector_ink_widen, Res.string.vector_ink_narrow,
                    ).map { getString(it) }
                }
                assertEquals(5, modes.filter(String::isNotBlank).distinct().size)
                warnings += runBlocking { getString(Res.string.layer_vector_rasterize_desc) }
                Panel(440, 720) {
                    StudioTheme(state, painting = true) { StudioLayers(state, {}, edits::add) }
                }.use { panel ->
                    panel.text(tag)
                    panel.addVector()
                    assertEquals(LayerEdit.Node(0, NodeAction.AddVector, name = label), edits.single(), language)
                    edits.clear()
                }
            }
            assertEquals(5, warnings.size)
        } finally {
            Locale.setDefault(original)
            Locale.setDefault(Locale.Category.DISPLAY, display)
            Locale.setDefault(Locale.Category.FORMAT, format)
        }
    }

    @Test fun foldedGroupCreatesASiblingInsteadOfInsertingInsideIt() {
        val child = lines.copy(node = lines.node.copy(depth = 1))
        val group = StudioLayer(33, "Folder", true, false, 255, node = LayerNode(LayerKind.Group))
        state.document = state.document.copy(layers = listOf(child, group), active = 1)
        Panel(440, 720) {
            StudioTheme(state, painting = true) { StudioLayers(state, {}, edits::add) }
        }.use { panel ->
            panel.click(Res.string.layer_collapse)
            panel.settleBrushTab()
            panel.addVector()
            val edit = assertIs<LayerEdit.Node>(edits.single())
            assertEquals(1, edit.index)
            assertEquals(NodeAction.AddVectorAbove, edit.action)
        }
    }

    @Test fun floatingModesReturnFromBothErasersAndFoldWithoutLosingTheChoice() {
        Panel(520, 320) {
            StudioTheme(state, painting = true) { StudioVectorInkPanel(state) }
        }.use { panel ->
            panel.click(Res.string.vector_ink_trim)
            assertEquals(StudioVectorInkMode.Trim, state.vectorInkMode)
            state.tool = StudioTool.Eraser
            panel.settleBrushTab()
            panel.click(Res.string.tool_eraser)
            assertEquals(StudioTool.Eraser, state.tool)
            assertEquals(StudioVectorInkMode.Trim, state.vectorInkMode)
            panel.click(Res.string.vector_ink_join)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(StudioVectorInkMode.Join, state.vectorInkMode)
            state.toggleBrushEraseMode()
            panel.settleBrushTab()
            panel.click(Res.string.vector_ink_widen)
            assertFalse(state.brushEraseMode)
            panel.click(Res.string.collapse)
            panel.settleBrushTab()
            panel.click(Res.string.layer_type_vector)
            panel.settleBrushTab()
            assertEquals(StudioVectorInkMode.Widen, state.vectorInkMode)
            panel.click(Res.string.vector_ink_narrow)
            assertEquals(StudioVectorInkMode.Narrow, state.vectorInkMode)
            panel.click(Res.string.vector_ink_draw)
            assertEquals(StudioVectorInkMode.Draw, state.vectorInkMode)
        }
    }

    private fun Panel.absent(label: StringResource) {
        val name = runBlocking { getString(label) }
        assertNull(findControl {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == name } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true
        }, name)
    }

    @Test fun detailsOfferActiveLineActionsAndRespectSelectionChanges() {
        Panel(440, 1100) {
            StudioTheme(state, painting = true) {
                StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
            }
        }.use { panel ->
            panel.click(Res.string.layer_clear)
            panel.click(Res.string.layer_op_flip_h)
            panel.click(Res.string.layer_op_flip_v)
            val expected = listOf(Command.Clear, Command.FlipLayerH, Command.FlipLayerV)
            assertEquals<List<LayerEdit>>(expected.map { LayerEdit.Action(0, lines.id, it) }, edits)
            edits.clear()
            state.document = state.document.copy(selection = CanvasArea(0, 0, 8, 8))
            panel.settleDialog()
            panel.click(Res.string.layer_op_flip_h)
            panel.click(Res.string.layer_op_flip_v)
            panel.click(Res.string.layer_clear)
            assertEquals(LayerEdit.Action(0, lines.id, Command.Clear), edits.single())
        }
    }

    @Test fun filterReturnCannotAddressAnInactiveDrawing() {
        val child = lines.copy(node = lines.node.copy(depth = 1))
        val group = StudioLayer(33, "Folder", true, false, 255, node = LayerNode(LayerKind.Group))
        state.document = state.document.copy(layers = listOf(child, group), active = 1)
        val target = FilterLayerReturn(lines.id)
        Panel(440, 1100) {
            StudioTheme(state, painting = true) {
                StudioLayerPanel(state, {}, edits::add, closeQuickDetails = null, fromFilter = target)
            }
        }.use { panel ->
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.layer_settings_title) })
            panel.absent(Res.string.layer_clear)
            panel.absent(Res.string.layer_op_flip_h)
            panel.absent(Res.string.layer_op_flip_v)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun foldedAndWideSelectionMenusKeepNewLayerActionsWithoutInPlaceTransforms() {
        state.tool = StudioTool.Lasso
        state.document = state.document.copy(selection = CanvasArea(0, 0, 8, 8))
        for (width in listOf(284, 960)) {
            val commands = mutableListOf<Command>()
            Panel(width, 520) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    StudioSelectionPanel(state, commands::add, { _, _ -> }, savedEnabled = true)
                }
            }.use { panel ->
                for (label in listOf(Res.string.selection_copy_new, Res.string.selection_cut_new)) {
                    panel.click(if (width == 284) Res.string.common_more else Res.string.selection_copy_cut)
                    panel.absent(Res.string.selection_copy_cur)
                    panel.absent(Res.string.selection_cut_cur)
                    panel.click(label)
                }
                panel.click(Res.string.selection_erase_description)
                val expected = listOf(Command.CopySelectionNew, Command.CutSelectionNew, Command.EraseSelection)
                assertEquals(expected, commands)
            }
        }
    }

    @Test fun fullDocumentStillErasesLinesAndOffersInPlaceEditsOnPaint() {
        val full = StudioState(RasterLimits(64, 4096, 2, 4096 * 5, 255))
        val paint = StudioLayer(31, "Paint", true, false, 255)
        full.tool = StudioTool.Lasso
        full.document = state.document.copy(layers = listOf(lines, paint), selection = CanvasArea(0, 0, 8, 8))
        val commands = mutableListOf<Command>()
        Panel(960, 520) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioSelectionPanel(full, commands::add, { _, _ -> }, savedEnabled = true)
            }
        }.use { panel ->
            panel.absent(Res.string.selection_copy_cut)
            panel.click(Res.string.selection_erase_description)
            full.document = full.document.copy(active = 1)
            panel.settleDialog()
            panel.click(Res.string.selection_copy_cut)
            panel.click(Res.string.selection_copy_cur)
            assertEquals(listOf(Command.EraseSelection, Command.CopySelectionHere), commands)
        }
    }

    @Test fun detailsAndShortcutAskForTheSameUndoableConversion() {
        Panel(440, 910) {
            StudioTheme(state, painting = true) {
                StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
                VectorRasterizationDialog(state, edits::add)
            }
        }.use { panel ->
            panel.click(Res.string.layer_vector_rasterize)
            panel.settleDialog()
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            assertNull(state.pendingVectorRasterization)
            state.requestVectorRasterization()
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_rasterize_confirm)
            assertEquals(LayerEdit.Node(0, NodeAction.Rasterize), edits.single())
        }
    }
}
