// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.*

class DesktopSoloProjectionTest {
    private val rects = IntArray(32)
    private val black = 0xff000000.toInt()
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()
    private val paper = LayerInfo(0, "Paper", true, 255, locked = true, isBackground = true)
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val group = ink.copy(name = "Group", node = LayerNode(LayerKind.Group))
    private val cover = ink.copy(name = "Cover")

    @AfterTest fun close() = Core.closeDocument()

    private fun solid(color: Int) = IntArray(4) { color }

    // All expected pixels are opaque, so BGRA bytes also give the straight ARGB picker values.
    private fun row(bytes: ByteArray) = IntArray(4).also {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it)
    }

    private fun tile() = row(ByteArray(16).also { assertTrue(Core.renderTile(it, 0, 0, 4, 1)) })

    private fun assertSolo(index: Int, mode: Int, expected: IntArray) {
        assertEquals(1, Core.beginFrameTiles(rects, false, index, mode, 0, intArrayOf()))
        assertContentEquals(expected, tile())
        assertContentEquals(expected, IntArray(4) { Core.pickSolo(it, 0, index, mode) })
    }

    @Test fun isolatedClipDetachesFromItsBaseButKeepsAncestorMasksAndPaper() {
        val base = ink.copy(node = LayerNode(depth = 2))
        val clip = ink.copy(node = LayerNode(depth = 2, alpha = LayerAlpha.Clip, maskEnabled = true))
        val inner = group.copy(node = group.node.copy(depth = 1, maskEnabled = true))
        val outer = group.copy(node = group.node.copy(maskEnabled = true))
        assertTrue(Core.replaceDocument(
            4, 1, listOf(paper, base, clip, inner, outer, cover),
            arrayOf(solid(blue), intArrayOf(0, green, green, green), solid(red), intArrayOf(), intArrayOf(), solid(black)),
            5, arrayOf(null, null, intArrayOf(-1, -1, black, -1), intArrayOf(-1, -1, -1, black),
                intArrayOf(-1, black, -1, -1), null),
        ))
        val before = Core.info()
        assertSolo(2, -2, intArrayOf(red, blue, blue, blue))
        // Selecting the parent includes the clipping base again, without exposing the cover.
        assertSolo(3, -2, intArrayOf(blue, blue, green, blue))
        assertEquals(black, Core.pick(0, 0))
        assertContentEquals(solid(black), IntArray(4).also { assertTrue(Core.render(it)) })
        assertEquals(before, Core.info())
    }

    @Test fun rawPaintAndGrayscaleMaskIgnoreTheTargetsBlendAndOpacity() {
        val masked = ink.copy(opacity = 128, blendMode = "multiply", node = LayerNode(maskEnabled = true))
        val coverage = intArrayOf(black, 0xff404040.toInt(), 0xff808080.toInt(), -1)
        assertTrue(Core.replaceDocument(
            4, 1, listOf(paper, masked, cover), arrayOf(solid(blue), solid(red), solid(black)), 2,
            arrayOf(null, coverage, null),
        ))
        val before = Core.info()
        assertSolo(1, -3, solid(red))
        assertSolo(1, -4, coverage)
        assertEquals(1, Core.beginRenderTiles(rects))
        assertContentEquals(solid(black), tile())
        assertEquals(before, Core.info())
    }

    @Test fun opacityFilterAndTransformPreviewOnlyTheChosenBranchAndLeaveRedoIntact() {
        val child = ink.copy(node = LayerNode(depth = 1))
        assertTrue(Core.replaceDocument(
            4, 1, listOf(paper, child, group, cover),
            arrayOf(solid(blue), intArrayOf(0, red, 0, 0), intArrayOf(), solid(black)), 1,
        ))
        assertTrue(Core.setLayerOpacity(1, 50))
        assertTrue(Core.undo())
        val before = Core.info()
        val view = intArrayOf(2, -2, 0)
        val original = intArrayOf(blue, red, blue, blue)
        assertSolo(2, -2, original)
        assertEquals(1, Core.beginOpacityTiles(rects, 1, 0, 2, -2, 0, intArrayOf()))
        assertContentEquals(solid(blue), tile())

        fun filtered(compare: Boolean) = row(assertNotNull(Core.renderPixelFilterPreview(
            4, 1, 1, LayerAdjustment.Invert.encode(), original = compare, frame = view,
        )))
        assertContentEquals(original, filtered(true))
        assertContentEquals(intArrayOf(blue, 0xff00ffff.toInt(), blue, blue), filtered(false))
        val targets = intArrayOf(1)
        val bounds = assertNotNull(Core.transformBounds(targets))
        val shifted = assertNotNull(Core.renderLayersTransform(
            4, 1, targets, bounds, 1f, 0f, 1f, 1f, 0f, true, frame = view,
        ))
        assertContentEquals(intArrayOf(blue, blue, red, blue), row(shifted))
        assertContentEquals(solid(black), IntArray(4).also { assertTrue(Core.render(it)) })
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
        assertEquals(50, Core.info().layers[1].opacity)
    }
}
