// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

/** Only the thumbnail receives pointer input. The entire tile tilts, including the title. */
@Stable
class GalleryCardTilt internal constructor(
    position: MutableState<Offset>,
    x: State<Float>,
    y: State<Float>,
) {
    internal var position by position
    val rotationX by x
    val rotationY by y
}

@Composable
fun rememberGalleryCardTilt(): GalleryCardTilt {
    val motion = RevoTheme.motion
    val position = remember { mutableStateOf(Offset.Zero) }
    val tilt = if (motion == RevoMotion.Off) Offset.Zero else position.value * 5.5f
    val spring = motion.springSpec<Float>(dampingRatio = .72f, stiffness = 480f)
    val x = animateFloatAsState(-tilt.y, spring, label = "CardTiltX")
    val y = animateFloatAsState(tilt.x, spring, label = "CardTiltY")
    return remember(position, x, y) { GalleryCardTilt(position, x, y) }
}

/** Observe the press without consuming the tap, scroll or drag handled by the gallery. */
fun Modifier.galleryTiltInput(key: String, tilt: GalleryCardTilt) = pointerInput(key, tilt) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
        tilt.position = Offset(
            (down.position.x / size.width.coerceAtLeast(1) * 2f - 1f).coerceIn(-1f, 1f),
            (down.position.y / size.height.coerceAtLeast(1) * 2f - 1f).coerceIn(-1f, 1f),
        )
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || change.isConsumed) break
            }
        } finally {
            tilt.position = Offset.Zero
        }
    }
}
