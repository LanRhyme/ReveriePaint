// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioTextLayerSceneTest {
    private val first = TypographyConfig(text = "Before", fontSize = 19.8f)
    private val second = TypographyConfig(text = "After", isVertical = true, fontSize = 36f)
    private val host = StudioLayer(
        91, "Title", true, false, 255, node = LayerNode(textItems = listOf(first, second)),
    )
    private val edits = mutableListOf<LayerEdit>()
    private val commits = mutableListOf<StudioTextPlan>()
    private val state = StudioState().apply {
        typography.onCommit = { plan, done -> commits.add(plan); done() }
    }

    private fun panel(layer: StudioLayer = host): Panel {
        state.document = StudioDocument(480, 280, listOf(layer), 0, false, false, false)
        return Panel(400, 1400) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioLayers(state, { fail("Unexpected $it") }, edits::add)
            }
        }
    }

    private fun Panel.open() = click(56f, text(host.name).boundsInRoot.center.y)

    private fun Panel.absent(label: StringResource) {
        val name = runBlocking { getString(label) }
        assertNull(findControl {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == name } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true
        }, name)
    }

    @Test fun badgeAndRowsPreserveOrderAndTargetIndividualItems() {
        panel().use { panel ->
            panel.text("T 2")
            panel.click(Res.string.layer_op_alpha_lock)
            assertTrue(edits.isEmpty())
            assertFalse(state.document.swipeClears(0))
            panel.open()
            val horizontal = runBlocking { getString(Res.string.typography_horizontal) }
            val vertical = runBlocking { getString(Res.string.typography_vertical) }
            panel.text("20sp · $horizontal")
            panel.text("36sp · $vertical")
            panel.click(Res.string.common_delete)
            assertFalse(state.typography.active)
            assertEquals(host.id, commits.single().layerId)
            assertEquals(listOf(second), commits.single().items)
            val position = panel.text(second.text).boundsInRoot.center
            panel.click(position.x, position.y)
            assertTrue(state.typography.active)
            assertEquals(second.id, state.typography.config.id)
            panel.text("T 2")
        }
    }

    @Test fun editActionStartsWithFirstItemAndAddUsesDocumentCenter() {
        panel().use { panel ->
            panel.open()
            panel.click(Res.string.typography_edit_text)
            assertEquals(first.id, state.typography.config.id)
            state.typography.finish(false)
            panel.open()
            panel.click(Res.string.typography_add_text)
            val draft = state.typography.config
            assertTrue(state.typography.active && state.typography.focusTrigger > 0)
            assertEquals("", draft.text)
            assertEquals(240f, draft.posX)
            assertEquals(140f, draft.posY)
            state.typography.change(draft.copy(text = "New"))
            state.typography.finish(true)
            assertEquals(host.id, commits.single().layerId)
            assertEquals(listOf("Before", "After", "New"), commits.single().items.map { it.text })
        }
    }

    @Test fun lastItemHidesTrashAndPixelActionsUntilRasterization() {
        panel(host.copy(node = LayerNode(textItems = listOf(first)))).use { panel ->
            panel.text("T")
            panel.open()
            panel.absent(Res.string.common_delete)
            panel.absent(Res.string.layer_clear)
            panel.absent(Res.string.layer_filters_and_color)
            panel.absent(Res.string.layer_op_flip_h)
            panel.absent(Res.string.layer_op_flip_v)
            panel.absent(Res.string.layer_op_alpha_lock)
            panel.absent(Res.string.layer_op_reference)
            panel.click(Res.string.layer_op_rasterize)
            assertEquals(LayerEdit.Node(0, NodeAction.Rasterize), edits.single())
            panel.text(host.name)
        }
    }

    @Test fun lockProtectsBothItemsAndRasterization() {
        panel(host.copy(locked = true)).use { panel ->
            panel.open()
            panel.click(Res.string.common_delete)
            panel.click(Res.string.typography_add_text)
            panel.click(Res.string.typography_edit_text)
            panel.click(Res.string.layer_op_rasterize)
            assertFalse(state.typography.active)
            assertTrue(commits.isEmpty() && edits.isEmpty())
        }
    }

    @Test fun maskCanStillBeInvertedWithoutBakingItIntoEditableText() {
        panel(host.copy(node = host.node.copy(maskEnabled = true, maskSelected = true))).use { panel ->
            panel.click(Res.string.layer_mask_row_label)
            panel.absent(Res.string.typography_add_text)
            panel.click(Res.string.layer_op_apply_mask)
            panel.click(Res.string.layer_op_invert_mask)
            assertEquals(LayerEdit.Node(0, NodeAction.InvertMask), edits.single())
        }
    }
}
