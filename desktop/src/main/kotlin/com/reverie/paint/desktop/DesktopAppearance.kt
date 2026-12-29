// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.MAX_CORNER_SCALE
import com.reverie.paint.model.MIN_CORNER_SCALE
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.CanvasGestureOptions
import com.reverie.paint.studio.SelectionStripe
import com.reverie.paint.studio.home.CanvasDisplay
import com.reverie.paint.studio.home.CursorPreferences
import com.reverie.paint.studio.home.PaintingPanelDisplay
import com.reverie.paint.studio.home.StudioAppearance
import com.reverie.paint.studio.home.WallpaperDisplay
import java.util.Properties

internal val desktopCursorStyles = 0..6

internal fun Properties.restoreAppearance(target: StudioAppearance) {
    fun scale(key: String) = getProperty(key)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
    fun opacity(key: String, default: Float) = getProperty(key)?.toFloatOrNull()?.takeIf { it in .2f..1f } ?: default
    fun bounded(key: String, range: ClosedFloatingPointRange<Float>, default: Float) =
        getProperty(key)?.toFloatOrNull()?.takeIf { it in range } ?: default
    target.blurBackground = getProperty("blur_background")?.toBooleanStrictOrNull() ?: true
    target.canvasOpenWaveEnabled = getProperty("canvas_open_wave_enabled")?.toBooleanStrictOrNull() ?: true
    target.homeShaderEnabled = getProperty("home_shader_enabled")?.toBooleanStrictOrNull() ?: true
    target.homeShaderUserForced = target.homeShaderEnabled && getProperty("home_shader_user_forced") == "true"
    target.homeShaderPreset = HomeShaderPreset.fromKey(getProperty("home_shader_preset"))
    target.homeShaderFollowArtwork = getProperty("home_shader_follow_artwork") == "true"
    val wallpaper = WallpaperDisplay()
    target.wallpaper = WallpaperDisplay(
        opacity = bounded("home_custom_bg_opacity", WallpaperDisplay.opacityRange, wallpaper.opacity),
        blurDp = bounded("home_custom_bg_blur", WallpaperDisplay.blurRange, wallpaper.blurDp),
        scaleMode = if (getProperty("home_custom_bg_scale") == "FIT") "FIT" else "CROP",
        maskAlpha = bounded("home_custom_bg_mask", WallpaperDisplay.maskRange, wallpaper.maskAlpha),
    )
    target.selectionMaskOpacity = getProperty("selection_mask_opacity")?.toFloatOrNull()
        ?.takeIf { it in 0.1f..0.9f } ?: SelectionStripe.DEFAULT_OPACITY
    target.cursor = CursorPreferences(
        brushMode = getProperty("brush_cursor_mode")?.toIntOrNull()?.takeIf { it in 0..3 } ?: 3,
        eraserMode = getProperty("eraser_cursor_mode")?.toIntOrNull()?.takeIf { it in 0..3 } ?: 3,
        style = getProperty("cursor_style_mode")?.toIntOrNull()?.takeIf { it in desktopCursorStyles } ?: 5,
        reflectSize = getProperty("cursor_outline_reflects_actual_size")?.toBooleanStrictOrNull() ?: true,
    )
    target.panels = PaintingPanelDisplay(
        mainOpacity = opacity("ui_opacity", 1f),
        floatingOpacity = opacity("popup_panel_opacity", .95f),
        scale = scale("painting_ui_scale").coerceIn(.75f, 1.35f),
        sliderHeight = getProperty("quick_slider_height_dp")?.toIntOrNull()?.coerceIn(100, 260) ?: 175,
        sliderStyle = QuickSliderStyle.fromId(getProperty("quick_slider_style")),
    )
    target.layerHeight = getProperty("layer_row_height_dp")?.toIntOrNull()?.takeIf { it in listOf(44, 52, 64) } ?: 52
    target.followSystem = getProperty("theme_follow_system").toBoolean()
    target.customAccent = getProperty("custom_accent").toBoolean()
    val defaults = CanvasDisplay()
    target.magnificationInterpolation = getProperty("mag_interpolation")?.toBooleanStrictOrNull() ?: false
    target.pixelGridEnabled = getProperty("pixel_grid")?.toBooleanStrictOrNull() ?: true
    target.autoHidePanelsOnStroke = getProperty("auto_hide_panels_on_stroke")?.toBooleanStrictOrNull() ?: true
    target.colorWheelCompareEnabled = getProperty("color_wheel_compare")?.toBooleanStrictOrNull() ?: true
    val gestures = CanvasGestureOptions()
    target.gestures = CanvasGestureOptions(
        wheelPercent = getProperty("wheel_zoom_percent")?.toIntOrNull()
            ?.coerceIn(CanvasGestureOptions.wheelRange) ?: gestures.wheelPercent,
        rotation = getProperty("canvas_rotation")?.toBooleanStrictOrNull() ?: gestures.rotation,
        snapDegrees = getProperty("canvas_rotation_snap")?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?.coerceIn(CanvasGestureOptions.snapRange) ?: gestures.snapDegrees,
    )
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
    setProperty("blur_background", source.blurBackground.toString())
    setProperty("canvas_open_wave_enabled", source.canvasOpenWaveEnabled.toString())
    setProperty("home_shader_enabled", source.homeShaderEnabled.toString())
    setProperty("home_shader_user_forced", source.homeShaderUserForced.toString())
    setProperty("home_shader_preset", source.homeShaderPreset.key)
    setProperty("home_shader_follow_artwork", source.homeShaderFollowArtwork.toString())
    with(source.wallpaper) {
        setProperty("home_custom_bg_opacity", opacity.toString())
        setProperty("home_custom_bg_blur", blurDp.toString())
        setProperty("home_custom_bg_scale", scaleMode)
        setProperty("home_custom_bg_mask", maskAlpha.toString())
    }
    setProperty("selection_mask_opacity", source.selectionMaskOpacity.toString())
    with(source.cursor) {
        setProperty("brush_cursor_mode", brushMode.toString())
        setProperty("eraser_cursor_mode", eraserMode.toString())
        setProperty("cursor_style_mode", style.toString())
        setProperty("cursor_outline_reflects_actual_size", reflectSize.toString())
    }
    with(source.panels) {
        setProperty("ui_opacity", mainOpacity.toString())
        setProperty("popup_panel_opacity", floatingOpacity.toString())
        setProperty("painting_ui_scale", scale.toString())
        setProperty("quick_slider_height_dp", sliderHeight.toString())
        setProperty("quick_slider_style", sliderStyle.id)
    }
    setProperty("layer_row_height_dp", source.layerHeight.toString())
    setProperty("theme_follow_system", source.followSystem.toString())
    setProperty("custom_accent", source.customAccent.toString())
    setProperty("mag_interpolation", source.magnificationInterpolation.toString())
    setProperty("pixel_grid", source.pixelGridEnabled.toString())
    setProperty("auto_hide_panels_on_stroke", source.autoHidePanelsOnStroke.toString())
    setProperty("color_wheel_compare", source.colorWheelCompareEnabled.toString())
    with(source.gestures) {
        setProperty("wheel_zoom_percent", wheelPercent.toString())
        setProperty("canvas_rotation", rotation.toString())
        setProperty("canvas_rotation_snap", snapDegrees.toString())
    }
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
