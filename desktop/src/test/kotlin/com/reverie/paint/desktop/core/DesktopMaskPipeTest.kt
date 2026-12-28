// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopMaskPipeTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun configure(
        planes: ByteArray?, count: Int, mode: Int = 2, side: Int = 1,
    ) = Core.configureRasterSurface(
        0, 0, null, 1f, side, side, planes, 1f, 1f, 0f, 0,
        maskFrames = count, maskMode = mode,
    )

    private fun alpha(): List<Int> {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.render(it)) }.map { it ushr 24 }
    }

    private fun start(key: Long, pressure: Float = 1f, size: Float = 1f) {
        assertTrue(key > 0)
        assertTrue(Core.beginStroke(.5f, .5f, pressure, -1, size, Core.ROUND, surface = key))
    }

    @Test fun emptyFramesAdvanceAcrossBatchesAndEachNewStrokeRestartsThePipe() {
        assertTrue(Core.newDocument(8, 1, 0))
        val mask = byteArrayOf(0, 64, -1)
        val key = configure(mask, 3)
        mask.fill(0)
        val expected = listOf(0, 64, 255, 0, 64, 255, 0, 64)
        start(key)
        assertTrue(Core.moveStroke(floatArrayOf(1.5f, .5f, 1f, 3.5f, .5f, 1f), 2))
        assertTrue(Core.moveStroke(floatArrayOf(7.5f, .5f, 1f), 1))
        assertEquals(expected, alpha())
        assertTrue(Core.endStroke())
        assertEquals(expected, alpha())
        assertTrue(Core.undo())
        assertEquals(List(8) { 0 }, alpha())

        // A clipped start still consumes its dabs. Increasing pressure in place reuses the same index.
        assertTrue(Core.setSelection(4, 0, 4, 1))
        start(key)
        assertTrue(Core.moveStroke(floatArrayOf(4.5f, .5f, 0f, 4.5f, .5f, 1f, 7.5f, .5f, 1f), 3))
        assertEquals(List(4) { 0 } + expected.drop(4), alpha())
        Core.cancelStroke()
        assertEquals(List(8) { 0 }, alpha())
    }

    @Test fun perFrameReductionAgreesOnTheScratchpadAndTheDocument() {
        assertTrue(Core.newDocument(4, 1, 0))
        val key = configure(byteArrayOf(-1, -1, 0, 0, 0, 0, -1, 0), 2, side = 2)
        assertTrue(key > 0)
        val bytes = ByteArray(16)
        val points = floatArrayOf(.5f, .5f, 1f, 3.5f, .5f, 1f)
        fun trial(action: Int, samples: Int) = Core.processScratchpad(
            action, 4, 1, points, samples, Core.ROUND, -1, 1f, 1f, 0f, .1f, 0, 1f, 1f, bytes,
            surface = if (action == Core.SCRATCH_BEGIN) key else 0,
        )
        assertEquals(2, trial(Core.SCRATCH_BEGIN, 2))
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        val preview = List(4) { bytes[it * 4 + 3].toInt() and 255 }
        assertEquals(listOf(128, 64, 128, 64), preview)
        assertFalse(Core.info().canUndo)
        start(key)
        // Replacing the asset while painting must not retire the immutable planes of the active stroke.
        assertTrue(configure(byteArrayOf(-1), 1, mode = 0) > 0)
        assertTrue(Core.moveStroke(points, 2))
        assertTrue(Core.endStroke())
        assertEquals(preview, alpha())
    }

    @Test fun pressureUsesTheNearestFrameWhilePreservingStaticTipSizeAndOpacity() {
        assertTrue(Core.newDocument(8, 8, 0))
        val values = byteArrayOf(60, 125, -1)
        fun stamp(key: Long, pressure: Float): List<Int> {
            start(key, pressure, 8f)
            return alpha().also { Core.cancelStroke() }
        }
        for ((pressure, frame) in listOf(.24f to 0, .25f to 1, .74f to 1, .75f to 2, 1f to 2)) {
            val expected = stamp(configure(byteArrayOf(values[frame]), 1, mode = 0), pressure)
            assertTrue(expected.first() > 0)
            assertEquals(expected, stamp(configure(values, 3, mode = 3), pressure))
        }
    }

    @Test fun randomSelectionSharesIndicesAcrossReflectedCopiesAndVariesByStroke() {
        assertTrue(Core.newDocument(64, 2, 0))
        val mirror = floatArrayOf(1f, 0f, 0f, 0f, -1f, 2f)
        val key = configure(byteArrayOf(32, 96, -1), 3, mode = 1)
        assertTrue(key > 0)
        fun draw(): List<Int> {
            assertTrue(Core.beginSymmetricStroke(.5f, .5f, 1f, -1, 1f, Core.ROUND, mirror, key))
            assertTrue(Core.moveStroke(floatArrayOf(17.5f, .5f, 1f, 63.5f, .5f, 1f), 2))
            assertTrue(Core.endStroke())
            val image = alpha()
            assertEquals(image.take(64), image.drop(64))
            assertEquals(setOf(32, 96, 255), image.toSet())
            assertTrue(Core.undo())
            return image
        }
        assertNotEquals(draw(), draw())
    }

    @Test fun invalidPipeCannotReplaceTheLastAcceptedSurface() {
        assertTrue(Core.newDocument(1, 1, 0))
        val key = configure(byteArrayOf(96, 32), 2)
        for (count in listOf(-1, 0, 65, Int.MAX_VALUE)) assertEquals(0L, configure(byteArrayOf(1), count))
        for (mode in listOf(-1, 0, 4)) assertEquals(0L, configure(byteArrayOf(1, 2), 2, mode))
        assertEquals(0L, configure(null, 1, side = 0))
        assertEquals(0L, configure(byteArrayOf(1), 2))
        assertEquals(0L, configure(byteArrayOf(1, 2, 3), 2))
        assertEquals(0L, configure(ByteArray(2), 2))
        assertEquals(0L, configure(ByteArray(513 * 513) { -1 }, 1, side = 513))
        assertEquals(0L, configure(ByteArray(512 * 512 * 17) { -1 }, 17, side = 512))
        start(key)
        assertEquals(listOf(96), alpha())
        Core.cancelStroke()
        assertTrue(configure(ByteArray(256 * 256 * 64) { -1 }, 64, side = 256) > 0)
    }
}
