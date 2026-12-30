// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import kotlin.test.*

class StudioLayerSoloTest {
    private val paper = StudioLayer(1, "Paper", true, true, 255, isBackground = true)
    private val ink = StudioLayer(2, "Ink", false, false, 100, node = LayerNode(depth = 2, maskEnabled = false))
    private val clone = StudioLayer(3, "Ink", true, false, 200, node = LayerNode(LayerKind.Clone, 2, 1))
    private val inner = StudioLayer(4, "Group", false, false, 255, node = LayerNode(LayerKind.Group, 1))
    private val outer = StudioLayer(5, "Group", true, false, 255, node = LayerNode(LayerKind.Group))
    private val other = StudioLayer(6, "Ink", true, false, 255)
    private val tree = StudioDocument(8, 8, listOf(paper, ink, clone, inner, outer, other), 5, false, false, false)

    @Test fun nestedSoloKeepsOnlyItsBranchAncestorsAndVisiblePaper() {
        val display = FrameDisplay().toggleSolo(tree, 3)
        assertEquals(FrameProjection(3, -2, 0, emptyList()), display.projection(tree))
        assertEquals(setOf(0, 1, 2, 3, 4), tree.soloRows(assertNotNull(display.solo)))
        assertEquals(setOf(0, 2, 3, 4), tree.soloRows(LayerSolo(clone.id)))
        assertEquals(setOf(1), tree.soloRows(LayerSolo(ink.id, mask = true)))
        val hiddenPaper = tree.copy(layers = listOf(paper.copy(visible = false)) + tree.layers.drop(1))
        assertEquals(setOf(1, 3, 4), hiddenPaper.soloRows(LayerSolo(ink.id)))
        assertEquals(FrameDisplay(), display.toggleSolo(tree, 3))
        assertTrue(tree.canSolo(0, display))
        val filter = other.copy(node = LayerNode(LayerKind.Adjustment))
        assertFalse(tree.copy(layers = listOf(filter)).canSolo(0, display))
    }

    @Test fun rawSoloFollowsStableIdentityAndNeverFallsBackToTheActiveRow() {
        val display = FrameDisplay(FrameMode.CURRENT, solo = LayerSolo(clone.id, raw = true))
        val moved = tree.copy(layers = listOf(other) + tree.layers.dropLast(1), active = 0)
        assertEquals(FrameProjection(3, -3, 0, emptyList()), display.projection(moved))
        assertEquals(display, display.normalized(moved))
        assertEquals(FrameDisplay(), display.toggleSolo(moved, 3))
        val removed = moved.copy(layers = moved.layers - clone)
        assertNull(display.projection(removed))
        assertEquals(FrameDisplay(), display.normalized(removed))
        val state = StudioState().apply {
            document = moved
            flipbook.display = display
        }
        assertFalse(state.canUseLayerComps())
        state.flipbook.display = display.toggleSolo(moved, 2)
        assertEquals(LayerSolo(ink.id), state.flipbook.display.solo)
        state.flipbook.display = FrameDisplay()
        assertTrue(state.canUseLayerComps())
    }

    @Test fun selectedMaskTakesPriorityAndRemainsSoloAfterSwitchingBackToTheHost() {
        val selected = ink.copy(node = ink.node.copy(maskSelected = true, maskLocked = true))
        val doc = tree.copy(layers = tree.layers.map { if (it == ink) selected else it }, active = 1)
        val host = FrameDisplay().toggleSolo(tree, 1)
        val mask = host.toggleSolo(doc, 1)
        assertEquals(FrameProjection(1, -4, 0, emptyList()), mask.projection(tree))
        assertEquals(mask, mask.normalized(tree))
        assertEquals(host, mask.toggleSolo(tree, 1))
        assertEquals(FrameDisplay(), mask.toggleSolo(doc, 1))
        val removed = tree.copy(layers = listOf(ink.copy(node = LayerNode())), active = 0)
        assertEquals(FrameDisplay(), mask.normalized(removed))
        assertNull(mask.projection(removed))
    }

    @Test fun timelineModesClearSoloAndRestoreNavigationWithoutChangingOnionSettings() {
        val doc = tree.copy(layers = listOf(paper, other), active = 1)
        val original = FrameDisplay(onion = OnionSettings(previous = 3, tint = 45))
        val display = original.toggleSolo(doc, 0)
        assertNull(display.destination(doc, Command.PreviousFrame))
        val pinned = original.copy(mode = FrameMode.CURRENT, pin = true)
        for (next in listOf(original, original.copy(mode = FrameMode.ONION), pinned)) {
            val switched = next.copy(solo = display.solo).normalized(doc)
            assertEquals(next, switched)
            assertEquals(next.projection(doc), switched.projection(doc))
        }
        val current = original.copy(mode = FrameMode.CURRENT)
        assertEquals(FrameProjection(1, -1, 45, emptyList()), current.projection(doc))
        assertEquals(0, current.destination(doc, Command.PreviousFrame))
        assertEquals(0, display.toggleSolo(doc, 0).destination(doc, Command.PreviousFrame))
    }
}
