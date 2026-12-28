// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopBrushFlowTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun pixels() = Core.info().run { IntArray(width * height).also { assertTrue(Core.render(it)) } }

    @Test fun perDabFlowIsIndependentOfTheOpacityCapAndStationaryEvents() {
        assertTrue(Core.newDocument(12, 1, 0))
        assertTrue(Core.setBrushFlow(.5f))
        for (bad in listOf(-1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) assertFalse(Core.setBrushFlow(bad))
        assertTrue(Core.beginStroke(3.5f, .5f, 1f, 0x80ff0000.toInt(), 5f, Core.ROUND))
        assertEquals(64, Core.pick(3, 0) ushr 24)
        assertFalse(Core.setBrushFlow(1f))
        assertTrue(Core.moveStroke(floatArrayOf(3.5f, .5f, 1f), 1))
        assertEquals(64, Core.pick(3, 0) ushr 24)
        assertTrue(Core.moveStroke(floatArrayOf(4f, .5f, 1f), 1))
        assertEquals(96, Core.pick(3, 0) ushr 24)
        assertTrue(Core.moveStroke(floatArrayOf(8.5f, .5f, 1f), 1))
        assertTrue(Core.endStroke())
        val ink = pixels()
        assertTrue(ink.all { it ushr 24 <= 128 })
        assertTrue(ink.any { it ushr 24 > 115 })
        assertEquals(1, Core.info().undoCount)
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(ink, pixels())
    }

    @Test fun zeroFlowNeverAddsHistoryAndANewDocumentRestoresFullFlow() {
        assertTrue(Core.newDocument(5, 1, 0))
        val before = Core.info()
        assertTrue(Core.setBrushFlow(0f))
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, -1, 3f, Core.ROUND))
        assertTrue(Core.moveStroke(floatArrayOf(4f, .5f, 1f), 1))
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertTrue(Core.newDocument(5, 1, 0))
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, -1, 3f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(-1, Core.pick(1, 0))
        assertTrue(Core.setBrushFlow(.25f))
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, -1, 3f, Core.ERASER))
        assertEquals(191, Core.pick(1, 0) ushr 24)
        Core.cancelStroke()
        assertEquals(-1, Core.pick(1, 0))
    }

    @Test fun segmentedAndSparseSamplesStayIdenticalAcrossTilesAndReflectedCopies() {
        val mirror = floatArrayOf(-1f, 0f, 270f, 0f, 1f, 0f)
        fun draw(split: Boolean): IntArray {
            assertTrue(Core.newDocument(270, 9, 0))
            assertTrue(Core.setBrushFlow(.16f))
            assertTrue(Core.beginSymmetricStroke(3.5f, 4.5f, 1f, -1, 7f, Core.ROUND, mirror))
            if (split) {
                for (i in 4..123) assertTrue(Core.moveStroke(floatArrayOf(i + .5f, 4.5f, 1f), 1))
            } else assertTrue(Core.moveStroke(floatArrayOf(123.5f, 4.5f, 1f), 1))
            assertTrue(Core.endStroke())
            return pixels()
        }
        val sparse = draw(false)
        assertTrue(sparse[4 * 270 + 64] ushr 24 in 128..254)
        for (x in 0..134) assertEquals(sparse[4 * 270 + x], sparse[4 * 270 + 269 - x])
        assertContentEquals(sparse, draw(true))
    }

    @Test fun stampAndScratchApplyFlowBeforeTheTextureAndNeverShareTheirSettings() {
        assertTrue(Core.newDocument(6, 1, 0))
        val key = Core.configureRasterSurface(1, 1, byteArrayOf(-128), 1f, 0, 0, null, 1f, .2f, 0f, 0)
        assertTrue(key > 0)
        assertTrue(Core.setBrushFlow(.5f))
        val tip = byteArrayOf(-1)
        val out = ByteArray(24)
        val points = floatArrayOf(2.5f, .5f, 1f)
        fun trial(op: Int, count: Int) = Core.processScratchpad(
            op, 6, 1, points, count, Core.SCRATCH_STAMP, -1, 3f, .25f, 0f, .1f,
            0, 1f, 1f, out, stampWidth = 1, stampHeight = 1, stampMask = tip, surface = key,
        )
        assertEquals(2, trial(Core.SCRATCH_BEGIN, 1))
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        assertEquals(32, out[11].toInt() and 255)
        assertFalse(Core.info().canUndo)
        assertTrue(Core.beginStampStroke(2.5f, .5f, 1f, -1, 3f, 1, 1, tip, .1f, 0f, false, floatArrayOf(), key))
        assertEquals(64, Core.pick(2, 0) ushr 24)
        assertTrue(Core.moveStroke(floatArrayOf(3.5f, .5f, 1f), 1))
        assertTrue(Core.endStroke())
        assertTrue(Core.pick(2, 0) ushr 24 in 90..128)
    }
}
