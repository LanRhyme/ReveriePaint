// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.HomeShaderPreset
import kotlin.test.*

class HomeAtmosphereTest {
    @Test fun renderTargetKeepsAspectRatioAndLimitsWorkEvenForLargeScreens() {
        fun frame(lowPower: Boolean = false, preset: HomeShaderPreset = HomeShaderPreset.WATERCOLOR_AURORA) =
            HomeShaderFrame(preset, { 1f }, Color.Black, 1f, Color.Blue, true, lowPower)
        assertEquals(IntSize(1, 1), frame().resolution(0f, 0f))
        assertEquals(IntSize(400, 300), frame().resolution(1200f, 900f))
        assertEquals(IntSize(576, 324), frame().resolution(3840f, 2160f))
        assertEquals(IntSize(252, 448), frame(lowPower = true).resolution(2160f, 3840f))
        assertEquals(IntSize(768, 432), frame(preset = HomeShaderPreset.SILK_VEIL).resolution(3840f, 2160f))
    }

    @Test fun emptyTransparentAndMonochromeImagesKeepTheThemeColor() {
        val fallback = Color.Green
        assertEquals(fallback, artworkAtmosphereTint(0, 1, fallback, false) { _, _ -> fail("Missing preview") })
        for (argb in listOf(0x00cc5500, 0xff888888.toInt(), 0xff110000.toInt(), 0xffffffff.toInt())) {
            assertEquals(fallback, artworkAtmosphereTint(48, 48, fallback, true) { _, _ -> argb })
        }
    }

    @Test fun dominantColorIsBoundedForDarkAndLightThemes() {
        fun sample(dark: Boolean) = artworkAtmosphereTint(1200, 800, Color.Blue, dark) { x, y ->
            assertTrue(x in 0 until 1200 && y in 0 until 800)
            if (x < 900) 0xffee3311.toInt() else 0xff0012cc.toInt()
        }
        val dark = sample(true)
        val light = sample(false)
        assertTrue(dark.red > dark.blue && light.red > light.blue)
        assertTrue(dark.red in 0.77f..0.79f)
        assertTrue(light.red in 0.87f..0.89f)
    }
}
