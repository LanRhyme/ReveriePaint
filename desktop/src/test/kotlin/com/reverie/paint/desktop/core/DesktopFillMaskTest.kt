// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction.*
import kotlin.test.*

class DesktopFillMaskTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()
    private val gray = 0xff808080.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun create(painted: Boolean = false, color: Int = red) {
        assertTrue(Core.newDocument(3, 1, 0))
        assertTrue(Core.editNode(0, AddFill, color, "Solid"))
        if (painted) assertTrue(Core.setFillLayerPattern(1, 3, 1, intArrayOf(blue, red, 0)))
    }

    private fun pixels(mask: Boolean = false): IntArray {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(1, it, mask)) }
    }

    @Test fun foregroundFillRespectsHiddenTargetsAlphaLocksAndIndependentMaskLocks() {
        create(painted = true)
        assertTrue(Core.setLayerAlphaLocked(1, true))
        assertTrue(Core.setLayerVisible(1, false))
        assertFalse(Core.fillLayerForeground(0, black, 1f))
        assertTrue(Core.fillLayerForeground(1, black, 1f))
        assertContentEquals(intArrayOf(black, black, 0), pixels())
        val hidden = Core.info()
        assertTrue(Core.fillLayerForeground(1, black, 1f))
        assertEquals(hidden, Core.info())
        assertTrue(Core.setLayerVisible(1, true))
        assertTrue(Core.editNode(1, AddMask))
        assertTrue(Core.editNode(1, EnableMask, 0))
        assertTrue(Core.setSelection(1, 0, 2, 1))
        assertTrue(Core.fillLayerForeground(1, gray, 1f))
        assertContentEquals(intArrayOf(-1, gray, gray), pixels(mask = true))
        assertContentEquals(intArrayOf(black, black, 0), pixels())
        assertTrue(Core.editNode(1, LockMask, 1))
        val locked = Core.info()
        assertFalse(Core.fillLayerForeground(1, black, 1f))
        assertEquals(locked, Core.info())
        assertContentEquals(intArrayOf(-1, gray, gray), pixels(mask = true))
    }

    @Test fun selectedMaskEditsAndTransformsLeaveTheAlphaLockedFillAlone() {
        for (painted in listOf(false, true)) {
            create(painted)
            assertTrue(Core.setLayerAlphaLocked(1, true))
            val source = pixels()
            val host = Core.info().layers[1]
            assertTrue(Core.editNode(1, AddMask))
            assertTrue(Core.editNode(1, SetMaskOpacity, 37))
            val expected = host.copy(node = host.node.copy(maskEnabled = true, maskSelected = true, maskOpacity = 37))
            val before = Core.info()
            assertEquals(expected, before.layers[1])
            assertFalse(Core.editNode(1, SetFill, blue))
            assertFalse(Core.setFillLayerPattern(1, 1, 1, intArrayOf(black)))
            assertFalse(Core.editNode(1, ApplyMask))
            assertEquals(before, Core.info())
            assertTrue(Core.setSelection(0, 0, 1, 1))
            assertTrue(Core.fill(0, 0, gray))
            assertTrue(Core.deselect())
            val masked = Core.info()
            assertEquals(expected, masked.layers[1])
            assertContentEquals(intArrayOf(gray, -1, -1), pixels(mask = true))
            assertContentEquals(source, pixels())
            assertFalse(Core.editNode(1, ApplyMask))
            assertEquals(masked, Core.info())
            val preview = assertNotNull(Core.renderTransformPreview(3, 1, 1f, 0f, 1f, 1f, 0f, true))
            assertTrue(Core.applyTransform(1f, 0f, 1f, 1f, 0f, true))
            assertContentEquals(preview, ByteArray(12).also { assertTrue(Core.renderFrame(it)) })
            assertContentEquals(intArrayOf(0, gray, -1), pixels(mask = true))
            assertContentEquals(source, pixels())
            assertEquals(expected, Core.info().layers[1])
            assertTrue(Core.undo())
            assertEquals(masked.copy(redoCount = 1), Core.info())
            assertContentEquals(intArrayOf(gray, -1, -1), pixels(mask = true))
        }
    }

    @Test fun applyingGrayCoverageBakesOnlyOnceAndUndoRestoresBothDevices() {
        for (painted in listOf(false, true)) {
            create(painted)
            val source = pixels()
            val host = Core.info().layers[1]
            assertTrue(Core.editNode(1, AddMask))
            assertTrue(Core.fill(0, 0, gray))
            // Mask opacity belongs to the node and does not scale the stored coverage.
            assertTrue(Core.editNode(1, SetMaskOpacity, 0))
            val masked = Core.info()
            val expected = source.map { if (it == 0) 0 else (it and 0xffffff) or 0x80000000.toInt() }.toIntArray()
            assertContentEquals(expected, IntArray(3) { Core.pick(it, 0) })
            assertTrue(Core.editNode(1, ApplyMask))
            val baked = Core.info()
            assertEquals(masked.undoCount + 1, baked.undoCount)
            assertEquals(
                host.copy(node = host.node.copy(kind = LayerKind.PaintedFill), paintedFillColor = expected[0]),
                baked.layers[1],
            )
            assertContentEquals(expected, pixels())
            assertContentEquals(expected, IntArray(3) { Core.pick(it, 0) })
            assertTrue(Core.undo())
            assertEquals(masked.copy(redoCount = 1), Core.info())
            assertContentEquals(source, pixels())
            assertContentEquals(IntArray(3) { gray }, pixels(mask = true))
            assertTrue(Core.redo())
            assertEquals(baked, Core.info())
            assertContentEquals(expected, pixels())
        }
    }

    @Test fun unchangedPixelsKeepTheSolidWhenApplyingWhiteOrMaskingAnEmptyFill() {
        for (color in listOf(red, 0)) {
            create(color = color)
            val solid = Core.info().layers[1]
            assertTrue(Core.editNode(1, AddMask))
            if (color == 0) assertTrue(Core.editNode(1, InvertMask))
            val before = Core.info()
            assertTrue(Core.editNode(1, ApplyMask))
            assertEquals(solid, Core.info().layers[1])
            assertContentEquals(IntArray(3) { color }, pixels())
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
        }
    }

    @Test fun compactFillMaskTracksRotationCroppingAndBothCanvasPaddingDefaults() {
        for (inverted in listOf(false, true)) {
            create()
            assertTrue(Core.editNode(1, AddMask))
            assertTrue(Core.setSelection(0, 0, 1, 1))
            assertTrue(Core.fill(0, 0, black))
            assertTrue(Core.deselect())
            if (inverted) assertTrue(Core.editNode(1, InvertMask))
            val mark = if (inverted) -1 else black
            val pad = if (inverted) black else -1
            val host = Core.info().layers[1]
            assertEquals(LayerKind.Fill, host.node.kind)
            assertTrue(Core.rotateCanvas(true))
            assertContentEquals(intArrayOf(mark, pad, pad), pixels(mask = true))
            assertTrue(Core.cropCanvas(0, 0, 1, 2))
            assertTrue(Core.resizeImage(1, 4, true))
            assertContentEquals(intArrayOf(mark, mark, pad, pad), pixels(mask = true))
            val cropped = Core.info()
            assertEquals(host, cropped.layers[1])
            assertTrue(Core.resizeCanvas(1, 6, 0, 1))
            assertContentEquals(intArrayOf(pad, mark, mark, pad, pad, pad), pixels(mask = true))
            assertContentEquals(intArrayOf(0, red, red, red, red, 0), pixels())
            assertEquals(
                host.copy(node = host.node.copy(kind = LayerKind.PaintedFill), paintedFillColor = 0),
                Core.info().layers[1],
            )
            assertTrue(Core.undo())
            assertEquals(cropped.copy(redoCount = 1), Core.info())
        }
    }

    @Test fun replacementChecksBothTheGeneratorTileAndTheIndependentMask() {
        val mask = intArrayOf(gray, black, -1)
        val base = LayerInfo(0, "Base", true, 255)
        fun replace(kind: LayerKind, argument: Int, plane: IntArray): Boolean {
            val node = LayerNode(kind, argument = argument, maskEnabled = true, maskOpacity = 93)
            val fill = LayerInfo(1, "Fill", true, 255, node = node)
            return Core.replaceDocument(3, 1, listOf(base, fill), arrayOf(IntArray(3), plane), 1, arrayOf(null, mask))
        }
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill, LayerKind.Pattern)) {
            val solid = kind == LayerKind.Fill
            val ink = if (solid) IntArray(3) { red } else intArrayOf(blue, red, blue)
            if (kind == LayerKind.Pattern) {
                assertTrue(replace(kind, (2 shl 16) or 1, intArrayOf(blue, red)))
                assertContentEquals(intArrayOf(blue, red), Core.fillLayerPattern(1))
            } else {
                assertTrue(replace(kind, red, if (solid) intArrayOf() else ink))
            }
            val before = Core.info()
            assertEquals(kind, before.layers[1].node.kind)
            assertEquals(93, before.layers[1].node.maskOpacity)
            assertFalse(replace(LayerKind.Pattern, (2 shl 16) or 1, intArrayOf(red)))
            assertEquals(before, Core.info())
            assertContentEquals(ink, pixels())
            assertContentEquals(mask, pixels(mask = true))
        }
    }

    @Test fun generatorMaskChangesCoverageWithoutPaintingOrReplacingTheRepeatedTile() {
        importPatternGenerator(5, 1)
        val tile = intArrayOf(red, blue)
        val raw = intArrayOf(red, blue, red, blue, red)
        val mask = intArrayOf(-1, black, black, -1, -1)
        val visible = intArrayOf(red, 0, 0, blue, red)
        fun projection() = IntArray(5).also { assertTrue(Core.render(it)) }
        assertTrue(Core.setFillLayerPattern(1, 2, 1, tile))
        assertFalse(Core.fillLayerForeground(1, black, 1f))
        assertTrue(Core.editNode(1, AddMask))
        assertTrue(Core.setSelection(1, 0, 2, 1))
        assertTrue(Core.fillLayerForeground(1, black, 1f))
        assertTrue(Core.deselect())
        assertContentEquals(visible, projection())
        assertContentEquals(mask, pixels(mask = true))
        assertContentEquals(raw, pixels())
        assertContentEquals(tile, Core.fillLayerPattern(1))
        val before = Core.info()
        assertFalse(Core.editNode(1, SetFill, gray))
        assertFalse(Core.setFillLayerPattern(1, 1, 1, intArrayOf(gray)))
        assertFalse(Core.editNode(1, ApplyMask))
        assertFalse(Core.editNode(1, Rasterize))
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(1, LockMask, 1))
        assertFalse(Core.fillLayerForeground(1, gray, 1f))
        assertFalse(Core.editNode(1, InvertMask))
        assertTrue(Core.editNode(1, EnableMask, 0))
        assertContentEquals(raw, projection())
        assertTrue(Core.undo())
        assertContentEquals(visible, projection())
        assertTrue(Core.undo())
        assertTrue(Core.flipCanvas(true))
        assertContentEquals(visible.reversedArray(), projection())
        assertContentEquals(mask.reversedArray(), pixels(mask = true))
        assertTrue(Core.undo())
        assertContentEquals(visible, projection())
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.editNode(1, Rasterize))
        assertEquals(LayerKind.Paint, Core.info().layers[1].node.kind)
        assertContentEquals(mask, pixels(mask = true))
        assertTrue(Core.editNode(1, ApplyMask))
        assertContentEquals(visible, pixels())
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertContentEquals(mask, pixels(mask = true))
    }
}
