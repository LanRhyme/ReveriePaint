// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import top.reverienook.revo.ui.*

@Composable
internal fun StudioQuickColorPage(
    state: StudioState,
    index: Int,
    cursor: MutableState<Hsv> = rememberStudioHsv(state.brushColors, state.colorModel),
) {
    val selection = state.brushColors
    val model = state.colorModel
    var hsv by cursor
    val motion = RevoTheme.motion
    AnimatedContent(
        index, Modifier.fillMaxSize(), contentAlignment = Alignment.Center,
        transitionSpec = {
            if (motion == RevoMotion.Off) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(motion.enterSpring()) + scaleIn(motion.enterSpring(), initialScale = .94f) togetherWith
                fadeOut(motion.exitTween(90)) + scaleOut(motion.exitTween(90), targetScale = .96f)) using
                SizeTransform(clip = false)
        },
        label = "QuickColorTabAnimation",
    ) { tab ->
        PaintingQuickColorPage(
            tab, true, state.wheelShape, model, hsv.hue, hsv.saturation, hsv.value,
            selection.color.paletteHex(), state.appearance.colorWheelCompareEnabled, selection.previousColor,
            onHsvChange = { h, s, v ->
                hsv = Hsv(h, s, v, model)
                selection.color = hsv.color
            },
            onStart = { selection.previousColor = selection.color }, onEnd = {},
            numberInput = { label, value, max, suffix, change, dismiss ->
                if (state.windows.temporaryColor != null) {
                    DisposableEffect(state) {
                        state.keyboard.drag.editPalette(true)
                        onDispose { state.keyboard.drag.editPalette(false) }
                    }
                }
                ChannelInput(state, selection, label, value, max, suffix, change, dismiss)
            },
        ) { StudioQuickPalettes(state) }
    }
}
