// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class AnimationExportOptionsTest {
    @Test fun validatesTheClosedSourceIntervalBeforeExpandingCycles() {
        val end = AnimationCycleModel.MAX_TIME
        val count = AnimationCycleModel.MAX_EXPOSURES
        val options = AnimationExportOptions()
        assertTrue(options.valid())
        assertTrue(options.copy(range = (end - count + 1)..end, scale = .1f, gifRepeatCount = -1).valid())
        assertTrue(options.copy(range = end..end, gifRepeatCount = 65535, webpQuality = 0).valid())
        for (invalid in listOf(0..count, 4..3, -1..2, end..(end + 1), 0..Int.MAX_VALUE)) {
            assertFalse(options.copy(range = invalid).valid())
        }
        for (scale in listOf(.09f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(options.copy(scale = scale).valid())
        }
        assertFalse(options.copy(webpQuality = -1).valid())
        assertFalse(options.copy(webpQuality = 101).valid())
        assertFalse(options.copy(gifRepeatCount = -2).valid())
        assertFalse(options.copy(gifRepeatCount = 65536).valid())
    }

    @Test fun dimensionsAndBackgroundUseTheSameRulesForBothVideoContainers() {
        val options = AnimationExportOptions(scale = .5f, transparentBg = true)
        for (format in listOf("mov", "MP4")) {
            assertEquals(48 to 32, options.dimensions(122, 84, format))
            assertEquals(3840 to 2160, options.dimensions(15360, 8640, format))
            assertFalse(options.backgroundPlan(format).hideBackgroundLayer)
        }
        assertEquals(1920 to 960, options.dimensions(8192, 4096, "GIF"))
        assertEquals(3840 to 1920, options.dimensions(8192, 4096, "webp"))
        assertEquals(150 to 90, options.dimensions(300, 180, "zip"))
        assertTrue(options.backgroundPlan("gif").gifTransparent)
        for (format in listOf("gif", "zip", "WEBP", "mov", "mp4")) {
            val fill = options.copy(backgroundColor = 0x123456).backgroundPlan(format)
            assertEquals(0xff123456.toInt(), fill.fillColor)
            assertFalse(fill.gifTransparent)
            assertTrue(fill.hideBackgroundLayer)
        }
    }

    @Test fun preservesAndroidMappingForOpaqueAndTransparentGradientsWithAndWithoutDithering() {
        val pixels = IntArray(96 * 39) { i ->
            val alpha = when (i % 11) { 0 -> 0; 1 -> 127; 2 -> 128; else -> 255 }
            (alpha shl 24) or ((i * 0x00470991) and 0x00ffffff)
        }
        val source = pixels.copyOf()
        for (alpha in listOf(false, true)) for (dither in listOf(false, true)) {
            val frame = assertNotNull(AnimationGifPalette.quantize(pixels, 96, 39, alpha, dither))
            assertContentEquals(source, pixels)
            assertEquals(768, frame.palette.size)
            assertEquals(pixels.size, frame.indices.size)
            // Captured from the original Android NeuQuant and Floyd–Steinberg implementation.
            assertEquals(if (alpha) 2036788204 else -1726581412, frame.palette.contentHashCode())
            val expected = when {
                alpha && dither -> -2088137773
                alpha -> 1744935929
                dither -> -1594083227
                else -> 1754047831
            }
            assertEquals(expected, frame.indices.contentHashCode())
            if (alpha) for (i in pixels.indices) {
                assertEquals((pixels[i] ushr 24) < 128, frame.indices[i] == 0.toByte())
            }
        }
    }

    @Test fun cancelledPaletteOrPixelMappingReturnsNoPartialFrame() {
        val pixels = IntArray(256 * 256)
        for (dither in listOf(false, true)) {
            for (stage in listOf(1, 13)) {
                var calls = 0
                assertNull(AnimationGifPalette.quantize(pixels, 256, 256, true, dither) { ++calls >= stage })
            }
        }
        assertFailsWith<IllegalArgumentException> {
            AnimationGifPalette.quantize(pixels, Int.MAX_VALUE, Int.MAX_VALUE, false, true)
        }
    }
}
