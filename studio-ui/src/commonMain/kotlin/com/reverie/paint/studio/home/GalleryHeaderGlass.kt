// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import top.reverienook.revo.ui.RevoGlass
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

@Composable
fun homeDockStyle(background: Color, panel: Color, alpha: Float? = null): HazeStyle {
    val opacity = (alpha ?: if (panel.luminance() < .5f) .60f else .68f).coerceIn(.05f, .96f)
    val tint = panel.copy(alpha = opacity)
    return remember(background, tint) {
        HazeStyle(
            backgroundColor = background, tint = HazeTint(tint),
            blurRadius = RevoGlass.Dock.radius, noiseFactor = RevoGlass.Dock.noise,
        )
    }
}

/** Sample the static wallpaper below the moving grid. Never include the header itself. */
@Stable
class GalleryHeaderGlass internal constructor(private val state: HazeState?) {
    val wallpaperSource = if (state == null) Modifier else Modifier.hazeSource(state)
    internal val gridSource = if (state == null) Modifier else Modifier.hazeSource(state, zIndex = 1f)

    @Composable
    internal fun capsule(colors: HomePalette): Modifier {
        val shadow = Color.Black.copy(alpha = if (colors.panel.luminance() < .5f) .36f else .11f)
        val surface = Modifier.shadow(
            16.dp, CircleShape, clip = false, ambientColor = shadow, spotColor = shadow,
        ).clip(CircleShape)
        val glass = if (state == null) {
            surface.background(colors.panel.copy(alpha = .94f))
        } else {
            surface.hazeEffect(state, style = homeDockStyle(colors.bg, colors.panel))
        }
        return glass.glassBorder(CircleShape)
    }
}

@Composable
fun rememberGalleryHeaderGlass(): GalleryHeaderGlass {
    val state = if (RevoTheme.current.blurEnabled && RevoTheme.supportsBlur) rememberHazeState(true) else null
    return remember(state) { GalleryHeaderGlass(state) }
}
