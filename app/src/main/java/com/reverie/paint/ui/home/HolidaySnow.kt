// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.reverie.paint.model.StudioHoliday
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Draw above the cards without intercepting gestures, recoloring the wallpaper or sampling its pixels. */
@Composable
internal fun HolidaySnow(scene: HolidayScene, enabled: Boolean, dark: Boolean, wallpaper: Boolean) {
    if (!enabled || scene.day != StudioHoliday.CHRISTMAS || Motion.currentSpeed == UiAnimationSpeed.OFF) return
    val owner = LocalLifecycleOwner.current
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameMillis { it }
            while (isActive) {
                val now = withFrameMillis { it }
                if (now - previous < 32) continue
                seconds += (now - previous).coerceAtMost(100) / 1000f
                previous = now
            }
        }
    }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            val area = size.width * size.height / (density * density)
            val count = (area / if (wallpaper) 6100f else 4500f).toInt().coerceIn(54, 164)
            val random = Random(1225)
            val seeds = FloatArray(count * 4) { random.nextFloat() }
            val snow = if (dark) Color.White else Color(0xFF7EABCA)
            val crystal = snowCrystal(density * 5.8f)
            val stroke = Stroke(width = density * 0.86f, cap = StrokeCap.Round)
            val softEdge = Brush.radialGradient(
                listOf(snow, snow.copy(alpha = 0.52f), snow.copy(alpha = 0f)),
                center = Offset.Zero, radius = density * 6f,
            )
            onDrawBehind {
                if (size.minDimension <= 0f) return@onDrawBehind
                val t = seconds
                val height = size.height + 20f * density
                val breeze = sin(t * 0.43f) * 19f
                repeat(count) { i ->
                    val depth = seeds[4 * i]
                    val phase = seeds[4 * i + 1] * 6.28f
                    val descent = density * (15f + depth * depth * 48f)
                    val y = (seeds[4 * i + 2] * height + t * descent) % height - 10f * density
                    val drift = breeze + sin(t * (0.54f + depth) + phase) * (8f + depth * 13f)
                    val x = seeds[4 * i + 3] * size.width + drift * density
                    val alpha = (0.31f + 0.43f * depth) * (0.8f + 0.2f * sin(phase + t * 1.3f))
                    val opacity = if (wallpaper) alpha * 0.78f else alpha
                    when {
                        i % 17 == 0 -> withTransform({
                            translate(x, y)
                            rotate(phase * 60f + t * 14f, Offset.Zero)
                        }) { drawPath(crystal, snow, opacity, style = stroke) }
                        depth > 0.93f -> withTransform({ translate(x, y) }) {
                            drawCircle(softEdge, density * 6f, Offset.Zero, opacity * 0.6f)
                        }
                        else -> drawCircle(snow, density * (0.7f + 1.5f * depth), Offset(x, y), opacity)
                    }
                }
            }
        },
    )
}

private fun snowCrystal(radius: Float) = Path().apply {
    repeat(6) { i ->
        val angle = i * PI.toFloat() / 3f
        val x = cos(angle) * radius
        val y = sin(angle) * radius
        moveTo(0f, 0f)
        lineTo(x, y)
        for (side in -1..1 step 2) {
            moveTo(x * 0.54f, y * 0.54f)
            lineTo(x * 0.76f - side * y * 0.24f, y * 0.76f + side * x * 0.24f)
        }
    }
}
