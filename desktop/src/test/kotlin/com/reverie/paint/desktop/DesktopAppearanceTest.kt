// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.CanvasGestureOptions
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.sharedRevoStyle
import java.nio.file.Files
import kotlin.test.*
import top.reverienook.revo.ui.RevoContrast
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoPalette

class DesktopAppearanceTest {
    @Test
    fun allSevenCursorStylesRoundTripAndInvalidValuesUseCircleCrosshair() {
        val properties = java.util.Properties()
        val original = StudioState().appearance
        val restored = StudioState().appearance
        for (style in 0..6) {
            original.cursor = original.cursor.copy(style = style)
            properties.storeAppearance(original)
            assertEquals(style.toString(), properties.getProperty("cursor_style_mode"))
            properties.restoreAppearance(restored)
            assertEquals(original.cursor, restored.cursor)
        }
        for (invalid in listOf("-1", "7", "outline")) {
            properties.setProperty("cursor_style_mode", invalid)
            restored.cursor = restored.cursor.copy(style = 6)
            properties.restoreAppearance(restored)
            assertEquals(5, restored.cursor.style, invalid)
        }
    }

    @Test
    fun sharedThemeAndCustomCanvasSettingsSurviveRestart() {
        val root = Files.createTempDirectory("reverie-appearance-").toFile()
        try {
            val preferences = DesktopPreferences(root)
            val original = StudioState().apply {
                accent = Color(0xff2581cd)
                dark = false
                appearance.apply {
                    customAccent = true
                    canvasOpenWaveEnabled = false
                    magnificationInterpolation = true
                    pixelGridEnabled = false
                    autoHidePanelsOnStroke = false
                    colorWheelCompareEnabled = false
                    gestures = CanvasGestureOptions(45, false, 19f)
                    followSystem = true
                    canvasBackground = Color(0xff222222)
                    canvasDisplay = canvasDisplay.copy(fitToEdges = true, grid = false, opacity = .4f, sizeDp = 37)
                    palette = ThemeStyle.WARM_EARTHY
                    contrast = "HIGH"
                    speed = UiAnimationSpeed.OFF
                    cornerScale = 0.7f
                    uiScale = 1.2f
                    fontScale = 0.9f
                }
            }
            preferences.save(original)
            val restored = StudioState().also(preferences::restore)
            val options = restored.appearance
            assertFalse(restored.dark)
            assertTrue(options.followSystem)
            assertEquals(original.appearance.gestures, options.gestures)
            assertTrue(options.magnificationInterpolation)
            assertFalse(options.pixelGridEnabled)
            assertFalse(options.autoHidePanelsOnStroke)
            assertFalse(options.colorWheelCompareEnabled)
            assertTrue(options.customAccent)
            assertFalse(options.canvasOpenWaveEnabled)
            assertEquals(original.accent, restored.accent)
            assertEquals(original.appearance.canvasBackground, options.canvasBackground)
            assertEquals(original.appearance.canvasDisplay, options.canvasDisplay)
            assertEquals(1.2f, options.uiScale, .0001f)
            assertEquals(.9f, options.fontScale, .0001f)
            assertEquals(.7f, options.cornerScale)
            val style = sharedRevoStyle(
                restored.dark, restored.accent, 18.dp * options.cornerScale,
                options.palette, options.contrast, options.speed, blurEnabled = false,
            )
            assertEquals(RevoContrast.High, style.contrast)
            assertEquals(RevoPalette.Earth, style.palette)
            assertEquals(RevoMotion.Off, style.motion)
            assertEquals(restored.accent, style.primary)
            assertEquals(18.dp * options.cornerScale, style.corners.card)
            options.canvasBackground = null
            preferences.save(restored)
            assertNull(StudioState().also(preferences::restore).appearance.canvasBackground)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun invalidScaleAndPalettePreferencesDoNotBreakLayout() {
        val options = StudioState().appearance
        java.util.Properties().apply {
            setProperty("theme_style", "unknown")
            setProperty("theme_contrast", "unknown")
            setProperty("app_ui_scale", "-100")
            setProperty("app_font_scale", "NaN")
            setProperty("corner_scale", "Infinity")
            setProperty("canvas_background", "NaN")
            setProperty("animation_speed", "unknown")
            setProperty("mag_interpolation", "unknown")
            setProperty("pixel_grid", "unknown")
            setProperty("auto_hide_panels_on_stroke", "unknown")
            setProperty("canvas_rotation_snap", "NaN")
            setProperty("canvas_rotation", "unknown")
            setProperty("wheel_zoom_percent", "unknown")
            setProperty("color_wheel_compare", "unknown")
            setProperty("canvas_open_wave_enabled", "not-a-boolean")
        }.restoreAppearance(options)
        assertEquals(ThemeStyle.MORANDI_TINTED, options.palette)
        assertEquals("STANDARD", options.contrast)
        assertEquals(UiAnimationSpeed.NORMAL, options.speed)
        assertTrue(options.canvasOpenWaveEnabled)
        assertEquals(AppScaleConfig.UI_MIN, options.uiScale)
        assertEquals(1f, options.fontScale)
        assertEquals(1f, options.cornerScale)
        assertNull(options.canvasBackground)
        assertFalse(options.followSystem)
        assertEquals(CanvasGestureOptions(), options.gestures)
        assertFalse(options.magnificationInterpolation)
        assertTrue(options.pixelGridEnabled)
        assertTrue(options.autoHidePanelsOnStroke)
        assertTrue(options.colorWheelCompareEnabled)
    }
}
