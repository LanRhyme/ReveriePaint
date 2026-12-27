// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.ShaderFrameWatchdog
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.model.rgbToHsvModel
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Read time from the draw callback. Only the small backdrop layer should be invalidated each frame. */
class HomeShaderFrame(
    val preset: HomeShaderPreset,
    val time: () -> Float,
    val baseBg: Color,
    val strength: Float,
    val tint: Color,
    val isDark: Boolean,
    val lowPower: Boolean,
) {
    fun resolution(w: Float, h: Float): IntSize {
        val maxEdge = when {
            lowPower -> 448f
            preset == HomeShaderPreset.WATERCOLOR_AURORA -> 576f
            else -> 768f
        }
        val scale = if (min(w, h) >= 64f) min(1f / 3f, maxEdge / max(w, h)) else 1f
        return IntSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
    }
}

@Composable
fun HomeAtmosphere(
    preset: HomeShaderPreset,
    tint: Color,
    background: Color,
    speed: UiAnimationSpeed,
    isForeground: Boolean,
    inSettings: Boolean,
    lowPower: Boolean = false,
    expectedFrameMs: Float = 16.67f,
    onSlowFrames: (() -> Unit)? = null,
    draw: @Composable (HomeShaderFrame) -> Unit,
) {
    val isDark = background.luminance() < .5f
    val animatedTint by animateColorAsState(
        tint, tween(durationMillis = if (speed == UiAnimationSpeed.OFF) 0 else 600), label = "BackdropTint",
    )
    val onSlow by rememberUpdatedState(onSlowFrames)
    val enablePerfWatchdog = onSlowFrames != null
    val shaderTimeState = remember { mutableFloatStateOf(3.2f) }
    LaunchedEffect(speed, isForeground, lowPower, inSettings, enablePerfWatchdog, expectedFrameMs) {
        if (speed == UiAnimationSpeed.OFF) {
            shaderTimeState.floatValue = 3.2f
            return@LaunchedEffect
        }
        if (!isForeground) return@LaunchedEffect
        val rate = if (speed == UiAnimationSpeed.FAST) 1.35f else 1.0f
        // 设置页让出滚动预算；低电量时进一步减少刷新
        val minEmitNanos = 1_000_000_000L / when {
            lowPower -> 15L
            inSettings -> 20L
            else -> 30L
        }
        val watchdog = ShaderFrameWatchdog(expectedFrameMs = expectedFrameMs)
        var lastFrameNanos = 0L
        var lastEmitNanos = 0L
        var pendingAdvance = 0f
        while (true) {
            val now = withFrameNanos { it }
            if (lastFrameNanos != 0L) {
                val frameMs = (now - lastFrameNanos) / 1_000_000f
                if (enablePerfWatchdog && watchdog.recordFrameMs(frameMs)) {
                    onSlow?.invoke()
                    return@LaunchedEffect
                }
                val dt = ((now - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                pendingAdvance += dt * rate
            }
            lastFrameNanos = now
            if (lastEmitNanos == 0L) {
                lastEmitNanos = now
                continue
            }
            if (now - lastEmitNanos < minEmitNanos) continue
            lastEmitNanos = now
            if (pendingAdvance > 0f) {
                shaderTimeState.floatValue = (shaderTimeState.floatValue + pendingAdvance) % 3600f
                pendingAdvance = 0f
            }
        }
    }

    val bg = if (isDark) Color(
        background.red * .62f, background.green * .62f, background.blue * .62f, background.alpha,
    ) else background
    val strength = (if (inSettings) .64f else 1f) * (if (isDark) .68f else 1f)
    draw(HomeShaderFrame(preset, { shaderTimeState.floatValue }, bg, strength, animatedTint, isDark, lowPower))
}

@Composable
fun FallbackAtmosphereCanvas(frame: HomeShaderFrame) {
    val baseBg = frame.baseBg
    val strength = frame.strength
    val tint = frame.tint
    val isDark = frame.isDark
    val preset = frame.preset
    val timeProvider = frame.time
    // 无着色器支持时 复用以原点为中心的渐变，逐帧只平移画布。
    Spacer(Modifier.fillMaxSize().graphicsLayer().drawWithCache {
        val w = size.width
        val h = size.height
        val edge = max(w, h).coerceAtLeast(1f)
        fun glow(alpha: Float, radius: Float) = Brush.radialGradient(
            colors = listOf(tint.copy(alpha = alpha * strength), tint.copy(alpha = 0f)),
            center = Offset.Zero,
            radius = radius,
        )
        val primary = glow(if (isDark) 0.34f else 0.24f, edge * 0.68f)
        val secondary = glow(if (isDark) 0.26f else 0.18f, edge * 0.62f)
        val wash = glow(if (isDark) 0.22f else 0.15f, edge * 0.55f)
        onDrawBehind {
            if (w <= 1f || h <= 1f) return@onDrawBehind
            drawRect(color = baseBg)
            val time = timeProvider()
            val t = time * 0.25f
            translate(w * (0.24f + 0.08f * sin(t)), h * (0.22f + 0.06f * cos(t * 0.8f))) {
                drawCircle(primary, edge * 0.68f, Offset.Zero)
            }
            translate(w * (0.78f + 0.07f * cos(t * 0.7f)), h * (0.68f + 0.08f * sin(t * 0.9f))) {
                drawCircle(secondary, edge * 0.62f, Offset.Zero)
            }
            if (preset == HomeShaderPreset.SILK_VEIL) {
                translate(w * 0.5f, h * (0.5f + 0.1f * sin(t))) {
                    rotate(-32f + 12f * cos(t), pivot = Offset.Zero) {
                        scale(1.4f, 0.2f, pivot = Offset.Zero) {
                            drawCircle(wash, edge * 0.55f, Offset.Zero)
                        }
                    }
                }
            } else {
                translate(w * 0.52f, h * 0.44f) { drawCircle(wash, edge * 0.55f, Offset.Zero) }
            }
        }
    })
}

/** Sample the dominant hue from a bounded preview. Transparent, grayscale or missing art uses the theme. */
fun artworkAtmosphereTint(
    width: Int, height: Int, fallback: Color, dark: Boolean, pixel: (Int, Int) -> Int,
): Color {
    if (width <= 0 || height <= 0) return fallback
    val sumR = FloatArray(12)
    val sumG = FloatArray(12)
    val sumB = FloatArray(12)
    val weight = FloatArray(12)
    for (y in 0 until height step max(1, height / 24)) {
        for (x in 0 until width step max(1, width / 24)) {
            val argb = pixel(x, y)
            if (argb ushr 24 < 120) continue
            val (hue, saturation, value) = rgbToHsvModel(argb, "hsv")
            if (saturation <= .14f || value !in 0.14f..0.95f) continue
            val bucket = (hue / 30f).toInt().coerceIn(weight.indices)
            val contribution = (.4f + saturation * 1.8f) * min(1f, value + .25f)
            sumR[bucket] += (argb shr 16 and 255) * contribution
            sumG[bucket] += (argb shr 8 and 255) * contribution
            sumB[bucket] += (argb and 255) * contribution
            weight[bucket] += contribution
        }
    }
    val best = weight.indices.maxByOrNull { weight[it] } ?: return fallback
    if (weight[best] <= 0f) return fallback
    fun average(channel: FloatArray) = (channel[best] / weight[best]).roundToInt().coerceIn(0, 255)
    val argb = Color(average(sumR), average(sumG), average(sumB))
    val (h, s, v) = rgbToHsvModel(argb.toArgb(), "hsv")
    val brightness = if (dark) v.coerceIn(.45f, .78f) else v.coerceIn(.55f, .88f)
    return Color(hsvModelToRgb(h, s.coerceAtMost(if (dark) .55f else .48f), brightness, "hsv"))
}
