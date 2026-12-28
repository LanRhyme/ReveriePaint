// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioRasterizeSceneTest {
    private val paint = StudioLayer(1, "Ink", true, false, 255)
    private val adjustment = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())
    private val filter = StudioLayer(2, "Result", true, false, 255, node = adjustment)
    private val state = StudioState().apply {
        document = StudioDocument(64, 64, listOf(paint, filter), 1, false, false, false)
    }
    private val edits = mutableListOf<LayerEdit>()
    private val title = runBlocking { getString(Res.string.layer_rasterize_dialog_title) }

    private fun panel() = Panel(440, 940) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioLayers(state, {}, edits::add) }
    }

    private fun Panel.confirmation() = findControl { config ->
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true
    }

    private fun Panel.rasterizeFromMenu() {
        click(Res.string.layer_more_types)
        settleDialog()
        // RevoDropdownMenu limits its height even when the panel fills the window.
        val item = text(runBlocking { getString(Res.string.layer_op_rasterize) })
        val menu = generateSequence(item) { it.parent }.first { SemanticsActions.ScrollBy in it.config }
        assertTrue(menu.config[SemanticsActions.ScrollBy].action?.invoke(0f, 400f) == true)
        settleBrushTab()
        click(Res.string.layer_op_rasterize)
        settleDialog()
    }

    @Test fun layerMenuOnlyAsksToRasterizeFiltersAndCancelsIfTheStackChanges() {
        panel().use { ui ->
            ui.rasterizeFromMenu()
            assertNotNull(ui.confirmation())
            assertTrue(edits.isEmpty())
            state.document = state.document.copy(layers = listOf(paint.copy(id = 3), filter))
            ui.settleDialog()
            assertNull(ui.confirmation())
            assertTrue(edits.isEmpty())

            ui.rasterizeFromMenu()
            ui.click(Res.string.layer_rasterize_confirm)
            ui.settleDialog()
            assertEquals(LayerEdit.Node(1, NodeAction.Rasterize), edits.single())
            assertNull(ui.confirmation())

            for (kind in listOf(LayerKind.Fill, LayerKind.Clone)) {
                edits.clear()
                val layer = filter.copy(node = LayerNode(kind))
                state.document = state.document.copy(layers = listOf(paint, layer))
                ui.settleDialog()
                ui.rasterizeFromMenu()
                assertEquals(LayerEdit.Node(1, NodeAction.Rasterize), edits.single())
                assertNull(ui.confirmation())
            }
        }
    }

    @Test fun layerDetailsStayOpenAfterCancelAndReturnToTheListAfterConfirm() {
        panel().use { ui ->
            val point = ui.text("Result").boundsInRoot.center
            ui.click(point.x + 120f, point.y)
            ui.click(Res.string.layer_op_rasterize)
            ui.settleDialog()
            assertNotNull(ui.confirmation())
            ui.click(Res.string.common_cancel)
            ui.settleDialog()
            assertNull(ui.confirmation())
            assertTrue(edits.isEmpty())

            ui.click(Res.string.layer_op_rasterize)
            ui.settleDialog()
            ui.click(Res.string.layer_rasterize_confirm)
            ui.settleDialog()
            assertEquals(LayerEdit.Node(1, NodeAction.Rasterize), edits.single())
            assertNull(ui.confirmation())
            ui.text("Result")
        }
    }
}
