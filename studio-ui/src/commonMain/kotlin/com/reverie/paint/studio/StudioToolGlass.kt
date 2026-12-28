// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.rememberHazeState
import top.reverienook.revo.ui.RevoGlass
import top.reverienook.revo.ui.RevoTheme

internal val LocalToolGlass = compositionLocalOf<HazeState?> { null }

@Composable
internal fun rememberToolPanelGlass(): HazeState? =
    if (RevoTheme.current.blurEnabled && RevoTheme.supportsBlur) rememberHazeState(blurEnabled = true) else null

/** Match Glass.popupStyle while preserving the painting panel opacity preference. */
@Composable
internal fun toolPanelGlass(state: HazeState?, opacity: Float): Modifier? {
    if (state == null) return null
    val tint = RevoTheme.colors.panel.copy(alpha = opacity.coerceIn(.05f, .96f))
    val style = remember(tint) {
        HazeStyle(
            backgroundColor = tint, tint = HazeTint(tint),
            blurRadius = RevoGlass.Popup.radius, noiseFactor = RevoGlass.Popup.noise,
        )
    }
    return Modifier.hazeEffect(state = state, style = style)
}
