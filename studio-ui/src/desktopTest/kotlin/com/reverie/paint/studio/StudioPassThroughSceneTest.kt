// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

class StudioPassThroughSceneTest {
    private val paint = StudioLayer(1, "Ink", true, false, 255, node = LayerNode(depth = 2))
    private val group = StudioLayer(
        2, "Inner", true, false, 128, LayerMode.Multiply, node = LayerNode(LayerKind.Group, 1),
    )
    private val parent = StudioLayer(3, "Outer", true, false, 255, node = LayerNode(LayerKind.Group))
    private val state = StudioState().apply {
        document = StudioDocument(64, 64, listOf(paint, group, parent), 1, false, false, false)
    }
    private val edits = mutableListOf<LayerEdit>()

    private fun panel() = Panel(420, 1040) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
        }
    }

    @Test fun switchingGroupModeKeepsStoredBlendAndOpacityAndDisablesOnlyDirectMerge() {
        panel().use { panel ->
            panel.click(Res.string.layer_op_pass_through)
            assertEquals(LayerEdit.Node(1, NodeAction.SetPassThrough, 1), edits.single())
            edits.clear()
            val pass = group.copy(node = group.node.copy(passThrough = true))
            state.document = state.document.copy(layers = listOf(paint, pass, parent))
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.layer_pass_through_hint) })
            panel.text(runBlocking { getString(Res.string.blend_multiply) })
            panel.text("50%")
            panel.click(Res.string.layer_op_merge_group)
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_op_pass_through)
            assertEquals(LayerEdit.Node(1, NodeAction.SetPassThrough, 0), edits.single())
        }
    }

    @Test fun paintDoesNotOfferPassThroughAndGroupLocksAndBusyStateBlockTheToggle() {
        state.document = state.document.copy(active = 0)
        panel().use { panel ->
            val title = runBlocking { getString(Res.string.layer_op_pass_through) }
            assertNull(panel.findControl { config ->
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true
            })
            for (layer in listOf(group, parent)) {
                val layers = state.document.layers.map { it.copy(locked = it.id == layer.id) }
                state.document = state.document.copy(active = 1, layers = layers)
                panel.settleDialog()
                panel.click(Res.string.layer_op_pass_through)
            }
            state.document = state.document.copy(layers = listOf(paint, group, parent))
            state.busy = true
            panel.settleDialog()
            panel.click(Res.string.layer_op_pass_through)
            assertTrue(edits.isEmpty())
        }
    }
}
