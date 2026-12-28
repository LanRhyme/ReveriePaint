// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopOpacityProjectionTest {
    private val rects = IntArray(32)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun fullRow(width: Int, begin: () -> Int): ByteArray {
        rects.fill(-1)
        assertEquals(1, begin())
        assertContentEquals(intArrayOf(0, 0, width, 1), rects.copyOf(4))
        return ByteArray(width * 4).also { assertTrue(Core.renderTile(it, 0, 0, width, 1)) }
    }

    private fun normal(width: Int) = fullRow(width) { Core.beginRenderTiles(rects) }

    private fun preview(width: Int, index: Int, opacity: Int) = fullRow(width) {
        Core.beginOpacityTiles(rects, index, opacity, -1, -1, 0, intArrayOf())
    }

    @Test fun draggingAndCancellingPreserveCommittedPixelsPickingAndBothHistoryStacks() {
        assertTrue(Core.newDocument(3, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.setLayerOpacity(0, 109))
        val committed = Core.info()
        assertTrue(Core.undo())
        val original = Core.info()
        assertTrue(original.canUndo && original.canRedo)
        val baseline = normal(3)
        assertEquals(0, Core.beginRenderTiles(rects))

        assertContentEquals(ByteArray(12), preview(3, 0, 0))
        val faded = preview(3, 0, 109)
        assertContentEquals(byteArrayOf(0, 0, 109, 109), faded.copyOf(4))
        assertContentEquals(faded, preview(3, 0, 109))
        assertContentEquals(baseline, normal(3))
        assertEquals(0, Core.beginRenderTiles(rects))

        assertContentEquals(faded, preview(3, 0, 109))
        assertEquals(red, Core.pick(0, 0))
        assertContentEquals(IntArray(3) { red }, IntArray(3).also { assertTrue(Core.render(it)) })
        assertEquals(original, Core.info())
        assertTrue(Core.redo())
        assertEquals(committed, Core.info())
        assertContentEquals(faded, normal(3))
        assertTrue(Core.undo())
        assertContentEquals(baseline, normal(3))
    }

    @Test fun maskedMultiplyPreviewMatchesOneCommitWithoutChangingTheMaskOrSelection() {
        val base = LayerInfo(0, "Base", true, 255)
        val ink = LayerInfo(1, "Ink", true, 210, blendMode = "multiply", node = LayerNode(maskEnabled = true))
        val pixels = arrayOf(IntArray(3) { 0xff80c0e0.toInt() }, intArrayOf(red, blue, 0x80ff0000.toInt()))
        val mask = intArrayOf(0xff000000.toInt(), 0xff808080.toInt(), -1)
        assertTrue(Core.replaceDocument(3, 1, listOf(base, ink), pixels, 0, arrayOf(null, mask)))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val before = Core.info()
        val baseline = normal(3)
        val faded = preview(3, 1, 75)
        assertContentEquals(baseline.copyOf(4), faded.copyOf(4))
        assertFalse(baseline.contentEquals(faded))
        assertEquals(before, Core.info())
        assertContentEquals(mask, IntArray(3).also { assertTrue(Core.readLayer(1, it, mask = true)) })
        assertContentEquals(pixels[1], IntArray(3).also { assertTrue(Core.readLayer(1, it)) })
        assertTrue(Core.setLayerOpacity(1, 75))
        assertContentEquals(faded, normal(3))
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertEquals(before.selection, Core.info().selection)
        assertTrue(Core.undo())
        assertContentEquals(baseline, normal(3))
    }

    @Test fun partialInvertUsesTheSameChannelRoundingOnFaintInkAsTheAndroidFilter() {
        val source = intArrayOf(0x01010203, 0x01000000, 0x01ffffff)
        val ink = LayerInfo(0, "Ink", true, 255)
        assertTrue(Core.replaceDocument(3, 1, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.editNode(0, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode(), "Invert"))
        assertTrue(Core.setLayerOpacity(1, 128))
        // At alpha 1, the associated channel truncates before the divide by output alpha.
        val expected = intArrayOf(0x017f7f7f, 0x01808080, 0x017f7f7f)
        assertContentEquals(expected, IntArray(3).also { assertTrue(Core.render(it)) })
        assertTrue(Core.editNode(1, NodeAction.Rasterize))
        assertContentEquals(expected, IntArray(3).also { assertTrue(Core.readLayer(0, it)) })
    }

    @Test fun revealingAZeroOpacityGaussianIncludesTheHaloAcrossTheTileBoundary() {
        val width = 131
        val source = IntArray(width).apply { this[127] = red }
        assertTrue(Core.replaceDocument(width, 1, listOf(LayerInfo(0, "Dot", true, 255)), arrayOf(source), 0))
        val blur = LayerAdjustment.Gaussian.encode(listOf(3))
        assertTrue(Core.editNode(0, NodeAction.AddAdjustment, blur, "Blur"))
        assertTrue(Core.setLayerOpacity(1, 0))
        val before = Core.info()
        val baseline = normal(width)
        val halo = preview(width, 1, 255)
        val alpha = 128 * 4 + 3
        assertEquals(0, baseline[alpha].toInt())
        assertTrue((halo[alpha].toInt() and 255) in 1..254)
        val half = preview(width, 1, 128)
        val coverage = half[alpha].toInt() and 255
        assertTrue(coverage in 1 until (halo[alpha].toInt() and 255))
        // Premultiplied BGRA. The halo remains red at partial opacity.
        assertEquals(coverage, half[alpha - 1].toInt() and 255)
        assertContentEquals(baseline, normal(width))
        assertEquals(before, Core.info())
        assertTrue(Core.setLayerOpacity(1, 255))
        assertContentEquals(halo, normal(width))
    }

    @Test fun onionSkinPreviewsRespectGhostDecayAndActiveOpacityAndRestoreTheSameFrame() {
        val layers = List(3) { LayerInfo(it.toLong(), "Frame $it", true, 255) }
        val pixels = arrayOf(intArrayOf(-1, -1, -1), intArrayOf(blue, 0, blue), intArrayOf(0, red, red))
        assertTrue(Core.replaceDocument(3, 1, layers, pixels, 2))
        val ghosts = intArrayOf(1, 0x80ff0000.toInt())
        fun frame() = Core.beginFrameTiles(rects, false, 2, 0, 100, ghosts)
        val baseline = fullRow(3, ::frame)
        for (index in listOf(1, 2)) {
            val before = Core.info()
            val faded = fullRow(3) { Core.beginOpacityTiles(rects, index, 128, 2, 0, 100, ghosts) }
            val ghost = if (index == 1) 191 else 127
            assertContentEquals(listOf(ghost, ghost, 255, 255), faded.take(4).map { it.toInt() and 255 })
            assertFalse(baseline.contentEquals(faded))
            assertEquals(-1, Core.pickFrame(0, 0, 0))
            assertEquals(red, Core.pickFrame(1, 0, 0))
            assertEquals(before, Core.info())
            assertContentEquals(baseline, fullRow(3, ::frame))
            assertEquals(0, frame())
            assertTrue(Core.setLayerOpacity(index, 128))
            assertContentEquals(faded, fullRow(3, ::frame))
            assertTrue(Core.undo())
            assertContentEquals(baseline, fullRow(3, ::frame))
        }
    }

    @Test fun invalidPreviewsDoNotConsumeDamageOrReplaceTheCurrentProjection() {
        fun reject(
            index: Int = 1, opacity: Int = 128, active: Int = -1, paper: Int = -1,
            tint: Int = 0, ghosts: IntArray = intArrayOf(), out: IntArray = rects,
        ) = assertEquals(-1, Core.beginOpacityTiles(out, index, opacity, active, paper, tint, ghosts))
        reject()
        assertTrue(Core.newDocument(3, 1))
        assertTrue(Core.fill(0, 0, red))
        val before = Core.info()
        for (index in listOf(-1, 0, 2, Int.MAX_VALUE)) reject(index)
        for (opacity in listOf(-1, 256, Int.MAX_VALUE)) reject(opacity = opacity)
        reject(out = IntArray(31))
        reject(active = -2)
        reject(paper = 0)
        reject(tint = 1)
        reject(ghosts = intArrayOf(0, blue))
        reject(active = 0)
        reject(active = 1, tint = 101)
        reject(active = 1, ghosts = intArrayOf(0))
        reject(active = 1, ghosts = intArrayOf(1, red))
        reject(active = 1, ghosts = IntArray(42))
        val baseline = normal(3)
        preview(3, 1, 96)
        reject(index = 2)
        assertContentEquals(baseline, normal(3))
        assertEquals(before, Core.info())
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, blue, 2f, Core.ROUND))
        reject()
        Core.cancelStroke()
        assertEquals(before, Core.info())
    }
}
