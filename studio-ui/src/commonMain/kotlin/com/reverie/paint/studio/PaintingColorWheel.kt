// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.squircularInverse
import com.reverie.paint.model.triangleBarycentricToSv
import com.reverie.paint.model.triangleSvToBarycentric
import kotlin.math.*

val hueSpectrum = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

/** Shared hue ring, reticle, gesture ownership and snapping. Hosts supply non-HSV renderers. */
@Composable
fun PaintingColorWheel(
    hue: Float,
    sat: Float,
    valB: Float,
    onHue: (Float) -> Unit,
    onSatVal: (Float, Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit = {},
    shape: String = "SQUARE",
    colorModel: String = "hsv",
    onInnerDrag: (Boolean) -> Unit = {},
    drawAlternate: (DrawScope.(Float) -> Offset)? = null,
    overlay: DrawScope.(Float, Float) -> Unit = { _, _ -> },
) {
    val plane = if (shape != "SQUARE" || colorModel != "hsv") remember { ColorPlane(192) } else null
    val spectrum = remember { Brush.sweepGradient(hueSpectrum) }
    val shade = remember { Brush.verticalGradient(listOf(Color.Transparent, Color.Black)) }
    val saturation = remember(hue) { Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))) }
    val dragging by rememberUpdatedState(onInnerDrag)
    // Tap tracking for double-tap snap
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapOffset by remember { mutableStateOf(Offset.Zero) }

    val currentOnHue by rememberUpdatedState(onHue)
    val currentOnSatVal by rememberUpdatedState(onSatVal)
    val currentOnInteractionStart by rememberUpdatedState(onInteractionStart)
    val currentOnInteractionEnd by rememberUpdatedState(onInteractionEnd)

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(shape, colorModel) {
                awaitEachGesture {
                    val down = awaitFirstDown().also { it.consume() }
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val ringSize = minOf(size.width, size.height).toFloat()
                    val strokeWidth = 16.dp.toPx()
                    val R = (ringSize - strokeWidth) / 2f
                    val innerR = R - strokeWidth / 2f - 4.dp.toPx()

                    if (innerR <= 0f) return@awaitEachGesture
                    currentOnInteractionStart()

                    val dx = down.position.x - cx
                    val dy = down.position.y - cy
                    val dist = sqrt(dx * dx + dy * dy)
                    val isRing = dist >= R - strokeWidth / 2f
                    // 外圈色相环保持现有纯圆环指示，仅拖动内圈 SV 色域时浮现新旧对比气泡
                    dragging(!isRing)

                    val now = down.uptimeMillis
                    val tapDist = (down.position - lastTapOffset).getDistance()
                    val isDoubleTap = lastTapTime != 0L && now - lastTapTime in 0L..319L &&
                        tapDist < 40.dp.toPx()

                    fun updatePos(pos: Offset, snapIfDoubleTap: Boolean) {
                        if (!pos.x.isFinite() || !pos.y.isFinite()) return
                        val x = pos.x
                        val y = pos.y
                        if (isRing) {
                            val px = x - cx
                            val py = y - cy
                            val rawAngle = (atan2(py, px) * 180 / PI).toFloat()
                            val h = (rawAngle - 180f + 360f) % 360f
                            if (snapIfDoubleTap) {
                                // Snap to nearest 60° primary hue (0, 60, 120, 180, 240, 300)
                                val snapped = ((round(h / 60f) * 60f) % 360f + 360f) % 360f
                                currentOnHue(snapped)
                            } else {
                                currentOnHue(h)
                            }
                        } else {
                            when (shape) {
                                "TRIANGLE" -> {
                                    val x0 = x - (cx - innerR / 2f)
                                    val y0 = y - cy
                                    val W = 1.5f * innerR
                                    val H = innerR * sqrt(3f) / 2f
                                    val wC = x0 / W
                                    val wA = (1f - x0 / W - y0 / H) / 2f
                                    val wB = (1f - x0 / W + y0 / H) / 2f

                                    val (s, v) = triangleBarycentricToSv(wC, wA, wB)
                                    if (snapIfDoubleTap) {
                                        val (cwC, cwA, cwB) = triangleSvToBarycentric(s, v)
                                        when {
                                            cwA >= 0.65f -> currentOnSatVal(0f, 1f)
                                            cwC >= 0.65f -> currentOnSatVal(1f, 1f)
                                            cwB >= 0.65f -> currentOnSatVal(0f, 0f)
                                            else -> currentOnSatVal(s, v)
                                        }
                                    } else {
                                        currentOnSatVal(s, v)
                                    }
                                }
                                "CIRCLE" -> {
                                    val cdx = x - cx
                                    val cdy = y - cy
                                    val (s, v) = squircularInverse(cdx / innerR, cdy / innerR)
                                    updateSaturationValue(s, v, snapIfDoubleTap, currentOnSatVal)
                                }
                                else -> { // "SQUARE"
                                    val side = 2f * innerR / sqrt(2f)
                                    val left = cx - side / 2f
                                    val top = cy - side / 2f
                                    val s = ((x - left) / side).coerceIn(0f, 1f)
                                    val v = (1f - (y - top) / side).coerceIn(0f, 1f)

                                    updateSaturationValue(s, v, snapIfDoubleTap, currentOnSatVal)
                                }
                            }
                        }
                    }

                    try {
                        if (isDoubleTap) {
                            updatePos(down.position, snapIfDoubleTap = true)
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                            lastTapOffset = down.position
                            updatePos(down.position, snapIfDoubleTap = false)
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            updatePos(change.position, snapIfDoubleTap = false)
                            change.consume()
                        }
                    } finally {
                        dragging(false)
                        currentOnInteractionEnd()
                    }
                }
            }
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val ringSize = size.minDimension
        val strokeWidth = 16.dp.toPx()
        val R = (ringSize - strokeWidth) / 2f
        val innerR = R - strokeWidth / 2f - 4.dp.toPx()

        if (innerR <= 0f) return@Canvas

        // 1. Hue Ring Sweep Gradient
        rotate(180f, pivot = Offset(cx, cy)) {
            drawCircle(
                brush = spectrum,
                radius = R,
                center = Offset(cx, cy),
                style = Stroke(width = strokeWidth)
            )
        }

        // 2. Hue Ring Indicator
        val angle = (hue + 180f) * PI / 180f
        val sx = cx + cos(angle).toFloat() * R
        val sy = cy + sin(angle).toFloat() * R
        drawCircle(Color.White, radius = 7.5.dp.toPx(), center = Offset(sx, sy), style = Stroke(2.5.dp.toPx()))

        val cursor = if (drawAlternate != null) {
            drawAlternate(innerR)
        } else if (plane != null) {
            plane.wheel(this, innerR, shape, colorModel, hue, sat, valB)
        } else {
            val side = 2f * innerR / sqrt(2f)
            val left = cx - side / 2f
            val top = cy - side / 2f
            inset(left, top) {
                drawRect(saturation)
                drawRect(shade)
            }
            Offset(left + sat * side, top + (1f - valB) * side)
        }
        drawCircle(Color.White, 6.5.dp.toPx(), cursor, style = Stroke(2.2.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = .65f), 4.5.dp.toPx(), cursor, style = Stroke(1.dp.toPx()))
        overlay(cursor.x, cursor.y)
    }
}
