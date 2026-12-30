// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.NodeAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPatternLayerTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val tile = intArrayOf(red, 0, 0x8000ff00.toInt(), blue, -1, 0)

    @AfterTest fun close() = Core.closeDocument()

    private fun createFill() {
        assertTrue(Core.newDocument(67, 5, 0))
        assertTrue(Core.editNode(0, NodeAction.AddFill, blue, "Fill"))
        assertNull(Core.fillLayerPattern(1))
    }

    private fun checkPattern(width: Int, height: Int) {
        val doc = Core.info()
        assertEquals(width, doc.width)
        assertEquals(height, doc.height)
        val node = doc.layers[1].node
        assertEquals(LayerKind.Pattern, node.kind)
        assertTrue(node.fill)
        assertEquals(3, node.patternWidth)
        assertEquals(2, node.patternHeight)
        assertContentEquals(tile, Core.fillLayerPattern(1))
        checkRepeat(width, height, tile)
    }

    private fun checkRepeat(width: Int, height: Int, source: IntArray) {
        val rendered = IntArray(width * height)
        assertTrue(Core.render(rendered))
        // The repeat period crosses the native 64-pixel tile boundary.
        val expected = IntArray(rendered.size) { source[(it / width % 2) * 3 + it % width % 3] }
        assertContentEquals(expected, rendered)
        assertTrue(Core.readLayer(1, rendered))
        assertContentEquals(expected, rendered)
    }

    @Test fun tilingReplacesTheEntireFillAndKeepsThePixelsEditableAcrossHistory() {
        createFill()
        assertTrue(Core.setLayerColorLabel(1, 3))
        assertTrue(Core.setSelection(61, 0, 5, 5))
        val solid = Core.info()
        val source = tile.copyOf()
        assertTrue(Core.setFillLayerPattern(1, 3, 2, source))
        source.fill(0)
        val tiled = Core.info()
        val layer = solid.layers[1]
        val paintedLayer = layer.copy(node = layer.node.copy(kind = LayerKind.PaintedFill), paintedFillColor = red)
        assertEquals(paintedLayer, tiled.layers[1])
        assertEquals(solid.selection, tiled.selection)
        assertEquals(solid.undoCount + 1, tiled.undoCount)
        assertNull(Core.fillLayerPattern(1))
        checkRepeat(67, 5, tile)

        assertTrue(Core.beginStroke(64.5f, 2.5f, 1f, blue, 3f, Core.ROUND))
        assertTrue(Core.endStroke())
        val painted = Core.info()
        assertEquals(tiled.layers, painted.layers)
        assertEquals(blue, Core.pick(64, 2))
        assertEquals(0, Core.pick(1, 2))
        val replacement = tile.reversedArray()
        assertTrue(Core.setFillLayerPattern(1, 3, 2, replacement))
        val replaced = Core.info()
        assertEquals(paintedLayer.copy(paintedFillColor = 0), replaced.layers[1])
        assertEquals(tiled.undoCount + 2, replaced.undoCount)
        assertNull(Core.fillLayerPattern(1))
        checkRepeat(67, 5, replacement)

        assertTrue(Core.undo())
        assertEquals(painted.copy(redoCount = 1), Core.info())
        assertEquals(blue, Core.pick(64, 2))
        assertTrue(Core.undo())
        assertEquals(tiled.copy(redoCount = 2), Core.info())
        checkRepeat(67, 5, tile)
        assertTrue(Core.undo())
        assertEquals(solid.copy(redoCount = 3), Core.info())
        assertEquals(blue, Core.pick(0, 0))
        repeat(3) { assertTrue(Core.redo()) }
        assertEquals(replaced, Core.info())
        checkRepeat(67, 5, replacement)
    }

    @Test fun replacingAndRemovingThePatternPreservesLayerIdentityAndUndoData() {
        importPatternGenerator(67, 5)
        val original = Core.info()
        val input = tile.copyOf()
        assertTrue(Core.setFillLayerPattern(1, 3, 2, input))
        input.fill(0)
        assertNotNull(Core.fillLayerPattern(1)).fill(0)
        checkPattern(67, 5)
        val first = Core.info()
        assertEquals(original.undoCount + 1, first.undoCount)
        val replacement = tile.reversedArray()
        assertTrue(Core.setFillLayerPattern(1, 3, 2, replacement))
        assertContentEquals(replacement, Core.fillLayerPattern(1))
        assertEquals(0, Core.pick(0, 0))
        val second = Core.info()
        assertEquals(first.undoCount + 1, second.undoCount)
        assertTrue(Core.editNode(1, NodeAction.SetFill, blue))
        val solid = Core.info()
        val layer = original.layers[1]
        assertEquals(layer.copy(node = layer.node.copy(kind = LayerKind.Fill, argument = blue, generatorColor = null)), solid.layers[1])
        assertNull(Core.fillLayerPattern(1))
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertContentEquals(replacement, Core.fillLayerPattern(1))
        assertTrue(Core.undo())
        checkPattern(67, 5)
        assertTrue(Core.undo())
        assertEquals(original.copy(redoCount = 3), Core.info())
        assertContentEquals(intArrayOf(blue), Core.fillLayerPattern(1))
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertEquals(solid, Core.info())
    }

    @Test fun canvasTransformsKeepTheVisiblePhaseEvenAcrossPartialRepeats() {
        importPatternGenerator(67, 5)
        assertTrue(Core.setFillLayerPattern(1, 3, 2, tile))
        fun verify(w: Int, h: Int, at: (Int, Int) -> Int) {
            val pixels = IntArray(w * h)
            assertTrue(Core.readLayer(1, pixels))
            assertContentEquals(IntArray(w * h) { at(it % w, it / w) }, pixels)
        }
        fun source(x: Int, y: Int) = tile[y.mod(2) * 3 + x.mod(3)]
        assertTrue(Core.flipCanvas(true))
        verify(67, 5) { x, y -> source(66 - x, y) }
        assertTrue(Core.flipCanvas(false))
        verify(67, 5) { x, y -> source(66 - x, 4 - y) }
        assertTrue(Core.rotateCanvas(true))
        verify(5, 67) { x, y -> source(66 - y, x) }
        assertTrue(Core.rotateCanvas(false))
        verify(67, 5) { x, y -> source(66 - x, 4 - y) }
        assertTrue(Core.cropCanvas(1, 1, 64, 3))
        verify(64, 3) { x, y -> source(65 - x, 3 - y) }
        assertTrue(Core.resizeCanvas(70, 4, 2, 1))
        verify(70, 4) { x, y -> source(67 - x, 4 - y) }
        assertTrue(Core.undo())
        verify(64, 3) { x, y -> source(65 - x, 3 - y) }
    }

    @Test fun resizeRetilesFromTheCanvasOriginUntilRasterized() {
        importPatternGenerator(67, 5)
        assertTrue(Core.setFillLayerPattern(1, 3, 2, tile))
        assertTrue(Core.resizeCanvas(71, 7, 0, 0))
        checkPattern(71, 7)
        assertTrue(Core.resizeImage(13, 8, nearest = false))
        checkPattern(13, 8)
        val before = Core.info()
        val projection = IntArray(13 * 8)
        assertTrue(Core.render(projection))
        assertTrue(Core.editNode(1, NodeAction.Rasterize))
        val paint = Core.info().layers[1]
        assertEquals(before.layers[1].id, paint.id)
        assertTrue(paint.node.paint)
        assertNull(Core.fillLayerPattern(1))
        val pixels = IntArray(projection.size)
        assertTrue(Core.readLayer(1, pixels))
        assertContentEquals(projection, pixels)
        assertTrue(Core.resizeCanvas(15, 10, 1, 1))
        assertEquals(0, Core.pick(0, 0))
        assertEquals(red, Core.pick(1, 1))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        checkPattern(13, 8)
    }

    @Test fun invalidTilesAndProtectedTargetsLeaveThePatternAndHistoryUntouched() {
        importPatternGenerator(67, 5)
        checkRejectedChanges(tile)
    }

    @Test fun invalidTilesAndProtectedTargetsLeaveThePaintedFillAndHistoryUntouched() {
        createFill()
        checkRejectedChanges(null)
    }

    private fun checkRejectedChanges(storedTile: IntArray?) {
        assertTrue(Core.setFillLayerPattern(1, 3, 2, tile))
        val before = Core.info()
        for (index in listOf(-1, 0, 2)) {
            assertNull(Core.fillLayerPattern(index))
            assertFalse(Core.setFillLayerPattern(index, 3, 2, tile))
        }
        for ((w, h) in listOf(0 to 2, 3 to -1, 2 to 2, 3 to 3, Int.MAX_VALUE to 2)) {
            assertFalse(Core.setFillLayerPattern(1, w, h, tile))
        }
        assertEquals(before, Core.info())
        fun checkRejected() {
            val protected = Core.info()
            assertFalse(Core.setFillLayerPattern(1, 1, 1, intArrayOf(red)))
            assertEquals(protected, Core.info())
            assertContentEquals(storedTile, Core.fillLayerPattern(1))
            val pixels = IntArray(67 * 5)
            assertTrue(Core.readLayer(1, pixels))
            assertContentEquals(IntArray(pixels.size) { tile[it / 67 % 2 * 3 + it % 67 % 3] }, pixels)
        }
        assertTrue(Core.setLayerVisible(1, false))
        checkRejected()
        assertTrue(Core.setLayerVisible(1, true))
        assertTrue(Core.setLayerLocked(1, true))
        checkRejected()
        assertTrue(Core.setLayerLocked(1, false))
        assertTrue(Core.editNode(1, NodeAction.Group, name = "Group"))
        assertTrue(Core.setLayerLocked(2, true))
        checkRejected()
    }
}
