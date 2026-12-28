// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopTextureColorTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun pattern(
        mode: Int, tile: ByteArray = byteArrayOf(0, -128, -1), alpha: ByteArray? = null,
        strength: Float = 1f, minimum: Float = -1f, background: Int = blue,
    ) = Core.configureRasterSurface(
        tile.size, 1, tile, 1f, 0, 0, null, 1f, 1f, 0f, 0,
        textureMinimum = minimum, textureMode = mode, textureStrength = strength,
        patternAlpha = alpha, textureBackground = background,
    )

    private fun pixels(width: Int = 3) = IntArray(width).also { assertTrue(Core.render(it)) }.toList()

    private fun tap(key: Long, ink: Int = red): List<Int> {
        assertTrue(key > 0)
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, ink, 8f, Core.ROUND, surface = key))
        return pixels().also { Core.cancelStroke() }
    }

    @Test fun lightnessPreservesHueAndClipsToThePatternAlpha() {
        assertTrue(Core.newDocument(3, 1, 0))
        val gray = 0xff808080.toInt()
        assertEquals(listOf(0xff000000.toInt(), 0xffff0101.toInt(), -1), tap(pattern(2)))
        assertEquals(List(3) { gray }, tap(pattern(2, strength = 0f), gray))
        val key = pattern(2, alpha = byteArrayOf(0, -1, -128))
        assertEquals(listOf(0, 0xffff0101.toInt(), 0x80ffffff.toInt()), tap(key))
    }

    @Test fun gradientUsesBothColorsAndPremultipliedWeightsWithoutMultiplyingOpacityTwice() {
        assertTrue(Core.newDocument(3, 1, 0))
        val purple = 0xff7f0080.toInt()
        assertEquals(listOf(red, purple, blue), tap(pattern(3)))
        assertEquals(List(3) { red }, tap(pattern(3, strength = 0f)))
        assertEquals(purple, tap(pattern(3, strength = .5f)).last())
        assertEquals(listOf(red, 0x807f0080.toInt(), 0), tap(pattern(3, alpha = byteArrayOf(-1, -128, 0))))
        assertEquals(listOf(red, 0x7fff0000, 0), tap(pattern(3, background = 0)))
        assertEquals(0x800000ff.toInt(), tap(pattern(3), 0x80ff0000.toInt()).last())
        assertEquals(0x7fff0000, tap(pattern(3, alpha = byteArrayOf(-1, -1, 0), strength = .5f)).last())
    }

    @Test fun colorDepthFollowsPressureAcrossScratchPreviewCommitAndUndo() {
        val width = 9
        assertTrue(Core.newDocument(width, 1, 0))
        val key = pattern(3, byteArrayOf(-1), minimum = 0f)
        val line = floatArrayOf(.5f, .5f, .25f, 8.5f, .5f, 1f)
        val scratch = ByteArray(width * 4)
        fun trial(op: Int, count: Int) = Core.processScratchpad(
            op, width, 1, line, count, Core.ROUND, red, 6f, 1f, 0f, 1f, 0, 1f, 1f, scratch, surface = key,
        )
        assertEquals(2, trial(Core.SCRATCH_BEGIN, 2))
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        assertFalse(Core.info().canUndo)
        assertTrue(Core.beginStroke(.5f, .5f, .25f, red, 6f, Core.ROUND, surface = key))
        assertTrue(Core.moveStroke(line, 2))
        val preview = pixels(width)
        assertEquals(0x80bf0040.toInt(), preview.first())
        assertEquals(blue, preview.last())
        assertTrue(preview.zipWithNext().all { (a, b) -> (a and 255) < (b and 255) })
        for ((i, color) in preview.withIndex()) {
            val alpha = color ushr 24
            assertEquals(alpha, scratch[i * 4 + 3].toInt() and 255)
            for (channel in 0..2) {
                // DesktopScratchpad installs premultiplied BGRA_8888.
                val value = color ushr (channel * 8) and 255
                assertEquals((value * alpha + 127) / 255, scratch[i * 4 + channel].toInt() and 255)
            }
        }
        assertTrue(Core.endStroke())
        assertEquals(preview, pixels(width))
        assertTrue(Core.undo())
        assertEquals(List(width) { 0 }, pixels(width))
        assertTrue(Core.redo())
        assertEquals(preview, pixels(width))
        assertEquals(0, trial(Core.SCRATCH_UNDO, 0))
    }

    @Test fun invalidPatternMetadataCannotReplaceTheLiveGradient() {
        assertTrue(Core.newDocument(3, 1, 0))
        val key = pattern(3)
        for (bad in listOf(-1, 16)) assertEquals(0L, pattern(bad))
        for (bad in listOf(Float.NaN, -1f, 1.01f)) assertEquals(0L, pattern(0, strength = bad))
        assertEquals(0L, pattern(3, alpha = byteArrayOf(1)))
        assertEquals(blue, tap(key).last())
    }

    @Test fun pressureHeightCanExceedTheUntexturedStampCap() {
        assertTrue(Core.newDocument(1, 1, 0))
        val key = pattern(12, byteArrayOf(-56), minimum = 1f)
        assertTrue(Core.beginStampStroke(
            .5f, .5f, 1f, red, 1f, 1, 1, byteArrayOf(5), 1f, 0f, false, floatArrayOf(), key,
        ))
        assertEquals(222, pixels(1).single() ushr 24)
        assertTrue(Core.endStroke())
    }
}
