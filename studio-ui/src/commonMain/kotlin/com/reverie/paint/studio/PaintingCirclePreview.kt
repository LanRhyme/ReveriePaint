// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.UiAnimationSpeed

const val CIRCLE_PREVIEW_MILLIS = 380L

/** A null diameter previews opacity at a fixed screen size. Tool sizes follow the live viewport scale. */
@Composable
fun PaintingCirclePreview(
    visible: Boolean,
    color: Color,
    diameterPx: (() -> Float)?,
    speed: UiAnimationSpeed,
    modifier: Modifier = Modifier,
    rim: Color = Color.White,
) {
    val animate = speed != UiAnimationSpeed.OFF
    val enterMs = if (speed == UiAnimationSpeed.FAST) 36 else 80
    val exitMs = if (speed == UiAnimationSpeed.FAST) 54 else 120
    val transition = remember { MutableTransitionState(false) }
    transition.targetState = visible
    AnimatedVisibility(
        visibleState = transition,
        enter = if (!animate) EnterTransition.None else
            fadeIn(tween(enterMs)) + scaleIn(initialScale = .92f, animationSpec = tween(enterMs)),
        exit = if (!animate) ExitTransition.None else
            fadeOut(tween(exitMs)) + scaleOut(targetScale = .96f, animationSpec = tween(exitMs)),
        modifier = modifier,
    ) {
        // Keep Android's 16 physical pixel checker cells for readability on either canvas background.
        val checker = remember {
            val image = ImageBitmap(32, 32)
            val canvas = androidx.compose.ui.graphics.Canvas(image)
            val paint = Paint().apply { this.color = Color(0xffdcdce0) }
            canvas.drawRect(0f, 0f, 32f, 32f, paint)
            paint.color = Color(0xffb4b4bc)
            canvas.drawRect(16f, 0f, 32f, 16f, paint)
            canvas.drawRect(0f, 16f, 16f, 32f, paint)
            ShaderBrush(ImageShader(image, TileMode.Repeated, TileMode.Repeated))
        }
        Canvas(Modifier.size(336.dp)) {
            val radius = diameterPx?.let { (it() * .5f).coerceIn(4.dp.toPx(), 160.dp.toPx()) } ?: 44.dp.toPx()
            drawCircle(checker, radius)
            drawCircle(color, radius)
            drawCircle(Color.Black.copy(alpha = .65f), radius + 1.dp.toPx(), style = Stroke(2.6.dp.toPx()))
            drawCircle(rim, radius, style = Stroke(1.6.dp.toPx()))
        }
    }
}
