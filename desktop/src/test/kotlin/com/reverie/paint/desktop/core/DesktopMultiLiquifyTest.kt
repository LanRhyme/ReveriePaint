// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.*

class DesktopMultiLiquifyTest {
    private val width = 131
    private val height = 80
    private val size = width * height
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val paper = IntArray(size) { i ->
        0xff000000.toInt() or ((i % width) shl 16) or ((i / width) shl 8)
    }
    private val wash = IntArray(size) { i ->
        val x = i % width
        (if (x == 64) 0 else 72 + x) shl 24 or ((i / width) shl 8) or x
    }
    private val targets = intArrayOf(2, 1, 2, 0)

    @AfterTest fun close() = Core.closeDocument()

    private fun open(active: Int = 3) {
        val layers = listOf(
            ink.copy(node = LayerNode(LayerKind.Fill, argument = -1)),
            ink.copy(node = LayerNode(depth = 1)),
            ink.copy(node = LayerNode(LayerKind.PaintedFill, depth = 1, argument = -1), alphaLocked = true),
            ink.copy(node = LayerNode(LayerKind.Group)),
            ink.copy(locked = true),
        )
        assertTrue(Core.replaceDocument(
            width, height, layers, arrayOf(intArrayOf(), paper, wash, intArrayOf(), IntArray(size)), active,
        ))
        assertTrue(Core.setSelection(34, 12, 64, 54))
    }

    private fun layer(index: Int, mask: Boolean = false) =
        IntArray(size).also { assertTrue(Core.readLayer(index, it, mask)) }

    private fun render() = IntArray(size).also { assertTrue(Core.render(it)) }

    private fun solo(index: Int, mode: Int): IntArray {
        assertTrue(Core.beginFrameTiles(IntArray(32), true, index, mode, 0, intArrayOf()) > 0)
        val bytes = ByteArray(size * 4)
        assertTrue(Core.renderTile(bytes, 0, 0, width, height))
        return IntArray(size).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
    }

    private fun begin(indices: IntArray?) = Core.beginLiquify(47f, 31f, 1f, 54f, indices = indices)

    private fun warp(indices: IntArray?) {
        assertTrue(begin(indices))
        assertTrue(Core.moveStroke(floatArrayOf(65f, 40f, .8f, 87f, 48f, 1f), 2))
    }

    @Test fun groupFocusAndRepeatedTargetsMatchIndependentWarpsInOneHistoryStep() {
        fun single(index: Int): IntArray {
            open(index)
            warp(null)
            assertTrue(Core.endStroke())
            return layer(index)
        }
        val lower = single(1)
        val upper = single(2)
        assertFalse(paper.contentEquals(lower))
        assertFalse(wash.contentEquals(upper))
        assertTrue(wash.indices.all { (wash[it] ushr 24) == (upper[it] ushr 24) })

        open()
        val before = Core.info()
        warp(targets)
        val preview = render()
        assertContentEquals(lower, solo(1, -3))
        assertContentEquals(preview, solo(3, -2))
        assertTrue(Core.endStroke())
        val committed = Core.info()
        assertEquals(before.undoCount + 1, committed.undoCount)
        assertEquals(3, committed.active)
        assertEquals(LayerKind.Fill, committed.layers[0].node.kind)
        assertEquals(LayerKind.PaintedFill, committed.layers[2].node.kind)
        assertContentEquals(lower, layer(1))
        assertContentEquals(upper, layer(2))
        assertContentEquals(preview, render())
        assertTrue(Core.undo())
        assertEquals(before.revision, Core.info().revision)
        assertContentEquals(paper, layer(1))
        assertContentEquals(wash, layer(2))
        assertTrue(Core.redo())
        assertContentEquals(lower, layer(1))
        assertContentEquals(upper, layer(2))
    }

    @Test fun invalidTargetOrCancelledGestureNeverCommitsAPartialWarp() {
        open()
        val before = Core.info()
        val original = render()
        for (indices in listOf(intArrayOf(), intArrayOf(1, -1), intArrayOf(1, 5), intArrayOf(1, 3), intArrayOf(1, 4))) {
            assertFalse(begin(indices))
        }
        warp(targets)
        val preview = render()
        assertFalse(original.contentEquals(preview))
        assertFalse(Core.moveStroke(floatArrayOf(77f, 36f, 1f, Float.NaN, 43f, 1f), 2))
        assertContentEquals(preview, render())
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertContentEquals(original, render())
        assertContentEquals(paper, layer(1))
        assertContentEquals(wash, layer(2))
    }

    @Test fun cloneFollowsOnlyItsSourceAndCannotBeWarpedAsAnIndependentPlane() {
        val clone = ink.copy(node = LayerNode(LayerKind.Clone, argument = 0))
        assertTrue(Core.replaceDocument(
            width, height, listOf(ink, ink, clone), arrayOf(paper, wash, intArrayOf()), 1,
        ))
        assertFalse(begin(intArrayOf(0, 2)))
        warp(intArrayOf(0, 1))
        val preview = solo(2, -3)
        assertFalse(paper.contentEquals(preview))
        assertContentEquals(solo(0, -3), preview)
        assertTrue(Core.endStroke())
        assertContentEquals(layer(0), preview)
        assertContentEquals(preview, solo(2, -3))
        assertTrue(Core.undo())
        assertContentEquals(paper, solo(2, -3))
    }

    @Test fun selectedMaskSharesTheFieldWithoutWarpingItsHost() {
        val host = ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true))
        val mask = IntArray(size) { 0xff000000.toInt() or ((it % width) * 0x010101) }
        assertTrue(Core.replaceDocument(
            width, height, listOf(ink, host), arrayOf(paper, wash), 1, arrayOf(null, mask),
        ))
        warp(intArrayOf(0, 1))
        val coverage = solo(1, -4)
        assertFalse(mask.contentEquals(coverage))
        assertTrue(Core.endStroke())
        assertContentEquals(coverage, layer(1, mask = true))
        assertContentEquals(wash, layer(1))
        assertFalse(paper.contentEquals(layer(0)))
        assertTrue(Core.undo())
        assertContentEquals(mask, layer(1, mask = true))
        assertContentEquals(paper, layer(0))
    }
}
