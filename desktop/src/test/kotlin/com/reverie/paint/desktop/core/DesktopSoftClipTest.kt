// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import kotlin.test.*

class DesktopSoftClipTest {
    private val red = 0xffff0000.toInt()
    private val black = 0xff000000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val width = 256
    private val height = 4
    private val ramp = ByteArray(width * height) { it.toByte() }

    @AfterTest fun close() = Core.closeDocument()

    private fun open(ink: Int, mask: ByteArray = ramp) {
        assertTrue(Core.replaceDocument(
            width, height, listOf(LayerInfo(1, "Paint", true, 255)), arrayOf(IntArray(ramp.size) { ink }), 0,
            selections = listOf(StoredSelectionInfo("a", "Ramp")), selectionMasks = arrayOf(mask),
        ))
        assertTrue(Core.loadSelection("a", 0))
    }

    private fun pixels() = IntArray(ramp.size).also { assertTrue(Core.readLayer(0, it)) }
    private fun frame() = ByteArray(ramp.size * 4).also { assertTrue(Core.renderFrame(it)) }

    @Test fun floodFillVisitsEachPixelOnceEvenWhenTinyCoverageRoundsToAnUnchangedColor() {
        open(black)
        assertTrue(Core.fill(101, 2, red))
        assertContentEquals(IntArray(ramp.size) { black or ((it % width) shl 16) }, pixels())
        assertTrue(Core.undo())
        assertTrue(Core.fill(97, 3, 0xff000001.toInt()))
        assertContentEquals(IntArray(ramp.size) { if (it % width >= 128) black + 1 else black }, pixels())
        assertTrue(Core.undo())
        open(0)
        assertTrue(Core.fill(255, 0, red))
        assertContentEquals(IntArray(ramp.size) {
            if (it % width == 0) 0 else 0xff0000 or (it shl 24)
        }, pixels())
    }

    @Test fun allOpacityLevelsAreIdenticalInFilterAndTonePreviewsAndFinalPixels() {
        open(black)
        val expected = IntArray(ramp.size) { black or ((it % width) * 0x010101) }
        val code = LayerAdjustment.Invert.encode()
        val preview = assertNotNull(Core.renderPixelFilterPreview(width, height, 0, code))
        assertTrue(Core.applyPixelFilter(0, code))
        assertContentEquals(expected, pixels())
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        val tone = IntArray(256) { (255 - it) * 0x010101 }
        assertContentEquals(preview, Core.renderTonePreview(width, height, tone, false, 255))
        assertTrue(Core.applyTone(tone, false, 255))
        assertContentEquals(expected, pixels())
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertTrue(Core.filterLayer(Core.INVERT))
        assertContentEquals(expected, pixels())
    }

    @Test fun liveStrokeAndGradientMatchCommitEvenWhenOnlyPartialCoverageTouchesTheCanvas() {
        fun paint(start: () -> Boolean) {
            open(0)
            assertTrue(start())
            assertTrue(Core.moveStroke(floatArrayOf(255f, 2f, 1f), 1))
            val preview = frame()
            assertTrue(Core.endStroke())
            assertContentEquals(preview, frame())
            val result = pixels()
            for (x in listOf(0, 2, 64, 96, 128, 192, 240)) {
                assertEquals(x, result[width * 2 + x] ushr 24, "alpha at $x")
            }
            assertTrue(Core.undo())
            assertContentEquals(IntArray(ramp.size), pixels())
        }
        paint { Core.beginStroke(1f, 2f, 1f, red, 24f, Core.ROUND) }
        paint { Core.beginGradientStroke(1f, 2f, 0, 0, floatArrayOf(0f, 1f), intArrayOf(red, blue)) }
        open(red)
        assertTrue(Core.beginStroke(1f, 2f, 1f, -1, 24f, Core.ERASER))
        assertTrue(Core.moveStroke(floatArrayOf(255f, 2f, 1f), 1))
        val preview = frame()
        assertTrue(Core.endStroke())
        assertContentEquals(preview, frame())
        assertEquals(127, pixels()[2 * width + 128] ushr 24)
    }

    @Test fun aTranslatedFeatheredEllipseRetainsUnselectedPixelsAndItsActualMaskAcrossUndo() {
        val mask = ByteArray(ramp.size) { i ->
            val x = i % width
            val y = i / width
            when {
                x !in 62..65 || ((y == 0 || y == 3) && x in listOf(62, 65)) -> 0
                x in 63..64 && y in 1..2 -> -1
                else -> 105
            }
        }
        open(red, mask)
        val before = Core.info()
        val preview = assertNotNull(Core.renderTransformPreview(width, height, 64f, 0f, 1f, 1f, 0f, false))
        assertTrue(Core.applyTransform(64f, 0f, 1f, 1f, 0f, false))
        assertContentEquals(preview, frame())
        val transformed = pixels()
        assertEquals(red, transformed[62])
        assertEquals(150, transformed[63] ushr 24)
        assertEquals(0, transformed[width + 63])
        assertEquals(before.selection?.copy(x = 126), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(before.selection, Core.info().selection)
        assertContentEquals(IntArray(ramp.size) { red }, pixels())
        assertTrue(Core.redo())
        assertTrue(Core.saveSelection("b", "Shifted"))
        val shifted = ByteArray(ramp.size) { if (it % width < 64) 0 else mask[it - 64] }
        assertContentEquals(shifted, Core.storedSelectionMask("b"))
    }

    @Test fun smoothScalingInterpolatesTheMaskIndependentlyOfPaintAndNeverImportsUnselectedRgb() {
        val start = intArrayOf(0, red, blue, red, 0, 0)
        assertTrue(Core.replaceDocument(
            6, 1, listOf(LayerInfo(1, "Paint", true, 255)), arrayOf(start), 0,
            selections = listOf(StoredSelectionInfo("a", "Split")),
            selectionMasks = arrayOf(byteArrayOf(0, -1, 0, 64, 0, 0)),
        ))
        assertTrue(Core.loadSelection("a", 0))
        val preview = assertNotNull(Core.renderTransformPreview(6, 1, .5f, 0f, 2f, 1f, 0f, false))
        assertTrue(Core.applyTransform(.5f, 0f, 2f, 1f, 0f, false))
        val output = IntArray(6)
        assertTrue(Core.readLayer(0, output))
        assertEquals(0xff4000bf.toInt(), output[2])
        assertEquals(0x30ff0000, output[4])
        assertEquals(0x40ff0000, output[5])
        assertContentEquals(preview, ByteArray(24).also { assertTrue(Core.renderFrame(it)) })
        assertTrue(Core.saveSelection("b", "Scaled"))
        assertContentEquals(byteArrayOf(-1, -65, 64, 16, 48, 64), Core.storedSelectionMask("b"))
    }

    @Test fun rotatingAndFlippingAHollowMaskTransformsTheHoleEvenOverTransparentPixels() {
        assertTrue(Core.newDocument(8, 8, 0))
        assertTrue(Core.setSelection(1, 1, 6, 6))
        assertTrue(Core.setSelection(2, 2, 2, 1, 2))
        assertTrue(Core.fill(1, 1, blue))
        assertTrue(Core.applyTransform(0f, 0f, 1f, 1f, 90f, false))
        assertTrue(Core.flipLayer(false))
        assertTrue(Core.saveSelection("result", "Ring"))
        val result = assertNotNull(Core.storedSelectionMask("result"))
        repeat(64) {
            val x = it % 8
            val y = it / 8
            val selected = x in 1..6 && y in 1..6 && !(x == 5 && y in 4..5)
            assertEquals(if (selected) 255 else 0, result[it].toInt() and 255)
            assertEquals(if (selected) blue else 0, Core.pick(x, y))
        }
    }
}
