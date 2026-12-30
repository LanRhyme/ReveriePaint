// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopGroupMaskTest {
    private val black = 0xff000000.toInt()
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val base = LayerInfo(0, "Paper", true, 255)
    private val ink = base.copy(name = "Ink", node = LayerNode(depth = 1))
    private val folder = LayerNode(LayerKind.Group, maskEnabled = true, maskSelected = true)
    private val group = base.copy(name = "Folder", node = folder)

    @AfterTest fun close() = Core.closeDocument()

    private fun pixels(n: Int = 2) = IntArray(n).also { assertTrue(Core.render(it)) }
    private fun read(index: Int, mask: Boolean = false, n: Int = 2) =
        IntArray(n).also { assertTrue(Core.readLayer(index, it, mask)) }

    private fun scene(pass: Boolean = false) {
        val top = group.copy(node = folder.copy(passThrough = pass))
        val colour = if (pass) ink.copy(blendMode = "multiply") else ink
        assertTrue(Core.replaceDocument(
            2, 1, listOf(base, colour, top), arrayOf(intArrayOf(blue, blue), intArrayOf(red, red), intArrayOf()),
            2, arrayOf(null, null, intArrayOf(black, -1)),
        ))
        assertContentEquals(intArrayOf(blue, red), pixels())
    }

    @Test fun passThroughIsIsolatedOnlyWhileTheGroupMaskIsEnabled() {
        scene(pass = true)
        assertTrue(Core.editNode(2, NodeAction.EnableMask, 0))
        assertContentEquals(intArrayOf(black, black), pixels())
        assertFalse(Core.fill(0, 0, -1))
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(blue, red), pixels())
        assertTrue(Core.editNode(2, NodeAction.LockMask, 1))
        assertFalse(Core.editNode(2, NodeAction.InvertMask))
        assertFalse(Core.beginStroke(.5f, .5f, 1f, black, 6f, Core.ROUND))
        assertTrue(Core.editNode(2, NodeAction.LockMask, 0))
        assertTrue(Core.editNode(2, NodeAction.InvertMask))
        assertContentEquals(intArrayOf(red, blue), pixels())
        assertTrue(Core.editNode(2, NodeAction.ClearMask))
        assertContentEquals(intArrayOf(red, red), pixels())
        assertTrue(Core.editNode(2, NodeAction.RemoveMask))
        assertContentEquals(intArrayOf(black, black), pixels())
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(red, red), pixels())
        assertContentEquals(intArrayOf(red, red), read(1))
    }

    @Test fun maskCanBeFlippedIndependentlyButDestructiveHostOperationsAreRefused() {
        scene()
        assertTrue(Core.flipLayer(true))
        assertContentEquals(intArrayOf(-1, black), read(2, mask = true))
        assertContentEquals(intArrayOf(red, blue), pixels())
        assertTrue(Core.undo())
        assertTrue(Core.selectLayer(2))
        val before = Core.info()
        assertFalse(Core.fill(0, 0, -1))
        for (action in listOf(NodeAction.Ungroup, NodeAction.ApplyMask, NodeAction.FlattenGroup)) {
            assertFalse(Core.editNode(2, action), action.name)
        }
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
        assertContentEquals(intArrayOf(red, blue), pixels())
        assertTrue(Core.undo())
        assertTrue(Core.editNode(2, NodeAction.RemoveMask))
        assertTrue(Core.editNode(2, NodeAction.Ungroup))
        assertEquals(2, Core.info().layers.size)
    }

    @Test fun nestedMaskIsIndependentOnDuplicateAndBakedWhenTheOuterGroupIsMerged() {
        scene()
        Core.ensureLayerUuids()
        val id = assertNotNull(Core.info().layers[2].node.maskUuid)
        assertTrue(Core.selectLayer(2))
        assertTrue(Core.duplicateLayer(2, "Copy"))
        Core.ensureLayerUuids()
        val copy = Core.info()
        assertEquals(5, copy.layers.size)
        assertNotEquals(id, assertNotNull(copy.layers[4].node.maskUuid))
        assertTrue(Core.editNode(4, NodeAction.InvertMask))
        assertContentEquals(intArrayOf(red, red), pixels())
        assertContentEquals(intArrayOf(black, -1), read(2, mask = true))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertTrue(Core.editNode(2, NodeAction.Group, name = "Outer"))
        assertTrue(Core.editNode(3, NodeAction.FlattenGroup))
        assertContentEquals(intArrayOf(blue, red), pixels())
        assertContentEquals(intArrayOf(0, red), read(1))
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(black, -1), read(2, mask = true))
    }

    @Test fun clipChainUsesTheMaskedGroupAsBaseOrAsAClippedSibling() {
        val planes = arrayOf(intArrayOf(blue, blue), intArrayOf(red, red), intArrayOf(), intArrayOf(-1, -1))
        val clipped = base.copy(node = LayerNode(alpha = LayerAlpha.Clip))
        val mask = intArrayOf(black, -1)
        assertTrue(Core.replaceDocument(2, 1, listOf(base, ink, group, clipped), planes, 2,
            arrayOf(null, null, mask, null)))
        assertContentEquals(intArrayOf(blue, -1), pixels())
        val masked = group.copy(node = folder.copy(alpha = LayerAlpha.Clip))
        assertTrue(Core.replaceDocument(2, 1, listOf(base, ink, masked), planes.copyOfRange(0, 3), 2,
            arrayOf(null, null, mask)))
        assertContentEquals(intArrayOf(blue, red), pixels())
    }

    @Test fun liveMaskStrokesCrossTilesAndMatchTheCommittedPreviewWithAndWithoutSpatialFilters() {
        val w = 195
        val h = 139
        fun frame() = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }
        for (filter in listOf(null, LayerAdjustment.Gaussian)) {
            assertTrue(Core.newDocument(w, h, 0))
            assertTrue(Core.fill(0, 0, red))
            assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
            if (filter != null) assertTrue(Core.editNode(1, NodeAction.AddAdjustmentAbove, filter.encode()))
            assertTrue(Core.editNode(1, NodeAction.AddMask))
            val original = frame()
            fun start() = assertTrue(Core.beginStroke(127.5f, 127.5f, 1f, black, 18f, Core.ROUND))
            start()
            val live = frame()
            assertFalse(live.contentEquals(original))
            Core.cancelStroke()
            assertContentEquals(original, frame())
            start()
            assertTrue(Core.endStroke())
            assertContentEquals(live, frame())
            assertContentEquals(live, Core.renderTransformPreview(w, h, 0f, 0f, 1f, 1f, 0f, true))
            assertContentEquals(IntArray(w * h) { red }, read(0, n = w * h))
            assertTrue(Core.undo())
            assertContentEquals(original, frame())
            assertTrue(Core.redo())
            assertContentEquals(live, frame())
        }
    }
}
