/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.reverie.paint.model.ThemeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonetThemeTest {
    @Test
    fun `custom accents preserve exact RGB even when they match a preset seed`() {
        val blue = Color(0xFF004CFF)
        val preset = Color(0xFF879ED1)
        for (dark in listOf(true, false)) {
            assertEquals(blue, resolveAccent(blue, dark, custom = true))
            assertEquals(preset, resolveAccent(preset, dark, custom = true))
            assertEquals(monetPrimary(preset, dark), resolveAccent(preset, dark, custom = false))
            assertNotEquals(preset, resolveAccent(preset, dark, custom = false))
            assertEquals(Color.Red, resolveAccent(blue, dark, custom = true, wallpaperPrimary = Color.Red))
            assertEquals(Color.Red, resolveAccent(preset, dark, custom = false, wallpaperPrimary = Color.Red))
        }
    }

    @Test
    fun `custom colors keep readable text without changing the accent`() {
        val samples = listOf(
            Color.Blue, Color(0xFF3366FF), Color(0xFF0066FF), Color.Red, Color(0xFF777777), Color.Black, Color.White,
        )
        for (manual in samples) {
            for (dark in listOf(false, true)) {
                val colors = buildThemeColors(dark, resolveAccent(manual, dark, custom = true))
                assertEquals(manual, colors.accent)
                val a = colors.accent.luminance()
                val b = colors.onAccent.luminance()
                assertTrue("foreground over $manual", (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 4.5f)
            }
        }
    }

    @Test
    fun `Monet maps seeds to stable light and dark primary tones`() {
        val seeds = PresetAccentSwatches.map { Color(it.drop(1).toInt(16) or 0xFF000000.toInt()) } +
            listOf(Color.Red, Color.Green, Color.Blue, Color.Yellow, Color(0xFF102038), Color(0xFFFFF0EA))
        for (seed in seeds) {
            val dark = monetPrimary(seed, isDark = true)
            val light = monetPrimary(seed, isDark = false)
            assertTrue("Dark primary for $seed", dark.luminance() in 0.54f..0.59f)
            assertTrue("Light primary for $seed", light.luminance() in 0.10f..0.13f)
            assertEquals(dark, monetPrimary(seed, isDark = true))
        }
        assertNotEquals(monetPrimary(Color(0xFF879ED1), false), monetPrimary(Color(0xFF91C6FF), false))
    }

    @Test
    fun `neutral seeds do not acquire an arbitrary wallpaper hue`() {
        for (seed in listOf(Color.Black, Color.Gray, Color.White)) {
            for (dark in listOf(true, false)) {
                val primary = monetPrimary(seed, dark)
                val theme = buildThemeColors(dark, primary, style = ThemeStyle.MORANDI_TINTED)
                for (color in listOf(theme.accent, theme.bg, theme.panel, theme.panelHi, theme.canvasBg)) {
                    assertEquals(color.red, color.green, 0.005f)
                    assertEquals(color.green, color.blue, 0.005f)
                }
            }
        }
    }

    @Test
    fun `styles and contrast keep the resolved primary and readable foreground`() {
        val styles = listOf(
            ThemeStyle.MORANDI_TINTED, ThemeStyle.NEUTRAL_STUDIO, ThemeStyle.WARM_EARTHY, ThemeStyle.VIBRANT_GLOW,
        )
        for (dark in listOf(true, false)) {
            for (seed in listOf(Color.Cyan, Color.Magenta, Color.Yellow, Color.Gray)) {
                val primary = monetPrimary(seed, dark)
                for (style in styles) {
                    for (contrast in listOf("SOFT", "STANDARD", "HIGH")) {
                        val colors = buildThemeColors(dark, primary, contrast, style)
                        assertEquals(primary, colors.accent)
                        val a = colors.accent.luminance()
                        val b = colors.onAccent.luminance()
                        assertTrue((maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 4.5f)
                    }
                }
            }
        }
    }
}
