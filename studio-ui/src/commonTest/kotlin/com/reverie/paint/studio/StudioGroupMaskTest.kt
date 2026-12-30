// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioGroupMaskTest {
    private val paper = StudioLayer(1, "Base", true, false, 255)
    private val ink = StudioLayer(2, "Ink", true, false, 255, node = LayerNode(depth = 1))
    private val folder = StudioLayer(3, "Folder", true, false, 255, node = LayerNode(LayerKind.Group))
    private val mask = folder.node.copy(maskEnabled = true, maskSelected = true)
    private val state = StudioState()

    private fun select(node: LayerNode, locked: Boolean = false) {
        val stack = listOf(paper, ink, folder.copy(locked = locked, node = node))
        state.document = StudioDocument(24, 16, stack, 2, false, false, false)
    }

    @Test fun maskIsAnIndependentTargetAndNeverRedirectsToolsToGroupChildren() {
        select(folder.node)
        assertEquals(LayerEdit.Node(2, NodeAction.AddMask), state.layerShortcutEdit(Command.AddMask))
        assertTrue(state.document.canUngroup(2))
        assertTrue(state.document.canFlatten(2))
        select(mask.copy(maskSelected = false))
        assertEquals(LayerEdit.Node(2, NodeAction.SelectMask), state.layerShortcutEdit(Command.AddMask))
        assertFalse(state.canDraw())
        assertEquals(Res.string.canvas_toast_group_not_drawable, state.actions.message)
        assertFalse(state.available(Command.Copy))
        assertFalse(state.available(Command.Cut))
        assertEquals(listOf(1), state.transformTargets())
        assertEquals(listOf(1), state.filterTargets())

        select(mask)
        assertTrue(state.canDraw())
        assertTrue(state.canDraw(erase = true))
        assertEquals(listOf(2), state.transformTargets())
        assertTrue(state.filterTargets().isEmpty())
        for (command in listOf(Command.Copy, Command.Cut, Command.Clear, Command.FillLayerForeground,
            Command.LayerToSelection, Command.ToggleLayerLock, Command.InvertMask, Command.RemoveMask)) {
            assertTrue(state.available(command), command.name)
        }
        assertEquals(LayerEdit.Node(2, NodeAction.LockMask, 1), state.layerShortcutEdit(Command.ToggleLayerLock))
        assertFalse(state.available(Command.AddMask))
        state.markedLayerIds = setOf(paper.id)
        assertEquals(listOf(0), state.filterTargets())
        assertEquals(listOf(0), state.transformTargets())
    }

    @Test fun evenDisabledGroupMasksPreventLossyOperationsUntilRemoved() {
        for (selected in listOf(true, false)) for (enabled in listOf(true, false)) {
            select(mask.copy(maskEnabled = enabled, maskSelected = selected))
            assertFalse(state.document.canApplyMask(2))
            assertFalse(state.document.canUngroup(2))
            assertFalse(state.document.canFlatten(2))
            for (command in listOf(Command.ApplyMask, Command.FlattenGroup, Command.MergeDown, Command.Rasterize)) {
                assertFalse(state.available(command), command.name)
            }
        }
    }

    @Test fun disabledAndLockedMasksReportTheRightTargetAndRespectGroupLocks() {
        select(mask.copy(maskEnabled = false))
        assertFalse(state.canDraw())
        assertEquals(Res.string.canvas_toast_layer_hidden, state.actions.message)
        assertTrue(state.transformTargets().isEmpty())
        val toggle = state.layerShortcutEdit(Command.ToggleLayerVisibility)
        assertEquals(LayerEdit.Node(2, NodeAction.EnableMask, 1), toggle)
        select(mask.copy(maskLocked = true))
        assertFalse(state.canDraw())
        assertEquals(Res.string.canvas_toast_layer_locked, state.actions.message)
        assertFalse(state.available(Command.InvertMask))
        assertFalse(state.available(Command.RemoveMask))
        assertFalse(state.available(Command.DeleteLayer))
        assertTrue(state.available(Command.ToggleLayerVisibility))
        select(mask, locked = true)
        assertFalse(state.available(Command.ToggleLayerVisibility))
        assertFalse(state.available(Command.Clear))
        assertFalse(state.available(Command.RemoveMask))
    }
}
