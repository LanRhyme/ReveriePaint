// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import top.reverienook.revo.ui.RevoWaveReveal

internal const val resumesWaveGathering = false

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun CanvasSceneTransition(
    visible: Boolean, retainBackground: Boolean, modifier: Modifier, sourceBounds: Rect?,
    focus: Offset?, gatheringStart: Long?, background: @Composable () -> Unit, content: @Composable () -> Unit,
) {
    RevoWaveReveal(
        visible = visible, retainBackground = retainBackground, modifier = modifier, sourceBounds = sourceBounds,
        background = { background() },
    ) {
        content()
    }
}
