// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The same bridge tests exercise the standalone compositor and the optional Krita graph. */
class DesktopLayerTreeTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest
    fun close() = Core.closeDocument()

    @Test
    fun `stamp copies the visible filtered projection and leaves its sources editable`() {
        assertTrue(Core.newDocument(129, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
        assertTrue(Core.editNode(1, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode()))
        assertTrue(Core.importLayer("Hidden", IntArray(129) { red }, 129, 1, 0, 0))
        assertTrue(Core.setLayerVisible(2, false))
        assertEquals(0xffffff00.toInt(), Core.pick(64, 0))
        assertTrue(Core.editNode(3, NodeAction.StampVisibleAbove, name = "Stamp"))
        val stamp = Core.info()
        assertEquals(4, stamp.active)
        assertEquals(LayerNode(), stamp.layers.last().node)
        val expected = IntArray(129).also { assertTrue(Core.readLayer(4, it)) }
        assertContentEquals(IntArray(129) { 0xffffff00.toInt() }, expected)
        assertTrue(Core.undo())
        assertEquals(4, Core.info().layers.size)
        assertTrue(Core.redo())
        assertTrue(Core.setLayerVisible(0, false))
        assertContentEquals(expected, IntArray(129).also { assertTrue(Core.readLayer(4, it)) })
        assertTrue(Core.editNode(3, NodeAction.StampVisible))
        assertEquals(5, Core.info().active)
        assertEquals(LayerNode(), Core.info().layers.last().node)
        assertTrue(Core.setLayerLocked(3, true))
        assertTrue(Core.editNode(3, NodeAction.StampVisible))
        assertEquals(6, Core.info().active)
        assertTrue(Core.editNode(3, NodeAction.StampVisibleAbove))
        assertEquals(7, Core.info().active)
        assertFalse(Core.editNode(3, NodeAction.AddFill, blue))
    }

    @Test
    fun `stamp stays above the clipping chain and never takes its alpha mode`() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.importLayer("Shape", intArrayOf(red, 0), 2, 1, 0, 0))
        assertTrue(Core.editNode(1, NodeAction.AddFill, -1))
        assertTrue(Core.editNode(2, NodeAction.SetAlpha, LayerAlpha.Clip.code))
        assertTrue(Core.editNode(1, NodeAction.StampVisible))
        val layers = Core.info().layers
        assertEquals(LayerAlpha.Clip, layers[2].node.alpha)
        assertEquals(LayerNode(), layers[3].node)
        assertEquals(3, Core.info().active)
        assertContentEquals(intArrayOf(-1, blue), IntArray(2).also { assertTrue(Core.readLayer(3, it)) })
        assertEquals(-1, Core.pick(0, 0))
        assertEquals(blue, Core.pick(1, 0))
    }

    @Test
    fun `stamping from a nested locked or hidden branch adds one independent layer above every root`() {
        assertTrue(Core.newDocument(3, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Inner"))
        assertTrue(Core.editNode(1, NodeAction.Group, name = "Outer"))
        assertTrue(Core.editNode(2, NodeAction.AddFillAbove, blue))
        assertTrue(Core.setLayerVisible(2, false))
        assertTrue(Core.setLayerLocked(2, true))
        val before = Core.info()
        val expected = IntArray(3) { blue }
        for (index in 0..2) {
            assertTrue(Core.editNode(index, NodeAction.StampVisible, name = "Composite"))
            val after = Core.info()
            assertEquals(before.layers, after.layers.dropLast(1))
            assertEquals(4, after.active)
            assertEquals("Composite", after.layers.last().name)
            assertEquals(LayerNode(), after.layers.last().node)
            assertContentEquals(expected, IntArray(3).also { assertTrue(Core.readLayer(4, it)) })
            assertTrue(Core.undo())
            assertEquals(before.layers, Core.info().layers)
            assertEquals(before.active, Core.info().active)
            assertTrue(Core.redo())
            assertEquals(after.layers, Core.info().layers)
            assertTrue(Core.undo())
        }
    }

    @Test
    fun `paint and selection layers inserted under shading keep the existing clip base`() {
        assertTrue(Core.newDocument(4, 3))
        val row = Core.info().active
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.addLayer("Shading"))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.editNode(row + 1, NodeAction.SetAlpha, LayerAlpha.Clip.code))
        assertTrue(Core.selectLayer(row))
        assertTrue(Core.addLayer("Empty"))
        assertEquals(LayerAlpha.Clip, Core.info().layers[row + 1].node.alpha)
        assertEquals(blue, Core.pick(3, 1))
        assertTrue(Core.undo())
        assertTrue(Core.setSelection(0, 0, 1, 2))
        assertTrue(Core.copySelectionToNewLayer(false, "Piece"))
        assertEquals(LayerAlpha.Clip, Core.info().layers[row + 1].node.alpha)
        assertEquals(blue, Core.pick(3, 1))
        assertTrue(Core.selectLayer(row + 2))
        assertTrue(Core.addLayer("Above"))
        assertEquals(LayerAlpha.Normal, Core.info().layers[row + 3].node.alpha)
    }

    @Test
    fun `flatten keeps isolated adjustment and clipping effects and applies group opacity once`() {
        assertTrue(Core.newDocument(129, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        val source = IntArray(129) { if (it == 64) 0 else red }
        assertTrue(Core.importLayer("Shape", source, 129, 1, 0, 0))
        assertTrue(Core.editNode(1, NodeAction.Group, name = "Group"))
        assertTrue(Core.editNode(2, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode(), "Invert"))
        assertTrue(Core.editNode(2, NodeAction.SetAlpha, LayerAlpha.Clip.code))
        assertTrue(Core.setLayerOpacity(3, 128))
        val original = Core.info()
        val expected = IntArray(129).also { assertTrue(Core.render(it)) }
        assertTrue(Core.editNode(3, NodeAction.FlattenGroup))
        val flat = Core.info()
        assertEquals(1, flat.active)
        assertEquals(2, flat.layers.size)
        assertEquals(original.layers[3].copy(node = LayerNode()), flat.layers[1])
        assertContentEquals(expected, IntArray(129).also { assertTrue(Core.render(it)) })
        val flattened = IntArray(129).also { assertTrue(Core.readLayer(1, it)) }
        assertEquals(0xff00ffff.toInt(), flattened[0])
        assertEquals(0, flattened[64])
        assertEquals(0xff00ffff.toInt(), flattened[128])
        assertTrue(Core.undo())
        assertEquals(original.layers, Core.info().layers)
        assertTrue(Core.redo())
        assertEquals(flat.layers, Core.info().layers)
    }

    @Test
    fun `flatten protects locked children and external clones but resolves clones of outside sources`() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.Clone, name = "Copy"))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Source"))
        val before = Core.info()
        assertFalse(Core.editNode(1, NodeAction.FlattenGroup))
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(2, NodeAction.Group, name = "Clones"))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.editNode(3, NodeAction.FlattenGroup))
        assertTrue(Core.setLayerLocked(2, false))
        assertTrue(Core.editNode(3, NodeAction.FlattenGroup))
        assertTrue(Core.setLayerVisible(1, false))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.editNode(1, NodeAction.FlattenGroup))
        assertTrue(Core.info().layers.all { it.node.paint })
    }

    @Test
    fun `empty expanded groups accept children while collapsed groups insert siblings`() {
        assertTrue(Core.newDocument(3, 2, 0))
        assertTrue(Core.editBranches(0, intArrayOf(), NodeAction.Group, name = "Empty"))
        assertEquals(listOf(0, 0), Core.info().layers.map { it.node.depth })
        assertTrue(Core.editBranches(1, intArrayOf(), NodeAction.Group, name = "Nested"))
        assertTrue(Core.addLayer("Ink"))
        assertEquals(listOf(0, 2, 1, 0), Core.info().layers.map { it.node.depth })
        assertTrue(Core.editNode(2, NodeAction.AddPaintAbove, name = "Outside"))
        assertTrue(Core.editNode(4, NodeAction.AddFillAbove, red, "Fill"))
        assertEquals(listOf(0, 2, 1, 1, 0, 0), Core.info().layers.map { it.node.depth })
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.editBranches(4, intArrayOf(), NodeAction.Group, aboveGroup = true, name = "Sibling"))
        assertEquals("Sibling", Core.info().layers[5].name)
        assertFalse(Core.editNode(0, NodeAction.AddPaintAbove))
    }

    @Test
    fun `deleting the active row prefers the layer below and restores focus with history`() {
        assertTrue(Core.newDocument(3, 2, 0))
        for (name in listOf("Blue", "Green", "Red")) assertTrue(Core.addLayer(name))
        val layers = Core.info().layers
        fun activeId() = Core.info().let { it.layers[it.active].id }
        assertTrue(Core.selectLayer(2))
        assertTrue(Core.removeLayer(2))
        assertEquals(layers[1].id, activeId())
        assertTrue(Core.undo())
        assertEquals(layers[2].id, activeId())
        assertTrue(Core.redo())
        assertEquals(layers[1].id, activeId())
        assertTrue(Core.removeLayer(0))
        assertEquals(layers[1].id, activeId())
        assertTrue(Core.removeLayer(0))
        assertEquals(layers[3].id, activeId())
    }

    @Test
    fun `deleting a group skips its removed descendants when choosing the next active row`() {
        assertTrue(Core.newDocument(3, 2, 0))
        for (name in listOf("Blue", "Green", "Red")) assertTrue(Core.addLayer(name))
        val layers = Core.info().layers
        assertTrue(Core.editBranches(2, intArrayOf(1, 2), NodeAction.Group, name = "Pair"))
        val group = Core.info()
        assertTrue(group.layers[group.active].node.group)
        assertTrue(Core.removeLayer(group.active))
        val remaining = Core.info()
        assertEquals(listOf(layers.first(), layers.last()), remaining.layers)
        assertEquals(0, remaining.active)
        assertTrue(Core.undo())
        assertEquals(group.layers, Core.info().layers)
        assertEquals(group.active, Core.info().active)
    }

    @Test
    fun `batch grouping movement and deletion preserve tree order and undo as single edits`() {
        assertTrue(Core.newDocument(3, 2, 0))
        for (name in listOf("A", "B", "C")) assertTrue(Core.addLayer(name))
        val initial = Core.info().layers
        assertTrue(Core.editBranches(3, intArrayOf(3, 1), NodeAction.Group, name = "AC"))
        val grouped = Core.info().layers
        assertEquals(listOf("B", "A", "C", "AC"), grouped.drop(1).map { it.name })
        assertEquals(listOf(0, 0, 1, 1, 0), grouped.map { it.node.depth })
        assertTrue(Core.undo())
        assertEquals(initial, Core.info().layers)
        assertTrue(Core.redo())
        assertFalse(Core.editBranches(3, intArrayOf(4, 1), NodeAction.MoveBelow))
        assertFalse(Core.editBranches(4, intArrayOf(-1), NodeAction.DeleteBranches))
        assertFalse(Core.editBranches(4, intArrayOf(4, 1, 0), NodeAction.DeleteBranches))
        assertEquals(grouped, Core.info().layers)
        assertTrue(Core.editBranches(0, intArrayOf(3, 1), NodeAction.MoveBelow))
        assertEquals(listOf("B", "C"), Core.info().layers.take(2).map { it.name })
        assertTrue(Core.undo())
        assertEquals(grouped, Core.info().layers)
        assertTrue(Core.editBranches(4, intArrayOf(2, 4, 1), NodeAction.DeleteBranches))
        assertEquals(initial.take(1), Core.info().layers)
        assertTrue(Core.undo())
        assertEquals(grouped, Core.info().layers)
    }

    @Test
    fun `moving selected layers into and out of a group preserves stacking and undoes in one step`() {
        assertTrue(Core.newDocument(3, 2, 0))
        assertTrue(Core.addLayer("Ink"))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.addLayer("Other"))
        assertTrue(Core.addLayer("Ink"))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.editBranches(0, intArrayOf(), NodeAction.Group, name = "Target"))
        assertTrue(Core.addLayer("Existing"))
        assertTrue(Core.selectLayer(5))
        val before = Core.info()
        val ids = before.layers.map { it.id }
        assertTrue(Core.editBranches(2, intArrayOf(5, 3), NodeAction.MoveInto))
        val inside = Core.info()
        assertEquals(listOf(0, 1, 3, 5, 2, 4).map(ids::get), inside.layers.map { it.id })
        assertEquals(listOf(0, 1, 1, 1, 0, 0), inside.layers.map { it.node.depth })
        assertEquals(3, inside.active)
        assertEquals(blue, Core.pick(0, 0))
        assertEquals(before.undoCount + 1, inside.undoCount)
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
        assertTrue(Core.redo())
        assertEquals(inside.layers, Core.info().layers)

        assertTrue(Core.editBranches(4, intArrayOf(2, 3), NodeAction.MoveAbove))
        val outside = Core.info()
        assertEquals(listOf(0, 1, 2, 3, 5, 4).map(ids::get), outside.layers.map { it.id })
        assertEquals(listOf(0, 1, 0, 0, 0, 0), outside.layers.map { it.node.depth })
        assertEquals(inside.undoCount + 1, outside.undoCount)
        assertTrue(Core.undo())
        assertEquals(inside.layers, Core.info().layers)
        assertTrue(Core.redo())
        assertEquals(outside.layers, Core.info().layers)
        assertTrue(Core.setLayerVisible(outside.active, false))
        assertEquals(red, Core.pick(0, 0))
    }

    @Test
    fun `batch deletion rejects orphan clones and locked descendants without changing any rows`() {
        assertTrue(Core.newDocument(3, 2, 0))
        assertTrue(Core.editNode(0, NodeAction.Clone, name = "Linked"))
        assertTrue(Core.addLayer("Separate"))
        assertTrue(Core.editNode(2, NodeAction.Group, name = "Folder"))
        assertTrue(Core.setLayerLocked(2, true))
        val original = Core.info().layers
        assertFalse(Core.editBranches(0, intArrayOf(0), NodeAction.DeleteBranches))
        assertFalse(Core.editBranches(3, intArrayOf(1, 3), NodeAction.DeleteBranches))
        assertEquals(original, Core.info().layers)
        assertTrue(Core.editBranches(0, intArrayOf(0, 1), NodeAction.DeleteBranches))
        assertEquals(original.drop(2), Core.info().layers)
    }

    @Test
    fun `groups isolate opacity in both live previews and committed layers and protect descendants`() {
        assertTrue(Core.newDocument(137, 73, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "组"))
        assertTrue(Core.addLayer("上层"))
        assertEquals(listOf(1, 1, 0), Core.info().layers.map { it.node.depth })
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.setLayerOpacity(2, 128))
        assertEquals(0x800000ff.toInt(), Core.pick(136, 72))
        val preview = Core.renderTransformPreview(1, 1, 0f, 0f, 1f, 1f, 0f, true)
        assertContentEquals(byteArrayOf(-128, 0, 0, -128), preview)
        assertTrue(Core.beginStroke(64.5f, 64.5f, 1f, red, 8f, Core.ROUND))
        assertEquals(0x80ff0000.toInt(), Core.pick(64, 64))
        assertTrue(Core.endStroke())
        assertEquals(0x80ff0000.toInt(), Core.pick(64, 64))
        assertTrue(Core.setLayerVisible(2, false))
        assertFalse(Core.fill(0, 0, red))
        assertEquals(0, Core.pick(64, 64))
        assertTrue(Core.setLayerVisible(2, true))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.clearLayer())
        assertFalse(Core.removeLayer(0))
        assertFalse(Core.editNode(1, NodeAction.MoveOut))
        assertFalse(Core.renderAnimationFrame(1, -1, IntArray(1), 1, 1))
        assertTrue(Core.undo())
        assertTrue(Core.editNode(1, NodeAction.MoveOut))
        assertFalse(Core.moveLayer(2, 0))
        assertTrue(Core.editNode(2, NodeAction.MoveInto, 1))
        assertTrue(Core.editNode(2, NodeAction.Ungroup))
        assertEquals(listOf(0, 0), Core.info().layers.map { it.node.depth })
    }

    @Test
    fun `duplicating and moving a subtree preserves local clone links until rasterization`() {
        assertTrue(Core.newDocument(3, 2, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "A"))
        assertTrue(Core.editNode(0, NodeAction.Clone, name = "Copy"))
        assertTrue(Core.duplicateLayer(2, "B"))
        val copyId = Core.info().layers[5].id
        assertEquals(LayerNode(LayerKind.Clone, 1, 3), Core.info().layers[4].node)
        assertTrue(Core.moveLayer(5, 2))
        assertEquals(copyId, Core.info().layers[2].id)
        assertEquals(LayerNode(LayerKind.Clone, 1, 0), Core.info().layers[1].node)
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.fill(0, 0, blue))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.removeLayer(5))
        assertEquals(blue, Core.pick(0, 0))
        assertFalse(Core.removeLayer(0))
        assertTrue(Core.editNode(1, NodeAction.MoveOut))
        assertFalse(Core.removeLayer(1))
        assertTrue(Core.editNode(2, NodeAction.Rasterize))
        assertTrue(Core.removeLayer(1))
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(LayerNode(LayerKind.Clone, 0, 0), Core.info().layers[2].node)
        assertTrue(Core.redo())
        assertTrue(Core.info().layers[2].node.paint)
    }

    @Test
    fun `nonpixel layers reject invalid payloads cycles and excessive nesting without altering history`() {
        assertTrue(Core.newDocument(3, 2, 0))
        assertTrue(Core.editNode(0, NodeAction.AddFill, blue, "Fill"))
        assertTrue(Core.resizeCanvas(8, 7, 1, 1))
        assertEquals(0, Core.pick(7, 6))
        assertEquals(blue, Core.pick(1, 1))
        assertTrue(Core.editNode(1, NodeAction.SetFill, red))
        assertEquals(red, Core.pick(7, 6))
        assertTrue(Core.setLayerAlphaLocked(1, true))
        assertTrue(Core.info().layers[1].alphaLocked)
        assertTrue(Core.undo())
        assertFalse(Core.info().layers[1].alphaLocked)
        assertFalse(Core.mergeDown(1))
        repeat(LayerNode.MAX_DEPTH) { assertTrue(Core.editNode(it + 1, NodeAction.Group)) }
        val before = Core.info()
        assertFalse(Core.editNode(before.active, NodeAction.Group))
        assertFalse(Core.editNode(before.active, NodeAction.MoveInto, 2))
        val fill = LayerInfo(0, "Fill", true, 255, node = LayerNode(LayerKind.Fill, argument = blue))
        val clone = fill.copy(node = LayerNode(LayerKind.Clone, argument = 0))
        val empty = IntArray(0)
        assertFalse(Core.replaceDocument(1, 1, listOf(fill), arrayOf(intArrayOf(red)), 0))
        assertFalse(Core.replaceDocument(1, 1, listOf(fill, clone), arrayOf(empty, empty), 1))
        assertFalse(Core.replaceDocument(1, 1, listOf(clone), arrayOf(empty), 0))
        assertEquals(before, Core.info())
        assertEquals(red, Core.pick(7, 6))
    }

    @Test
    fun `relative drops move whole branches across parents in a single undo step`() {
        assertTrue(Core.newDocument(16, 12, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "A"))
        assertTrue(Core.duplicateLayer(1, "B"))
        assertFalse(Core.fill(0, 0, blue)) // group is selected
        assertTrue(Core.selectLayer(2))
        assertTrue(Core.fill(0, 0, blue))
        val start = Core.info()
        val ids = start.layers.map { it.id }
        assertEquals(blue, Core.pick(1, 1))
        assertTrue(Core.editNode(1, NodeAction.MoveAbove, 2))
        val nested = Core.info()
        assertEquals(listOf(ids[2], ids[0], ids[1], ids[3]), nested.layers.map { it.id })
        assertEquals(listOf(1, 2, 1, 0), nested.layers.map { it.node.depth })
        assertEquals(ids[1], nested.layers[nested.active].id)
        assertEquals(red, Core.pick(1, 1))
        assertFalse(Core.editNode(3, NodeAction.MoveBelow, 1))
        assertFalse(Core.editNode(2, NodeAction.MoveAbove, 1))
        assertFalse(Core.editNode(1, NodeAction.MoveAbove, -1))
        assertTrue(Core.editNode(2, NodeAction.MoveAbove, 0))
        assertEquals(nested, Core.info())
        assertTrue(Core.undo())
        assertEquals(start.layers, Core.info().layers)
        assertEquals(blue, Core.pick(1, 1))
        assertTrue(Core.redo())
        assertTrue(Core.editNode(2, NodeAction.MoveBelow, 3))
        assertEquals(start.layers, Core.info().layers)
        assertEquals(blue, Core.pick(1, 1))
        assertTrue(Core.setLayerLocked(1, true))
        val locked = Core.info()
        assertFalse(Core.editNode(0, NodeAction.MoveAbove, 3))
        assertFalse(Core.editNode(2, NodeAction.MoveBelow, 0))
        assertEquals(locked, Core.info())
    }
}
