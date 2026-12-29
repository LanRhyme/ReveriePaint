// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.studio.LocalCanvasChromeRevealed
import top.reverienook.revo.ui.RevoWaveLaunch
import top.reverienook.revo.ui.RevoWaveReveal

internal const val resumesWaveGathering = true

@Composable
internal fun CanvasSceneTransition(
    visible: Boolean, retainBackground: Boolean, modifier: Modifier, sourceBounds: Rect?,
    focus: Offset?, gatheringStart: Long?, creating: Boolean,
    background: @Composable () -> Unit, content: @Composable () -> Unit,
) {
    RevoWaveReveal(
        visible = visible, retainBackground = retainBackground, modifier = modifier, sourceBounds = sourceBounds,
        launch = remember(focus, gatheringStart, creating) {
            val launch = RevoWaveLaunch(focus, gatheringStart)
            if (creating) launch.forCreation() else launch
        },
        background = { background() },
    ) { cleared ->
        CompositionLocalProvider(LocalCanvasChromeRevealed provides cleared, content = content)
    }
}
