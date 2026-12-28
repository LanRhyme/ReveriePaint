// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.UiAnimationSpeed

/** Shared by the Android front buffer, Android overlay and Compose desktop canvas. */
object SelectionContour {
    const val TILE = 16
    const val PERIOD_DP = 10
    const val WIDTH_DP = 1.35f
    const val CYCLE_MS = 1200
    const val FLASH_MS = 360

    fun pixel(x: Int, y: Int): Int =
        if ((x + 2 * y) % TILE < TILE / 2) 0xd9000000.toInt() else 0xffffffff.toInt()
}

fun DrawScope.drawSelectionContourFlash(path: Path, scale: Float, progress: Float, accent: Color) {
    if (progress >= 1f || scale <= 0f) return
    val fade = (1f - progress).coerceIn(0f, 1f)
    val glowWidth = (2.2.dp + 5.0.dp * progress).toPx() / scale
    val coreWidth = (1.5.dp + 0.8.dp * (1f - progress)).toPx() / scale
    drawPath(
        path, accent.copy(alpha = .55f * fade),
        style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path, Color.White.copy(alpha = .90f * fade),
        style = Stroke(width = coreWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

@Composable
internal fun rememberSelectionFlash(area: CanvasArea?, speed: UiAnimationSpeed): State<Float>? {
    if (area == null || speed == UiAnimationSpeed.OFF) return null
    // A live drag changes the preview every event. Only a new committed outline triggers the flash.
    val progress = remember(area) { Animatable(0f) }
    LaunchedEffect(progress, speed) {
        val duration = if (speed == UiAnimationSpeed.FAST) SelectionContour.FLASH_MS / 2 else SelectionContour.FLASH_MS
        progress.animateTo(1f, tween(duration, easing = FastOutSlowInEasing))
    }
    return progress.asState()
}

/** Move a small repeating texture instead of subdividing a high zoom path into thousands of dashes. */
internal class SelectionAnts {
    private val shader = run {
        val tile = SelectionContour.TILE
        val image = ImageBitmap(tile, tile)
        val canvas = Canvas(image)
        val paint = Paint().apply { isAntiAlias = false }
        for (y in 0 until tile) for (x in 0 until tile) {
            paint.color = Color(SelectionContour.pixel(x, y))
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
        }
        ShaderBrush(ImageShader(image, TileMode.Repeated, TileMode.Repeated))
    }
    private val matrix = Matrix()

    fun draw(scope: DrawScope, path: Path, state: StudioState, phase: Float) = with(scope) {
        val scale = state.viewport.scale
        val period = SelectionContour.PERIOD_DP.dp.toPx() / scale
        val step = period / SelectionContour.TILE
        // Android's canvas origin is the document center.
        matrix.reset()
        matrix.translate(state.document.width * .5f + period * phase, state.document.height * .5f)
        matrix.scale(step, step)
        shader.transform = matrix
        drawPath(path, shader, style = Stroke(SelectionContour.WIDTH_DP.dp.toPx() / scale))
    }
}
