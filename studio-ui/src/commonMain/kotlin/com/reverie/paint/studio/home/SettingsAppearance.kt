// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.CanvasGestureOptions
import com.reverie.paint.studio.SelectionStripe
import com.reverie.paint.studio.StudioState
import top.reverienook.revo.ui.*

/** Android resolves its primary color in the window host. Desktop passes a seed for presets
 * and a resolved primary for a color picked explicitly by the user. */
fun sharedRevoStyle(
    dark: Boolean,
    primary: Color,
    cardRadius: Dp,
    style: String,
    contrast: String,
    speed: UiAnimationSpeed,
    blurEnabled: Boolean,
    accent: Color = RevoStyle().accent,
) = RevoStyle(
    accent = accent,
    dark = dark,
    primary = primary,
    radius = cardRadius,
    palette = when (style) {
        ThemeStyle.NEUTRAL_STUDIO -> RevoPalette.Neutral
        ThemeStyle.WARM_EARTHY -> RevoPalette.Earth
        ThemeStyle.VIBRANT_GLOW -> RevoPalette.Glow
        else -> RevoPalette.Morandi
    },
    contrast = when (contrast) {
        "SOFT" -> RevoContrast.Soft
        "HIGH" -> RevoContrast.High
        else -> RevoContrast.Standard
    },
    motion = when (speed) {
        UiAnimationSpeed.NORMAL -> RevoMotion.Smooth
        UiAnimationSpeed.FAST -> RevoMotion.Fast
        UiAnimationSpeed.OFF -> RevoMotion.Off
    },
    blurEnabled = blurEnabled,
)

@Stable
class StudioAppearance {
    var followSystem by mutableStateOf(false)
    var contrast by mutableStateOf("STANDARD")
    var palette by mutableStateOf(ThemeStyle.MORANDI_TINTED)
    var speed by mutableStateOf(UiAnimationSpeed.NORMAL)
    var customAccent by mutableStateOf(false)
    var wallpaper by mutableStateOf(WallpaperDisplay())
    var blurBackground by mutableStateOf(true)
    var canvasOpenWaveEnabled by mutableStateOf(true)
    var homeShaderEnabled by mutableStateOf(true)
    var homeShaderPreset by mutableStateOf(HomeShaderPreset.WATERCOLOR_AURORA)
    var homeShaderFollowArtwork by mutableStateOf(false)
    var homeShaderUserForced by mutableStateOf(false)
    var homeHeroKey by mutableStateOf<String?>(null)
    var canvasDisplay by mutableStateOf(CanvasDisplay())
    var gestures by mutableStateOf(CanvasGestureOptions())
    var magnificationInterpolation by mutableStateOf(false)
    var pixelGridEnabled by mutableStateOf(true)
    var autoHidePanelsOnStroke by mutableStateOf(true)
    var colorWheelCompareEnabled by mutableStateOf(true)
    var cursor by mutableStateOf(CursorPreferences())
    var selectionMaskOpacity by mutableFloatStateOf(SelectionStripe.DEFAULT_OPACITY)
    var panels by mutableStateOf(PaintingPanelDisplay())
    var layerHeight by mutableIntStateOf(52)
    var canvasBackground by mutableStateOf<Color?>(null)
    var cornerScale by mutableFloatStateOf(1f)
    var uiScale by mutableFloatStateOf(1f)
    var fontScale by mutableFloatStateOf(1f)
}

/** Use the outer text metrics on painting surfaces. The settings body line height inflates compact rows. */
@Composable
fun PaintingTheme(style: RevoStyle, content: @Composable () -> Unit) {
    val textStyle = LocalTextStyle.current
    RevoTheme(style) {
        CompositionLocalProvider(LocalTextStyle provides textStyle, content = content)
    }
}

@Composable
fun StudioTheme(state: StudioState, painting: Boolean = false, content: @Composable () -> Unit) {
    val options = state.appearance
    val dark = if (options.followSystem) isSystemInDarkTheme() else state.dark
    SideEffect { if (state.dark != dark) state.dark = dark }
    val style = sharedRevoStyle(
        dark = dark,
        primary = if (options.customAccent) state.accent else Color.Unspecified,
        cardRadius = 18.dp * options.cornerScale,
        style = options.palette,
        contrast = options.contrast,
        speed = options.speed,
        blurEnabled = options.blurBackground && RevoTheme.supportsBlur,
        accent = state.accent,
    )
    val base = LocalDensity.current
    val density = remember(base, options.uiScale, options.fontScale) {
        Density(base.density * options.uiScale, base.fontScale * options.fontScale)
    }
    CompositionLocalProvider(LocalDensity provides density) {
        // Compose resources read the JVM locale at composition time. Keep the document and host outside this key.
        key(state.appLanguage) {
            if (painting) PaintingTheme(style, content) else RevoTheme(style, content)
        }
    }
}
