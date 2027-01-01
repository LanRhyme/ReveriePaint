// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioLayerCapacitySceneTest {
    @Test fun lockedGroupStillAllowsOneRootStampButNeverBypassesTheRasterBudget() {
        val ink = StudioLayer(1, "Ink", true, false, 255, node = LayerNode(depth = 1))
        val group = StudioLayer(2, "Group", true, true, 255, node = LayerNode(kind = LayerKind.Group))
        val original = StudioDocument(64, 64, listOf(ink, group), 0, false, false, false)
        val state = StudioState(RasterLimits(64, 4096, 3, 12_288, 255)).apply { document = original }
        val edits = mutableListOf<LayerEdit>()
        Panel(420, 780) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioLayers(state, {}, edits::add)
            }
        }.use { panel ->
            panel.click(Res.string.layer_more_types)
            panel.click(Res.string.layer_stamp_visible)
            val stamp = edits.single() as LayerEdit.Node
            assertEquals(NodeAction.StampVisible, stamp.action)
            assertEquals(0, stamp.index)
            state.document = original.copy(layers = original.layers + ink.copy(id = 3, node = LayerNode()))
            panel.hover(Offset(5f, 5f))
            panel.click(Res.string.layer_more_types)
            panel.click(Res.string.layer_stamp_visible)
            assertEquals(1, edits.size)
        }
    }

    @Test fun toolbarExplainsTheLastSlotAndRestoresBothButtonsAfterUndo() {
        val ink = StudioLayer(1, "Ink", true, false, 255)
        val original = StudioDocument(64, 64, listOf(ink), 0, false, false, false)
        val state = StudioState(RasterLimits(64, 4096, 2, 8192, 255)).apply { document = original }
        val commands = mutableListOf<Command>()
        val edits = mutableListOf<LayerEdit>()
        val remaining = runBlocking { getString(Res.string.layer_capacity_remaining, 1) }
        val full = runBlocking { getString(Res.string.layer_capacity_full) }
        Panel(340, 480) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioLayers(state, commands::add, edits::add)
            }
        }.use { panel ->
            panel.text(remaining)
            panel.click(Res.string.add_layer)
            assertEquals(listOf(Command.AddLayer), commands)
            state.document = original.copy(layers = listOf(ink, ink.copy(id = 2)), active = 1, canUndo = true)
            panel.hover(Offset(5f, 5f))
            panel.text(full)
            panel.click(Res.string.add_layer)
            panel.click(Res.string.layer_add_group)
            assertEquals(1, commands.size)
            assertTrue(edits.isEmpty())
            state.document = original.copy(canRedo = true)
            panel.hover(Offset(5f, 5f))
            panel.text(remaining)
            panel.click(Res.string.add_layer)
            panel.click(Res.string.layer_add_group)
            assertEquals(2, commands.size)
            assertIs<LayerEdit.Branches>(edits.single())
        }
    }
}
