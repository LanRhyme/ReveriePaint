// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopTexturePressureTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun pattern(minimum: Float, tile: ByteArray = byteArrayOf(0), mask: ByteArray? = null) =
        Core.configureRasterSurface(
            tile.size, 1, tile, 1f, mask?.size ?: 0, if (mask == null) 0 else 1, mask, 1f, 1f, 0f, 0,
            textureMinimum = minimum, textureSoft = true,
        )

    private fun pixels(width: Int) =
        IntArray(width).also { assertTrue(Core.render(it)) }.map { it ushr 24 }

    @Test fun firstDabUsesTheMinimumAsAFractionOfTheConfiguredStrength() {
        assertTrue(Core.newDocument(3, 1, 0))
        val tile = byteArrayOf(0, -128, -1)
        fun tap(m: Float, pressure: Float): List<Int> {
            val key = pattern(m, tile)
            assertTrue(key > 0)
            assertTrue(Core.beginStroke(1.5f, .5f, pressure, -1, 16f, Core.ROUND, surface = key))
            return pixels(3).also { Core.cancelStroke() }
        }
        // Quarter pressure gives an untextured opacity of 128. At a 50% floor
        // the texture keeps 62.5% of its reduction, including its middle gray.
        assertEquals(listOf(96, 112, 128), tap(0f, .25f))
        assertEquals(listOf(48, 88, 128), tap(.5f, .25f))
        assertEquals(listOf(0, 64, 128), tap(1f, .25f))
        assertEquals(tap(-1f, .25f), tap(1f, .25f))
        assertEquals(listOf(0, 128, 255), tap(.5f, 1f))
        assertEquals(listOf(0, 0, 0), tap(0f, 0f))
    }

    @Test fun strokeInterpolatesPressureAndSharesItsPatternWithScratchWithoutDoubleApplication() {
        val width = 17
        assertTrue(Core.newDocument(width, 1, 0))
        val key = pattern(0f)
        val line = floatArrayOf(.5f, .5f, .25f, 16.5f, .5f, 1f)
        val bytes = ByteArray(width * 4)
        fun trial(action: Int, count: Int) = Core.processScratchpad(
            action, width, 1, line, count, Core.ROUND, -1, 4f, 1f, 0f, .1f, 0, 1f, 1f, bytes, surface = key,
        )
        assertEquals(2, trial(Core.SCRATCH_BEGIN, 2))
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        assertFalse(Core.info().canUndo)
        assertTrue(Core.beginStroke(.5f, .5f, .25f, -1, 4f, Core.ROUND, surface = key))
        assertTrue(Core.moveStroke(line, 2))
        val preview = pixels(width)
        assertEquals(96, preview.first())
        assertEquals(76, preview[8])
        assertEquals(0, preview.last())
        assertEquals(List(width) { bytes[it * 4 + 3].toInt() and 255 }, preview)
        assertTrue(Core.endStroke())
        assertEquals(preview, pixels(width))
        assertTrue(Core.undo())
        assertEquals(List(width) { 0 }, pixels(width))
        assertTrue(Core.redo())
        assertEquals(preview, pixels(width))
        assertEquals(0, trial(Core.SCRATCH_UNDO, 0))
        assertTrue(bytes.all { it == 0.toByte() })
    }

    @Test fun lowFlowAppliesTextureToEachOverlappingPrimaryDabBeforeAccumulation() {
        assertTrue(Core.newDocument(4, 1, 0))
        assertTrue(Core.setBrushFlow(.5f))
        val key = pattern(0f)
        for (stamp in listOf(false, true)) {
            val started = if (stamp) Core.beginStampStroke(
                .5f, .5f, .25f, -1, 10f, 1, 1, byteArrayOf(-1), .1f, 0f, false, floatArrayOf(), key,
            ) else Core.beginStroke(.5f, .5f, .25f, -1, 10f, Core.ROUND, surface = key)
            assertTrue(started)
            assertEquals(48, pixels(4).first())
            assertTrue(Core.moveStroke(floatArrayOf(1.5f, .5f, .25f), 1))
            assertEquals(87, pixels(4).first())
            // The next full-pressure dab is transparent on this tile and cannot erase earlier dabs.
            assertTrue(Core.moveStroke(floatArrayOf(2.5f, .5f, 1f), 1))
            assertEquals(87, pixels(4).first())
            Core.cancelStroke()
        }
    }

    @Test fun secondaryStampIsNotTexturedAndReflectedStampsSampleDocumentCoordinates() {
        assertTrue(Core.newDocument(10, 1, 0))
        val key = pattern(0f, byteArrayOf(0, -1), byteArrayOf(-1))
        val mirror = floatArrayOf(-1f, 0f, 10f, 0f, 1f, 0f)
        for (stamp in listOf(false, true)) {
            val started = if (stamp) Core.beginStampStroke(
                .5f, .5f, .25f, -1, 6f, 1, 1, byteArrayOf(-1), 1f, 0f, false, mirror, key,
            ) else Core.beginSymmetricStroke(.5f, .5f, .25f, -1, 6f, Core.ROUND, mirror, key)
            assertTrue(started)
            val preview = pixels(10)
            assertEquals(48, preview.first())
            assertEquals(64, preview.last())
            assertEquals(0, preview[5])
            Core.cancelStroke()
        }
    }

    @Test fun invalidStateCannotReplaceOrLeakAPressurePattern() {
        assertTrue(Core.newDocument(1, 1, 0))
        // Paint opaque ink on the editable layer, leaving the background transparent.
        assertTrue(Core.beginStroke(.5f, .5f, 1f, -1, 8f, Core.ROUND))
        assertTrue(Core.endStroke())
        val key = pattern(0f)
        for (value in listOf(-2f, -.2f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0L, pattern(value))
        }
        fun erase(x: Float, surface: Long) = Core.beginStroke(x, .5f, .25f, -1, 8f, Core.ERASER, surface = surface)
        assertFalse(erase(-1f, key))
        assertTrue(erase(.5f, 0))
        assertEquals(127, pixels(1).single())
        Core.cancelStroke()
        assertTrue(erase(.5f, key))
        assertFalse(erase(.5f, pattern(.5f)))
        assertEquals(159, pixels(1).single())
        Core.cancelStroke()
        assertFalse(erase(.5f, key))
        assertTrue(erase(.5f, 0))
        assertEquals(127, pixels(1).single())
    }
}
