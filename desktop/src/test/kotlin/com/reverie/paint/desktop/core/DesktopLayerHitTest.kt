// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopLayerHitTest {
    private val paint = LayerInfo(0, "Paint", true, 255)

    @AfterTest
    fun close() = Core.closeDocument()

    @Test
    fun squareIncludesCornersAcrossTilesAndClipsBeforeNarrowing() {
        Core.closeDocument()
        assertTrue(Core.findLayersAtPoint(0, 0).isEmpty())
        val pixels = IntArray(65 * 65)
        pixels[0] = -1
        pixels[32] = 0x00ffffff
        pixels[pixels.lastIndex] = 0x01000000
        assertTrue(Core.replaceDocument(65, 65, listOf(paint), arrayOf(pixels), 0))
        val hit = intArrayOf(0)
        assertContentEquals(hit, Core.findLayersAtPoint(60, 60))
        assertTrue(Core.findLayersAtPoint(59, 60).isEmpty())
        assertTrue(Core.findLayersAtPoint(32, 0).isEmpty())
        assertTrue(Core.findLayersAtPoint(63, 63, -1).isEmpty())
        assertContentEquals(hit, Core.findLayersAtPoint(64, 64, Int.MIN_VALUE))
        assertContentEquals(hit, Core.findLayersAtPoint(-4, -4))
        assertTrue(Core.findLayersAtPoint(-5, 0).isEmpty())
        assertTrue(Core.findLayersAtPoint(Int.MIN_VALUE, 0, Int.MAX_VALUE).isEmpty())
        assertTrue(Core.findLayersAtPoint(0, Int.MAX_VALUE).isEmpty())
        assertContentEquals(hit, Core.findLayersAtPoint(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun topDownCandidatesIncludeLockedInkButNotPaperHiddenOrTransparentLayers() {
        assertTrue(Core.newDocument(10, 10))
        assertTrue(Core.findLayersAtPoint(5, 5).isEmpty())
        assertTrue(Core.fill(0, 0, -1))
        assertTrue(Core.importLayer("Top", intArrayOf(-1), 1, 1, 5, 5))
        assertTrue(Core.setLayerLocked(2, true))
        val before = Core.info()
        assertContentEquals(intArrayOf(2, 1), Core.findLayersAtPoint(5, 5))
        assertEquals(before, Core.info())
        assertTrue(Core.setLayerVisible(2, false))
        assertContentEquals(intArrayOf(1), Core.findLayersAtPoint(5, 5))
        assertTrue(Core.setLayerOpacity(1, 0))
        assertTrue(Core.findLayersAtPoint(5, 5).isEmpty())
    }

    @Test
    fun hiddenAncestorsSuppressOnlyTheirOwnBranchAndAdjustmentNodesAreSkipped() {
        val child = paint.copy(node = LayerNode(depth = 2))
        val group = paint.copy(node = LayerNode(LayerKind.Group))
        val invert = paint.copy(node = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode()))
        val layers = listOf(
            paint.copy(node = LayerNode(depth = 1)), group, child, group.copy(node = LayerNode(LayerKind.Group, 1)),
            group.copy(visible = false), invert,
        )
        val pixels = Array(layers.size) { if (it == 0 || it == 2) intArrayOf(-1) else intArrayOf() }
        assertTrue(Core.replaceDocument(1, 1, layers, pixels, 0))
        assertContentEquals(intArrayOf(0), Core.findLayersAtPoint(0, 0))
        assertTrue(Core.setLayerVisible(4, true))
        assertContentEquals(intArrayOf(2, 0), Core.findLayersAtPoint(0, 0))
        assertTrue(Core.setLayerVisible(3, false))
        assertContentEquals(intArrayOf(0), Core.findLayersAtPoint(0, 0))
    }

    @Test
    fun readsPaintInsteadOfSelectedMaskAndResolvesCloneAndFillImages() {
        val layers = listOf(
            paint.copy(node = LayerNode(maskEnabled = true)),
            paint.copy(node = LayerNode(LayerKind.Clone, argument = 0)),
            paint.copy(node = LayerNode(LayerKind.Fill, argument = 0x01ffffff)),
        )
        val pixels = arrayOf(intArrayOf(-1, 0), intArrayOf(), intArrayOf())
        assertTrue(Core.replaceDocument(2, 1, layers, pixels, 0, arrayOf(intArrayOf(0, -1), null, null)))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertContentEquals(intArrayOf(2, 1, 0), Core.findLayersAtPoint(0, 0, 0))
        assertContentEquals(intArrayOf(2), Core.findLayersAtPoint(1, 0, 0))
        assertTrue(Core.info().layers[0].node.maskSelected)
    }

    @Test
    fun temporaryStrokeIsVisibleToTheQueryWithoutACommit() {
        assertTrue(Core.newDocument(32, 32, 0))
        val original = Core.info()
        assertTrue(Core.beginStroke(16f, 16f, 1f, -1, 8f, Core.ROUND))
        assertContentEquals(intArrayOf(0), Core.findLayersAtPoint(16, 16))
        Core.cancelStroke()
        assertTrue(Core.findLayersAtPoint(16, 16).isEmpty())
        assertEquals(original, Core.info())
    }
}
