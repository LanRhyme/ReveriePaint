// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoTheme

/** Maven alpha01 沿用原图层曲线画布，通道和预览状态由宿主管理。 */
@Composable
internal fun LayerCurveCanvas(
    channelPoints: SnapshotStateMap<Int, MutableList<Offset>>,
    activeChannel: Int,
    points: MutableList<Offset>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onCurveChanged: () -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val currentOnCurveChanged by rememberUpdatedState(onCurveChanged)
    val channelColors = List(4) { curveChannelColor(it) }
    val channelColor = channelColors[activeChannel]
    val colors = RevoTheme.colors
    Box(
        modifier
            .pointerInput(activeChannel) {
                val pad = with(density) { 14.dp.toPx() }
                val hitRadiusSq = with(density) { 32.dp.toPx() }.let { it * it }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val plotW = (w - 2 * pad).coerceAtLeast(1f)
                    val plotH = (h - 2 * pad).coerceAtLeast(1f)
                    val touchOffset = down.position

                    var minD = Float.MAX_VALUE
                    var foundIdx = -1
                    points.forEachIndexed { idx, pt ->
                        val px = pad + (pt.x / 255f) * plotW
                        val py = pad + (1f - pt.y / 255f) * plotH
                        val dx = touchOffset.x - px
                        val dy = touchOffset.y - py
                        val d = dx * dx + dy * dy
                        if (d <= hitRadiusSq && d < minD) {
                            minD = d
                            foundIdx = idx
                        }
                    }

                    var activeIdx = foundIdx
                    if (activeIdx == -1) {
                        // 未点中已有控制点，检测是否在绘图区域内添加新点
                        val curX = (((touchOffset.x - pad) / plotW) * 255f).coerceIn(0f, 255f)
                        val curY = (((1f - (touchOffset.y - pad) / plotH)) * 255f).coerceIn(0f, 255f)
                        if (curX in 4f..251f) {
                            val newPt = Offset(curX, curY)
                            points.add(newPt)
                            points.sortBy { it.x }
                            activeIdx = points.indexOf(newPt)
                            onSelect(activeIdx)
                            currentOnCurveChanged()
                        }
                    } else {
                        onSelect(activeIdx)
                    }

                    // 拖拽手势循环
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()

                        if (activeIdx in points.indices) {
                            val minX = when (activeIdx) {
                                0 -> 0f
                                else -> (points[activeIdx - 1].x + 1f).coerceAtMost(255f)
                            }
                            val maxX = when (activeIdx) {
                                points.size - 1 -> 255f
                                else -> (points[activeIdx + 1].x - 1f).coerceAtLeast(0f)
                            }
                            val curX = when (activeIdx) {
                                0 -> 0f
                                points.size - 1 -> 255f
                                else -> if (minX > maxX) points[activeIdx].x else {
                                    (((change.position.x - pad) / plotW) * 255f).coerceIn(minX, maxX)
                                }
                            }
                            val curY = (((1f - (change.position.y - pad) / plotH)) * 255f).coerceIn(0f, 255f)
                            points[activeIdx] = Offset(curX, curY)
                            currentOnCurveChanged()
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = 14.dp.toPx()
            val plotW = (size.width - 2 * pad).coerceAtLeast(1f)
            val plotH = (size.height - 2 * pad).coerceAtLeast(1f)

            // 4x4 网格
            for (i in 1..3) {
                val gx = pad + (plotW / 4f) * i
                val gy = pad + (plotH / 4f) * i
                drawLine(colors.border.copy(alpha = 0.5f), Offset(gx, pad), Offset(gx, pad + plotH), strokeWidth = 1f)
                drawLine(colors.border.copy(alpha = 0.5f), Offset(pad, gy), Offset(pad + plotW, gy), strokeWidth = 1f)
            }

            // 对角线参考虚线 (y = x)
            drawLine(
                color = colors.subText.copy(alpha = 0.25f),
                start = Offset(pad, pad + plotH),
                end = Offset(pad + plotW, pad),
                strokeWidth = 1.2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            )

            // 绘制其他非激活通道的淡色参考曲线
            for (ch in 0..3) {
                if (ch == activeChannel) continue
                val otherPts = channelPoints[ch] ?: continue
                val otherColor = channelColors[ch].copy(alpha = if (ch == 0) 0.25f else 0.35f)
                val otherPath = Path()
                val stepCount = 64
                for (s in 0..stepCount) {
                    val fx = s * 255f / stepCount
                    val fy = evaluateSteffenSpline(otherPts, fx)
                    val px = pad + (fx / 255f) * plotW
                    val py = pad + (1f - fy / 255f) * plotH
                    if (s == 0) otherPath.moveTo(px, py) else otherPath.lineTo(px, py)
                }
                drawPath(
                    path = otherPath,
                    color = otherColor,
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // 连续浮点 Steffen 样条采样 (消除阶梯锯齿)
            val curvePath = Path()
            val fillPath = Path()
            fillPath.moveTo(pad, pad + plotH)

            val sampleCount = 100
            for (s in 0..sampleCount) {
                val fx = s * 255f / sampleCount
                val fy = evaluateSteffenSpline(points, fx)
                val px = pad + (fx / 255f) * plotW
                val py = pad + (1f - fy / 255f) * plotH
                if (s == 0) {
                    curvePath.moveTo(px, py)
                    fillPath.lineTo(px, py)
                } else {
                    curvePath.lineTo(px, py)
                    fillPath.lineTo(px, py)
                }
            }
            fillPath.lineTo(pad + plotW, pad + plotH)
            fillPath.close()

            // 面积渐变填充
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    listOf(channelColor.copy(alpha = 0.15f), channelColor.copy(alpha = 0.01f)),
                    startY = pad,
                    endY = pad + plotH
                )
            )

            // 曲线平滑描边
            drawPath(
                path = curvePath,
                color = channelColor,
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 控制点
            points.forEachIndexed { idx, pt ->
                val cx = pad + (pt.x / 255f) * plotW
                val cy = pad + (1f - pt.y / 255f) * plotH
                val isSel = (idx == selectedIndex)

                drawCircle(
                    color = if (isSel) channelColor else colors.bg,
                    radius = if (isSel) 6.5.dp.toPx() else 4.5.dp.toPx(),
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = if (isSel) Color.White else channelColor,
                    radius = if (isSel) 4.dp.toPx() else 3.dp.toPx(),
                    center = Offset(cx, cy)
                )
            }
        }
    }
}
