// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.delay

/** 关闭动效时也要等到首次重新测量。竖排胶囊折叠可能只改变高度。 */
@Composable
internal fun OnFloatingPanelSettled(
    anchor: FloatingPillCollapseTransition?,
    measured: IntSize,
    onSettled: () -> Unit,
) {
    if (anchor == null || measured.width <= 0 || measured.height <= 0) return
    if (measured.width.toFloat() == anchor.oldW && measured.height.toFloat() == anchor.oldH) return
    LaunchedEffect(anchor, measured, Motion.currentSpeed) {
        when (Motion.currentSpeed) {
            UiAnimationSpeed.NORMAL -> delay(220)
            UiAnimationSpeed.FAST -> delay(100)
            UiAnimationSpeed.OFF -> Unit
        }
        onSettled()
    }
}

/** Scale towards the top grip, including when reversing a collapse mid-flight. */
internal fun AnimatedContentTransitionScope<Boolean>.floatingPanelTransition(
    sizeTransform: SizeTransform = SizeTransform(clip = false) { _, _ -> Motion.spatial(260) },
): ContentTransform {
    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
        return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    }
    val pivot = TransformOrigin(.5f, 0f)
    return (Motion.popupEnterTransition(pivot) togetherWith Motion.popupExitTransition(pivot)).using(sizeTransform)
}
