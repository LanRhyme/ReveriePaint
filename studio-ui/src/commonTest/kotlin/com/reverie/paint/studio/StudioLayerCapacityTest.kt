// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import kotlin.test.*

class StudioLayerCapacityTest {
    private val area = 64 * 64
    private val limits = RasterLimits(64, area, 128, area * 5, 255)
    private val paper = StudioLayer(1, "Paper", true, true, 255, isBackground = true)
    private val ink = StudioLayer(2, "Ink", true, false, 255)
    private val mask = ink.copy(node = LayerNode(maskEnabled = false))
    private val group = ink.copy(id = 3, node = LayerNode(kind = LayerKind.Group))
    private val layers = listOf(paper, mask.copy(node = mask.node.copy(depth = 1)), group)
    private val selected = CanvasArea(2, 2, 6, 8)
    private val groupDoc = StudioDocument(64, 64, layers, 2, false, false, false, selected)
    private val state = StudioState(limits)

    @Test fun creatingAndRemovingALayerAccountsForPaperGroupsAndDisabledMasks() {
        state.document = groupDoc
        assertEquals(1, state.remainingPaintLayers)
        assertTrue(state.available(Command.AddLayer))
        assertTrue(state.available(Command.NewGroup))
        assertTrue(state.available(Command.AddMask))
        assertFalse(state.available(Command.Duplicate))
        state.document = groupDoc.copy(layers = layers + ink.copy(id = 4), active = 3)
        assertEquals(0, state.remainingPaintLayers)
        for (command in listOf(
            Command.AddLayer, Command.ImportLayer, Command.NewGroup, Command.AddMask, Command.StampVisible,
            Command.Duplicate, Command.CopySelectionNew, Command.CutSelectionNew,
        )) assertFalse(state.available(command), command.name)
        assertTrue(state.available(Command.Paste))
        assertTrue(state.available(Command.CopySelectionHere))
        assertTrue(state.available(Command.SaveSelection))
        assertTrue(state.available(Command.AddSelectionMask))
        assertTrue(state.available(Command.DeleteLayer))
        state.document = groupDoc
        assertEquals(1, state.remainingPaintLayers)
        assertTrue(state.available(Command.StampVisible))
    }

    @Test fun aFullCanvasCanSelectAnExistingMaskButCannotPasteIntoALockedLayer() {
        val full = groupDoc.copy(layers = layers + ink.copy(id = 4), active = 1)
        state.document = full
        assertEquals(LayerEdit.Node(1, NodeAction.SelectMask), state.layerShortcutEdit(Command.AddMask))
        state.document = full.copy(active = 0)
        assertFalse(state.available(Command.Paste))
        state.document = groupDoc.copy(active = 0)
        assertTrue(state.available(Command.Paste))
    }

    @Test fun extraCelsUseMemoryButDoNotConsumeTheLayerCountLimit() {
        val timeline = RasterTimeline(24, 0, 3, 0, listOf(RasterTrack(1, List(3) { RasterKeyframe(it) })))
        state.document = StudioDocument(64, 64, listOf(paper, ink), 1, true, false, true)
        assertEquals(3, state.remainingPaintLayers)
        state.animation.timeline = timeline
        assertEquals(1, state.remainingPaintLayers)
        assertTrue(state.available(Command.AddLayer))
        assertFalse(state.available(Command.Duplicate))
        assertTrue(state.canDuplicateLayer(0))
        val more = timeline.copy(tracks = listOf(RasterTrack(1, List(4) { RasterKeyframe(it) })))
        state.animation.timeline = more
        assertEquals(0, state.remainingPaintLayers)
        assertFalse(state.available(Command.AddLayer))
        assertEquals(2, limits.copy(maxLayers = 2).planeLimit(64, 64, more))
        state.animation.timeline = timeline.copy(tracks = listOf(RasterTrack(1, listOf(RasterKeyframe(0)))))
        assertTrue(state.available(Command.Duplicate))
        assertEquals(3, state.remainingPaintLayers)
        assertFalse(limits.fitsDocument(64, 64, 2, extraKeys = Long.MAX_VALUE))
    }

    @Test fun duplicatingABranchCopiesOnlyItsLocalSelections() {
        val larger = StudioState(limits.copy(maxTotalPixels = 7 * area))
        larger.document = groupDoc
        assertTrue(larger.available(Command.Duplicate))
        val local = PaintingSavedSelection("local", "Saved", null, hostId = 2)
        val global = List(6) { PaintingSavedSelection("s$it", "Area", null) }
        larger.savedSelections.publish(global + local, reset = false)
        assertFalse(larger.available(Command.Duplicate))
        assertTrue(larger.canDuplicateLayer(0))
        assertFalse(larger.available(Command.SaveSelection))
        assertFalse(larger.available(Command.AddSelectionMask))
        assertTrue(larger.available(Command.AddMask))
        larger.savedSelections.publish(global.drop(1) + local, reset = false)
        assertTrue(larger.available(Command.Duplicate))
        assertTrue(larger.available(Command.SaveSelection))
    }

    @Test fun theTransferBudgetMayLimitLayersBeforeResidentPixelsRunOut() {
        val constrained = StudioState(
            limits.copy(maxTotalPixels = Int.MAX_VALUE, maxTransferBytes = 40L * area),
        )
        constrained.document = groupDoc
        assertEquals(0, constrained.remainingPaintLayers)
        assertFalse(constrained.available(Command.AddLayer))
        constrained.document = groupDoc.copy(width = 32)
        assertEquals(8, constrained.remainingPaintLayers)
        assertTrue(constrained.available(Command.Duplicate))
        assertNull(StudioState().remainingPaintLayers)
    }
}
