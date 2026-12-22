// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.delay

/** Even with animations off, the first composition after a toggle still has the old width. */
@Composable
internal fun OnFloatingPanelSettled(
    anchor: FloatingPillCollapseTransition?,
    measured: IntSize,
    onSettled: () -> Unit,
) {
    if (anchor == null || measured.width <= 0 || measured.width.toFloat() == anchor.oldW) return
    LaunchedEffect(anchor, measured) {
        if (Motion.currentSpeed != UiAnimationSpeed.OFF) delay(220)
        onSettled()
    }
}

/** Scale towards the top grip, including when reversing a collapse mid-flight. */
internal fun AnimatedContentTransitionScope<Boolean>.floatingPanelTransition(
    sizeTransform: SizeTransform = SizeTransform(clip = false),
): ContentTransform {
    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
        return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    }
    val pivot = TransformOrigin(.5f, 0f)
    val enter = fadeIn(Motion.enterSpring()) +
        scaleIn(Motion.enterSpring(), initialScale = .86f, transformOrigin = pivot)
    val exit = fadeOut(Motion.exitTween(120)) +
        scaleOut(Motion.exitTween(120), targetScale = .86f, transformOrigin = pivot)
    return (enter togetherWith exit).using(sizeTransform)
}
