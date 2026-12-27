// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.MAX_CORNER_SCALE
import com.reverie.paint.model.MIN_CORNER_SCALE
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.CanvasDisplay
import com.reverie.paint.studio.home.StudioAppearance
import java.util.Properties

internal fun Properties.restoreAppearance(target: StudioAppearance) {
    fun scale(key: String) = getProperty(key)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
    target.followSystem = getProperty("theme_follow_system").toBoolean()
    target.customAccent = getProperty("custom_accent").toBoolean()
    val defaults = CanvasDisplay()
    target.canvasDisplay = CanvasDisplay(
        fitToEdges = getProperty("fit_canvas_to_edges").toBoolean(),
        grid = getProperty("canvas_grid_enabled")?.toBooleanStrictOrNull() ?: defaults.grid,
        opacity = getProperty("canvas_grid_opacity")?.toFloatOrNull()
            ?.takeIf { it in CanvasDisplay.opacityRange } ?: defaults.opacity,
        sizeDp = getProperty("canvas_grid_size_dp")?.toIntOrNull()
            ?.takeIf { it in CanvasDisplay.cellRange } ?: defaults.sizeDp,
    )
    target.canvasBackground = getProperty("canvas_background")?.toIntOrNull()?.let { Color(it).copy(alpha = 1f) }
    target.palette = when (val palette = getProperty("theme_style")) {
        ThemeStyle.NEUTRAL_STUDIO, ThemeStyle.WARM_EARTHY, ThemeStyle.VIBRANT_GLOW -> palette
        else -> ThemeStyle.MORANDI_TINTED
    }
    target.contrast = when (val contrast = getProperty("theme_contrast")) {
        "SOFT", "HIGH" -> contrast
        else -> "STANDARD"
    }
    target.speed = UiAnimationSpeed.fromId(getProperty("animation_speed"))
    target.uiScale = AppScaleConfig.sanitizeUiScale(scale("app_ui_scale"))
    target.fontScale = AppScaleConfig.sanitizeFontScale(scale("app_font_scale"))
    target.cornerScale = scale("corner_scale").coerceIn(MIN_CORNER_SCALE, MAX_CORNER_SCALE)
}

internal fun Properties.storeAppearance(source: StudioAppearance) {
    setProperty("theme_follow_system", source.followSystem.toString())
    setProperty("custom_accent", source.customAccent.toString())
    with(source.canvasDisplay) {
        setProperty("fit_canvas_to_edges", fitToEdges.toString())
        setProperty("canvas_grid_enabled", grid.toString())
        setProperty("canvas_grid_opacity", opacity.toString())
        setProperty("canvas_grid_size_dp", sizeDp.toString())
    }
    source.canvasBackground?.let { setProperty("canvas_background", it.toArgb().toString()) }
    setProperty("theme_style", source.palette)
    setProperty("theme_contrast", source.contrast)
    setProperty("animation_speed", source.speed.id)
    setProperty("app_ui_scale", source.uiScale.toString())
    setProperty("app_font_scale", source.fontScale.toString())
    setProperty("corner_scale", source.cornerScale.toString())
}
