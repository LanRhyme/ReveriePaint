/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.reverienook.revo.ui.RevoColors
import top.reverienook.revo.ui.RevoContrast
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoPalette

class PaintRevoThemeTest {
    @Test
    fun `resolved primary and scaled corners are passed through exactly once`() {
        for (dark in listOf(false, true)) {
            val primary = monetPrimary(Color(0xFF965DAC), dark)
            for (scale in listOf(0f, 0.5f, 1f, 1.6f)) {
                val corners = AppCorners(scale)
                val style = paintRevoStyle(
                    dark, primary, corners.card, ThemeStyle.MORANDI_TINTED, "STANDARD", UiAnimationSpeed.NORMAL, true,
                )
                assertEquals(dark, style.dark)
                assertEquals(primary, style.primary)
                assertFalse(style.followWallpaper)
                assertEquals(corners.card, style.corners.card)
                assertEquals(corners.md, style.corners.md)
                assertEquals(PaintCornerShape(corners.md), corners.shape(12.dp))
                assertEquals(corners.shape(10.dp), style.corners.paintShape(10.dp))
                assertEquals(PaintCornerShape(0.dp, corners.lg, corners.lg, 0.dp),
                    PaintCornerShape(topEnd = corners.lg, bottomEnd = corners.lg))
                assertTrue(style.blurEnabled)
            }
        }
    }

    @Test
    fun `saved style and contrast names map to RevoUI including unknown values`() {
        val styles = mapOf(
            ThemeStyle.MORANDI_TINTED to RevoPalette.Morandi,
            ThemeStyle.NEUTRAL_STUDIO to RevoPalette.Neutral,
            ThemeStyle.VIBRANT_GLOW to RevoPalette.Glow,
            "unknown" to RevoPalette.Morandi,
        )
        val contrasts = mapOf(
            "SOFT" to RevoContrast.Soft,
            "STANDARD" to RevoContrast.Standard,
            "HIGH" to RevoContrast.High,
            "" to RevoContrast.Standard,
        )
        for (dark in listOf(false, true)) {
            val cards = if (dark) RevoPalette.Neutral else RevoPalette.Glow
            for ((name, palette) in styles + (ThemeStyle.ONE_UI to cards)) {
                for ((level, contrast) in contrasts) {
                    val style = paintRevoStyle(dark, Color.Blue, 18.dp, name, level, UiAnimationSpeed.NORMAL, false)
                    assertEquals(palette, style.palette)
                    assertEquals(contrast, style.contrast)
                }
            }
        }
    }

    @Test
    fun `layered cards use the app palette while RevoUI keeps its accent colors`() {
        val base = RevoColors(
            bg = Color.Gray, panel = Color.DarkGray, panelHi = Color.LightGray,
            text = Color.White, subText = Color.Gray, icon = Color.Gray, border = Color.Transparent,
            accent = Color.Cyan, accentHi = Color.Blue, onAccent = Color.Black, scrim = Color.Black,
        )
        for (dark in listOf(false, true)) {
            for (contrast in listOf("SOFT", "STANDARD", "HIGH")) {
                val app = buildThemeColors(dark, base.accent, contrast, ThemeStyle.ONE_UI)
                val resolved = base.withPaintSurfaces(app)
                assertEquals(app.bg, resolved.bg)
                assertEquals(app.panel, resolved.panel)
                assertEquals(app.panelHi, resolved.panelHi)
                assertEquals(app.text, resolved.text)
                assertEquals(app.subText, resolved.subText)
                assertEquals(base.accent, resolved.accent)
                assertEquals(base.accentHi, resolved.accentHi)
                assertEquals(base.onAccent, resolved.onAccent)
                val neutral = buildThemeColors(dark, base.accent, contrast, ThemeStyle.NEUTRAL_STUDIO)
                assertSame(base, base.withPaintSurfaces(neutral))
            }
        }
    }

    @Test
    fun `disabling blur and motion stays independent`() {
        for ((speed, motion) in listOf(
            UiAnimationSpeed.NORMAL to RevoMotion.Smooth,
            UiAnimationSpeed.FAST to RevoMotion.Fast,
            UiAnimationSpeed.OFF to RevoMotion.Off,
        )) {
            for (blur in listOf(false, true)) {
                val style = paintRevoStyle(true, Color.Red, 18.dp, ThemeStyle.ONE_UI, "HIGH", speed, blur)
                assertEquals(motion, style.motion)
                assertEquals(blur, style.blurEnabled)
            }
        }
    }
}
