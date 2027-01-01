// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushPipe
import kotlin.test.*

class DesktopStampPipeTest {
    @AfterTest fun finish() = Core.closeDocument()

    private fun configure(
        planes: ByteArray?, count: Int, mode: Int = BrushPipe.INCREMENTAL, side: Int = 1, mask: ByteArray? = null,
    ): Long {
        val edge = if (mask == null) 0 else 1
        return Core.configureRasterSurface(
            0, 0, null, 1f, edge, edge, mask, 1f, 1f, 0f, 0,
            maskFrames = mask?.size ?: 1, maskMode = if (mask == null) 0 else BrushPipe.INCREMENTAL,
            primaryWidth = side, primaryHeight = side, primary = planes, primaryFrames = count, primaryMode = mode,
        )
    }

    private fun start(key: Long, pressure: Float = 1f, side: Int = 1, copies: FloatArray = floatArrayOf()) =
        Core.beginStampStroke(
            .5f, .5f, pressure, -1, 1f, side, side, ByteArray(side * side) { -1 }, 1f, 0f, false, copies, key,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f,
        )

    private fun alpha(): List<Int> {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.render(it)) }.map { it ushr 24 }
    }

    @Test fun skippedDabsAndTransparentGapsConsumeTheirOwnFrameOnBothPipes() {
        assertTrue(Core.newDocument(8, 1, 0))
        val planes = byteArrayOf(0, 64, -1)
        val key = configure(planes, 3, mask = byteArrayOf(-1, -128))
        assertTrue(key > 0)
        planes.fill(0)
        val expected = listOf(0, 32, 255, 0, 64, 128, 0, 32)
        assertTrue(start(key))
        assertTrue(Core.moveStroke(floatArrayOf(2.5f, .5f, 1f), 1))
        assertTrue(Core.moveStroke(floatArrayOf(4.5f, .5f, 1f, 7.5f, .5f, 1f), 2))
        assertEquals(expected, alpha())
        assertTrue(Core.endStroke())
        assertEquals(expected, alpha())
        assertTrue(Core.undo())
        assertEquals(List(8) { 0 }, alpha())
        assertTrue(Core.redo())
        assertEquals(expected, alpha())
        assertTrue(Core.undo())
        assertTrue(Core.setSelection(4, 0, 4, 1))
        assertTrue(start(key))
        assertTrue(Core.moveStroke(floatArrayOf(7.5f, .5f, 1f), 1))
        assertEquals(List(4) { 0 } + expected.drop(4), alpha())
        Core.cancelStroke()
    }

    @Test fun pressurePicksAFrameIndependentlyOfSizeAndOpacity() {
        assertTrue(Core.newDocument(1, 1, 0))
        val key = configure(byteArrayOf(53, 119, -1), 3, BrushPipe.PRESSURE)
        assertTrue(key > 0)
        for ((pressure, value) in listOf(.1f to 53, .24f to 53, .25f to 119, .74f to 119, .75f to 255, 1f to 255)) {
            assertTrue(start(key, pressure))
            assertEquals(value, alpha().single(), "pressure=$pressure")
            Core.cancelStroke()
        }
    }

    @Test fun randomizedDabsAgreeOnAllSymmetryBranchesAndVaryBetweenStrokes() {
        assertTrue(Core.newDocument(64, 2, 0))
        val key = configure(byteArrayOf(32, 96, -1), 3, BrushPipe.RANDOM)
        assertTrue(key > 0)
        val mirror = floatArrayOf(1f, 0f, 0f, 0f, -1f, 2f)
        fun draw(): List<Int> {
            assertTrue(start(key, copies = mirror))
            assertTrue(Core.moveStroke(floatArrayOf(3.5f, .5f, 1f, 63.5f, .5f, 1f), 2))
            assertTrue(Core.endStroke())
            val image = alpha()
            assertEquals(image.take(64), image.drop(64))
            assertEquals(setOf(32, 96, 255), image.toSet())
            assertTrue(Core.undo())
            return image
        }
        assertNotEquals(draw(), draw())
    }

    @Test fun reducingEachFrameMatchesTheScratchpadAndSurvivesReplacingTheCachedSequence() {
        assertTrue(Core.newDocument(4, 1, 0))
        val key = configure(byteArrayOf(-1, 0, 0, -1, -1, 0, 0, 0), 2, side = 2)
        assertTrue(key > 0)
        val pixels = ByteArray(16)
        val points = floatArrayOf(.5f, .5f, 1f, 3.5f, .5f, 1f)
        fun preview(op: Int, samples: Int) = Core.processScratchpad(
            op, 4, 1, points, samples, Core.SCRATCH_STAMP, -1, 1f, 1f, 0f, 1f, 0, 1f, 1f, pixels,
            stampWidth = 2, stampHeight = 2, stampMask = ByteArray(4) { -1 }, surface = key,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f,
        )
        assertEquals(2, preview(Core.SCRATCH_BEGIN, 2))
        assertEquals(1, preview(Core.SCRATCH_END, 0))
        val expected = List(4) { pixels[it * 4 + 3].toInt() and 255 }
        assertEquals(listOf(128, 64, 128, 64), expected)
        assertFalse(Core.info().canUndo)
        assertTrue(start(key, side = 2))
        assertTrue(configure(byteArrayOf(67, 24), 2) > 0)
        assertTrue(Core.moveStroke(points, 2))
        assertTrue(Core.endStroke())
        assertEquals(expected, alpha())
    }

    @Test fun malformedOrMismatchedFramesLeaveThePreviousSequenceAvailable() {
        assertTrue(Core.newDocument(1, 1, 0))
        val key = configure(byteArrayOf(73, 4), 2)
        assertTrue(key > 0)
        for (mode in listOf(-1, 0, 4)) assertEquals(0L, configure(byteArrayOf(1, 2), 2, mode))
        for (count in listOf(0, 1, 65, Int.MAX_VALUE)) assertEquals(0L, configure(byteArrayOf(1), count))
        assertEquals(0L, configure(null, 2))
        assertEquals(0L, configure(byteArrayOf(1), 2))
        assertEquals(0L, configure(ByteArray(2), 2))
        assertEquals(0L, configure(ByteArray(512 * 512 * 17) { -1 }, 17, side = 512))
        assertFalse(start(key, side = 2))
        assertFalse(Core.beginStroke(.5f, .5f, 1f, -1, 1f, Core.ROUND, surface = key))
        assertTrue(start(key))
        assertEquals(listOf(73), alpha())
        Core.cancelStroke()
        assertFalse(Core.info().canUndo)
    }
}
