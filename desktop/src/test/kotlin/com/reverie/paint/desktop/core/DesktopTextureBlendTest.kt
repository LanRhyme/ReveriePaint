// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopTextureBlendTest {
    @BeforeTest fun create() { assertTrue(Core.newDocument(1, 1, 0)) }
    @AfterTest fun close() = Core.closeDocument()

    // A single white dab supplies the exact destination alpha. Feed the tile byte
    // directly to the native compositor so image decoding cannot affect these vectors.
    private fun checkAlpha(mode: Int, dab: Int, tile: Int, strength: Float, soft: Boolean, expected: Int) {
        val sample = "mode=$mode dab=$dab tile=$tile strength=$strength soft=$soft"
        val key = Core.configureRasterSurface(
            1, 1, byteArrayOf(tile.toByte()), 1f, 0, 0, null, 1f, 1f, 0f, 0,
            textureMode = mode, textureSoft = soft, textureStrength = strength,
        )
        assertTrue(key > 0, sample)
        assertTrue(Core.beginStampStroke(
            .5f, .5f, 1f, -1, 1f, 1, 1, byteArrayOf(dab.toByte()), 1f, 0f, false, floatArrayOf(), key,
        ), sample)
        val pixel = IntArray(1)
        assertTrue(Core.render(pixel), sample)
        Core.cancelStroke()
        assertEquals(expected, pixel[0] ushr 24, sample)
    }

    private fun checkModes(
        modes: List<Int>, dab: Int, tile: Int, strength: Float, normal: List<Int>, soft: List<Int>,
    ) {
        assertEquals(modes.size, normal.size)
        assertEquals(modes.size, soft.size)
        for ((index, mode) in modes.withIndex()) {
            checkAlpha(mode, dab, tile, strength, false, normal[index])
            checkAlpha(mode, dab, tile, strength, true, soft[index])
        }
    }

    @Test fun fixedStrengthUsesTheKritaAlphaOperatorForEachTextureMode() {
        // Hand-calculated RGB8 alpha samples from the Android operators at dae49a3b.
        // Modes 2 and 3 change color and use separate operators.
        val modes = listOf(0, 1, 4, 5, 6, 7, 8, 9, 10, 11)
        checkModes(
            modes, dab = 200, tile = 101, strength = .75f,
            normal = listOf(59, 35, 101, 128, 248, 0, 251, 0, 0, 142),
            soft = listOf(110, 124, 140, 205, 255, 155, 255, 85, 241, 242),
        )
        checkModes(
            modes, dab = 150, tile = 207, strength = .6f,
            normal = listOf(73, 0, 90, 146, 255, 52, 255, 42, 255, 174),
            soft = listOf(133, 26, 150, 231, 255, 137, 255, 121, 213, 188),
        )
    }

    @Test fun heightAndLinearHeightUseDistinctScalesAndSoftnessRules() {
        val modes = listOf(12, 13, 14, 15)
        checkModes(
            modes, dab = 41, tile = 90, strength = .31f,
            normal = listOf(0, 0, 37, 82), soft = listOf(31, 52, 127, 137),
        )
        checkModes(
            modes, dab = 80, tile = 100, strength = .5f,
            normal = listOf(0, 17, 255, 255), soft = listOf(109, 127, 255, 255),
        )
        checkModes(
            modes, dab = 170, tile = 130, strength = 0f,
            normal = listOf(0, 0, 0, 0), soft = listOf(170, 170, 170, 170),
        )
        // At full strength the height divisor stays nonzero. Intermediate
        // heights can exceed 255 before the tile is subtracted.
        checkAlpha(12, 5, 200, 1f, false, 222)
        checkAlpha(13, 1, 20, 1f, false, 75)
        checkAlpha(14, 40, 200, 1f, false, 200)
        checkAlpha(15, 40, 200, 1f, true, 200)
    }

    @Test fun overlayDodgeBurnAndHardMixRespectTheirByteBoundaries() {
        checkAlpha(5, 127, 240, 1f, false, 240)
        checkAlpha(6, 1, 255, 0f, false, 0)
        checkAlpha(7, 255, 0, 1f, false, 255)
        checkAlpha(8, 0, 255, 1f, true, 0)
        for (soft in listOf(false, true)) {
            checkAlpha(10, 100, 155, 1f, soft, 0)
            checkAlpha(10, 100, 156, 1f, soft, 255)
        }
    }
}
