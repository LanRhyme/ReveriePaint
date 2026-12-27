// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ColorHarmonyMode
import top.reverienook.revo.ui.*
import kotlin.math.*

@Composable
fun PaintingHarmonyWheel(
    mode: ColorHarmonyMode,
    hues: List<Float>,
    colors: List<String>,
    active: String,
    wheel: Modifier,
    label: @Composable (ColorHarmonyMode) -> String,
    onMode: (ColorHarmonyMode) -> Unit,
    onHue: (Float) -> Unit,
    onSelect: (String) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    save: @Composable () -> Unit,
) {
    val theme = RevoTheme.colors
    val modes = ColorHarmonyMode.entries
    RevoSegmentedBar(
        count = modes.size, selectedIndex = mode.ordinal, onSelect = { onMode(modes[it]) },
        modifier = Modifier.fillMaxWidth().height(28.dp),
        trackColor = theme.panelHi, pillColor = theme.accent, trackCornerRadius = RevoTheme.corners.sm,
        pillCornerRadius = RevoTheme.corners.xs, trackPadding = 2.dp,
    ) { index, selected ->
        Text(
            label(modes[index]), color = if (selected) theme.onAccent else theme.subText, fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Box(wheel.fillMaxWidth(), contentAlignment = Alignment.Center) {
        HarmonyWheelCanvas(
            mode.primaryIndex, hues, active, colors, onHue,
            { index -> colors.getOrNull(index)?.let(onSelect) }, onStart, onEnd,
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
            for (hex in colors) {
                val selected = hex.equals(active, true)
                val rgb = hex.removePrefix("#").toIntOrNull(16) ?: continue
                Box(
                    Modifier.size(26.dp).clip(shape).background(Color(rgb or 0xff000000.toInt()))
                        .border(if (selected) 2.dp else .5.dp, if (selected) theme.onAccent else theme.hairline, shape)
                        .semantics { contentDescription = hex }.clickable { onSelect(hex) },
                )
            }
        }
        save()
    }
}

/**
 * Interactive canvas for Color Harmony Wheel:
 * - Swept hue gradient ring
 * - Primary node (double white ring)
 * - Secondary harmonious nodes (single ring)
 * - Geometry chords connecting harmonious nodes
 */
@Composable
private fun HarmonyWheelCanvas(
    primary: Int,
    hues: List<Float>,
    activeColorHex: String,
    harmonyHexColors: List<String>,
    onPrimaryHue: (Float) -> Unit,
    onSelectSecondary: (Int) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit
) {
    val currentOnPrimaryHue by rememberUpdatedState(onPrimaryHue)
    val currentOnSelectSecondary by rememberUpdatedState(onSelectSecondary)
    val currentOnInteractionStart by rememberUpdatedState(onInteractionStart)
    val currentOnInteractionEnd by rememberUpdatedState(onInteractionEnd)
    val primaryIndex by rememberUpdatedState(primary)
    val currentHues by rememberUpdatedState(hues)
    val currentActiveColorHex by rememberUpdatedState(activeColorHex)
    val currentHarmonyHexColors by rememberUpdatedState(harmonyHexColors)

    val theme = RevoTheme.colors
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val ringSize = minOf(size.width, size.height).toFloat()
                    val strokeWidth = 15.dp.toPx()
                    val R = (ringSize - strokeWidth) / 2f
                    val innerR = R - strokeWidth / 2f - 4.dp.toPx()
                    if (innerR <= 0) return@awaitEachGesture
                    val nodeRadius = innerR * 0.72f

                    val dist = (down.position - Offset(cx, cy)).getDistance()
                    if (dist > R + strokeWidth / 2f + 16.dp.toPx() || dist < innerR * 0.35f) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    currentOnInteractionStart()

                    try {
                        // Check if tapped directly on or near a secondary node (inner node or ring marker)
                        val secondaryTapped = currentHues.indices.firstOrNull { idx ->
                            if (idx == primaryIndex) return@firstOrNull false
                            val angle = (currentHues[idx] + 180f) * PI / 180f
                            val nx = cx + cos(angle).toFloat() * nodeRadius
                            val ny = cy + sin(angle).toFloat() * nodeRadius
                            val rx = cx + cos(angle).toFloat() * R
                            val ry = cy + sin(angle).toFloat() * R
                            val hitNode = (down.position - Offset(nx, ny)).getDistance() < 24.dp.toPx()
                            val hitRing = (down.position - Offset(rx, ry)).getDistance() < 20.dp.toPx()
                            hitNode || hitRing
                        }

                        if (secondaryTapped != null) {
                            currentOnSelectSecondary(secondaryTapped)
                            // Consume all subsequent pointer events until release without touching angle
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                            }
                        } else {
                            fun updateAngle(pos: Offset) {
                                val px = pos.x - cx
                                val py = pos.y - cy
                                val rawAngle = (atan2(py, px) * 180 / PI).toFloat()
                                val h = (rawAngle - 180f + 360f) % 360f
                                currentOnPrimaryHue(h)
                            }

                            updateAngle(down.position)

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                updateAngle(change.position)
                                change.consume()
                            }
                        }
                    } finally {
                        currentOnInteractionEnd()
                    }
                }
            }
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val ringSize = size.minDimension
        val strokeWidth = 15.dp.toPx()
        val R = (ringSize - strokeWidth) / 2f
        val innerR = R - strokeWidth / 2f - 4.dp.toPx()

        if (innerR <= 0f) return@Canvas

        // 1. Hue Ring Sweep Gradient
        rotate(180f, pivot = Offset(cx, cy)) {
            drawCircle(
                brush = Brush.sweepGradient(hueSpectrum, center = Offset(cx, cy)),
                radius = R,
                center = Offset(cx, cy),
                style = Stroke(width = strokeWidth)
            )
        }

        // 2. Inner Disc background
        drawCircle(
            color = theme.panelHi.copy(alpha = 0.55f),
            radius = innerR,
            center = Offset(cx, cy)
        )

        // 3. Compute Node Positions
        val nodePoints = hues.map { h ->
            val angle = (h + 180f) * PI / 180f
            val nodeRadius = innerR * 0.72f
            val nx = cx + cos(angle).toFloat() * nodeRadius
            val ny = cy + sin(angle).toFloat() * nodeRadius
            Offset(nx, ny)
        }

        // 4. Draw Geometry Connecting Lines
        if (nodePoints.size >= 2) {
            val path = Path()
            path.moveTo(nodePoints[0].x, nodePoints[0].y)
            for (i in 1 until nodePoints.size) {
                path.lineTo(nodePoints[i].x, nodePoints[i].y)
            }
            path.close()
            drawPath(
                path = path,
                color = theme.accent.copy(alpha = 0.45f),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }

        // 5. Draw Harmony Nodes
        nodePoints.forEachIndexed { index, pos ->
            val isPrimary = index == primary
            val nodeHue = hues[index]
            val pureColor = Color.hsv(nodeHue, 1f, 1f)
            val nodeColorHex = currentHarmonyHexColors.getOrNull(index)
            val isCurrentColor = nodeColorHex != null && nodeColorHex.equals(currentActiveColorHex, ignoreCase = true)

            // Connect line to ring
            val angle = (nodeHue + 180f) * PI / 180f
            val rx = cx + cos(angle).toFloat() * R
            val ry = cy + sin(angle).toFloat() * R
            drawLine(
                color = pureColor.copy(alpha = 0.6f),
                start = pos,
                end = Offset(rx, ry),
                strokeWidth = 1.dp.toPx()
            )

            // Node dot
            if (isPrimary) {
                // Primary node (larger with double stroke)
                drawCircle(pureColor, radius = 7.dp.toPx(), center = pos)
                drawCircle(Color.White, radius = 9.dp.toPx(), center = pos, style = Stroke(2.5.dp.toPx()))
                drawCircle(
                    Color.Black.copy(alpha = 0.5f), radius = 10.dp.toPx(),
                    center = pos, style = Stroke(1.dp.toPx()),
                )

                // Hue ring marker
                drawCircle(Color.White, radius = 7.dp.toPx(), center = Offset(rx, ry), style = Stroke(2.5.dp.toPx()))
            } else {
                // Secondary nodes
                if (isCurrentColor) {
                    drawCircle(pureColor, radius = 6.5.dp.toPx(), center = pos)
                    drawCircle(Color.White, radius = 8.5.dp.toPx(), center = pos, style = Stroke(2.2.dp.toPx()))
                    drawCircle(
                        Color.Black.copy(alpha = 0.5f), radius = 9.5.dp.toPx(),
                        center = pos, style = Stroke(1.dp.toPx()),
                    )

                    // Hue ring marker
                    drawCircle(Color.White, radius = 6.dp.toPx(), center = Offset(rx, ry), style = Stroke(2.dp.toPx()))
                } else {
                    drawCircle(pureColor, radius = 5.5.dp.toPx(), center = pos)
                    drawCircle(Color.White, radius = 6.5.dp.toPx(), center = pos, style = Stroke(1.8.dp.toPx()))

                    // Hue ring marker
                    drawCircle(
                        Color.White.copy(alpha = 0.75f), radius = 4.5.dp.toPx(),
                        center = Offset(rx, ry), style = Stroke(1.5.dp.toPx()),
                    )
                }
            }
        }
    }
}
