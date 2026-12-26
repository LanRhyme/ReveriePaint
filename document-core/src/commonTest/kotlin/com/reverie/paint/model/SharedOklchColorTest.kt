// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class SharedOklchColorTest {
    @Test fun preservesPackedColorsAndAlwaysFormatsSixUppercaseHexDigits() {
        for (hex in listOf("000000", "000001", "00a1b2", "ff0000", "00ff00", "0000ff", "ffffff", "804bbb")) {
            val rgb = hex.toInt(16)
            val sample = OklchColor.fromHex("#$hex")
            assertEquals(OklchColor.fromRgbInt(rgb), sample)
            assertEquals(rgb or 0xFF000000.toInt(), sample.toRgbInt())
            assertEquals("#" + hex.uppercase(), sample.toHex())
        }
    }

    @Test fun clippingOnlyReducesChromaAtEachGamutBoundary() {
        for (hue in 0..360 step 15) {
            for (lightness in listOf(0f, .05f, .25f, .5f, .75f, .95f, 1f)) {
                val requested = OklchColor(lightness, OklchColor.MAX_CHROMA, hue.toFloat())
                val result = requested.clipToGamut()
                assertEquals(requested.l, result.l)
                assertEquals(requested.h, result.h)
                assertTrue(result.isInGamut(), result.toString())
                assertFalse(result.copy(c = result.c + .002f).isInGamut(), result.toString())
                assertEquals(result.toRgbInt(clip = false), requested.toRgbInt())
                if (lightness == 0f || lightness == 1f) assertEquals(0f, result.c)
                val inside = result.copy(c = result.c / 2f)
                assertEquals(inside, inside.clipToGamut())
            }
        }
    }

    @Test fun wheelSamplingInterpolatesAcrossTheHueSeam() {
        val lut = OklchColor.computeMaxChromaLUT(.52f, 36)
        val expected = (lut.last() + lut.first()) * .5f
        for (hue in listOf(-5f, 355f, 715f)) {
            assertEquals(expected, OklchColor.sampleMaxChromaFromLUT(lut, hue), .00001f)
        }
        assertEquals(0f, OklchColor.sampleMaxChromaFromLUT(floatArrayOf(), -1f))
        for (l in listOf(0f, 1f)) {
            assertTrue(OklchColor.computeMaxChromaLUT(l).all { it == 0f })
        }
    }
}
