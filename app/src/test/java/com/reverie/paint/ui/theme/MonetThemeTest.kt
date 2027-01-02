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
    fun `switching to layered keeps preset custom and wallpaper accents unchanged`() {
        for (dark in listOf(false, true)) {
            for (hex in PresetAccentSwatches) {
                val seed = Color(hex.drop(1).toInt(16) or 0xFF000000.toInt())
                val accents = listOf(
                    resolveAccent(seed, dark, custom = false),
                    resolveAccent(seed, dark, custom = true),
                    resolveAccent(seed, dark, custom = false, wallpaperPrimary = Color.Green),
                )
                for (accent in accents) {
                    val before = buildThemeColors(dark, accent, style = ThemeStyle.MORANDI_TINTED)
                    val after = buildThemeColors(dark, accent, style = ThemeStyle.ONE_UI)
                    assertEquals(before.accent, after.accent)
                    assertEquals(before.accentHi, after.accentHi)
                    assertEquals(before.onAccent, after.onAccent)
                }
            }
        }
    }

    @Test
    fun `layered style keeps cards distinct and readable without tinting the canvas`() {
        fun ratio(first: Color, second: Color): Float {
            val a = first.luminance()
            val b = second.luminance()
            return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        }

        for (dark in listOf(false, true)) {
            var previousContrast = 0f
            for (level in listOf("SOFT", "STANDARD", "HIGH")) {
                val colors = buildThemeColors(dark, Color.Red, level, ThemeStyle.ONE_UI)
                val other = buildThemeColors(dark, Color.Blue, level, ThemeStyle.ONE_UI)
                assertEquals(colors.bg, other.bg)
                assertEquals(colors.panel, other.panel)
                assertEquals(colors.panelHi, other.panelHi)
                assertEquals(colors.canvasBg, other.canvasBg)
                assertEquals(colors.canvasBg.red, colors.canvasBg.green, 0f)
                assertEquals(colors.canvasBg.red, colors.canvasBg.blue, 0f)
                assertTrue(colors.panel.luminance() > colors.bg.luminance())
                if (dark) {
                    if (level == "STANDARD") {
                        assertEquals(Color(0xFF010102), colors.bg)
                        assertEquals(Color(0xFF181818), colors.panel)
                    }
                    assertTrue(colors.panelHi.luminance() > colors.panel.luminance())
                } else {
                    if (level == "STANDARD") assertEquals(Color.White, colors.panel)
                    assertTrue(colors.panelHi.luminance() < colors.panel.luminance())
                }
                for (surface in listOf(colors.bg, colors.panel, colors.panelHi)) {
                    assertTrue(ratio(colors.text, surface) >= 4.5f)
                    assertTrue(ratio(colors.subText, surface) >= 4.5f)
                }
                val currentContrast = ratio(colors.text, colors.panel)
                assertTrue(currentContrast > previousContrast)
                previousContrast = currentContrast
            }
        }
    }

    @Test
    fun `styles and contrast keep the resolved primary and readable foreground`() {
        val styles = listOf(
            ThemeStyle.MORANDI_TINTED, ThemeStyle.NEUTRAL_STUDIO, ThemeStyle.ONE_UI, ThemeStyle.VIBRANT_GLOW,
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
