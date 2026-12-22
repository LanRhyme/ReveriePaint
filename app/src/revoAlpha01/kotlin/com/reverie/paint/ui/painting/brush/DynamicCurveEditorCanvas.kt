// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import top.reverienook.revo.ui.RevoTheme

/**
 * 曲线网格编辑器交互画布 (单手势 awaitEachGesture 内核，坐标系严格统一)
 */
@Composable
internal fun DynamicCurveEditorCanvas(
    config: DynamicOptionConfig,
    onPointsChanged: (List<CurvePoint>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val currentPoints by rememberUpdatedState(config.points)
    val currentOnPointsChanged by rememberUpdatedState(onPointsChanged)
    var selectedIdx by remember { mutableIntStateOf(-1) }
    var lastTapTime by remember { mutableStateOf(0L) }
    var lastTapIndex by remember { mutableIntStateOf(-1) }

    Box(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val density = this.density
                val pad = 20f * density
                val w = size.width.toFloat() - pad * 2f
                val h = size.height.toFloat() - pad * 2f
                if (w <= 0f || h <= 0f) return@awaitEachGesture

                val touchOffset = down.position
                val pts = currentPoints
                val touchRadiusPx = 36f * density

                // 1. 命中测试
                var foundIdx = -1
                for (i in pts.indices) {
                    val pt = pts[i]
                    val screenX = pad + pt.x * w
                    val screenY = pad + (1f - pt.y) * h
                    val dx = touchOffset.x - screenX
                    val dy = touchOffset.y - screenY
                    if (dx * dx + dy * dy <= touchRadiusPx * touchRadiusPx) {
                        foundIdx = i
                        break
                    }
                }

                // 双击内部控制点直接删除
                val now = System.currentTimeMillis()
                if (foundIdx > 0 && foundIdx < pts.size - 1) {
                    if (foundIdx == lastTapIndex && now - lastTapTime < 350L) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val curList = pts.toMutableList()
                        curList.removeAt(foundIdx)
                        currentOnPointsChanged(curList)
                        lastTapTime = 0L
                        lastTapIndex = -1
                        selectedIdx = -1
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            ch.consume()
                        }
                        return@awaitEachGesture
                    }
                    lastTapTime = now
                    lastTapIndex = foundIdx
                } else {
                    lastTapTime = 0L
                    lastTapIndex = -1
                }

                var activeIdx = foundIdx
                if (activeIdx == -1) {
                    // 空白处添加新点 (上限 6 个)
                    if (pts.size < 6) {
                        val newPt = CurvePoint.of(
                            ((touchOffset.x - pad) / w).coerceIn(0.02f, 0.98f),
                            (1f - (touchOffset.y - pad) / h).coerceIn(0f, 1f),
                        )
                        val updated = (pts + newPt).sortedBy { it.x }
                        activeIdx = updated.indexOf(newPt)
                        selectedIdx = activeIdx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnPointsChanged(updated)
                    } else {
                        selectedIdx = -1
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            ch.consume()
                        }
                        return@awaitEachGesture
                    }
                } else {
                    selectedIdx = activeIdx
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }

                var isDraggedOutOfCanvas = false

                // 拖拽跟踪
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    change.consume()

                    val curList = currentPoints.toMutableList()
                    if (activeIdx in curList.indices) {
                        val isInterior = activeIdx > 0 && activeIdx < curList.size - 1
                        if (isInterior) {
                            val outThresh = 30f * density
                            val p = change.position
                            isDraggedOutOfCanvas = p.y < -outThresh || p.y > size.height + outThresh ||
                                    p.x < -outThresh || p.x > size.width + outThresh
                        }

                        // X 轴按邻点约束，杜绝交叉
                        val minX = if (activeIdx == 0) 0f else (curList[activeIdx - 1].x + 0.02f).coerceAtMost(1f)
                        val maxX = if (activeIdx == curList.lastIndex) 1f
                            else (curList[activeIdx + 1].x - 0.02f).coerceAtLeast(0f)
                        val curX = when {
                            activeIdx == 0 -> 0f
                            activeIdx == curList.lastIndex -> 1f
                            minX > maxX -> curList[activeIdx].x
                            else -> ((change.position.x - pad) / w).coerceIn(minX, maxX)
                        }
                        val curY = (1f - (change.position.y - pad) / h).coerceIn(0f, 1f)
                        curList[activeIdx] = CurvePoint.of(curX, curY)
                        currentOnPointsChanged(curList)
                    }
                }

                // 拖出边界释放删除内部点
                if (isDraggedOutOfCanvas && activeIdx > 0 && activeIdx < currentPoints.size - 1) {
                    val curList = currentPoints.toMutableList()
                    if (activeIdx in curList.indices) {
                        curList.removeAt(activeIdx)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentOnPointsChanged(curList)
                    }
                }
            }
        }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = 20.dp.toPx()
            val w = size.width - pad * 2f
            val h = size.height - pad * 2f
            if (w <= 0f || h <= 0f) return@Canvas

            // 1. 4x4 网格辅助线
            val gridSteps = 4
            val gridCol = colors.text.copy(alpha = 0.10f)
            for (i in 0..gridSteps) {
                val gx = pad + (w / gridSteps) * i
                val gy = pad + (h / gridSteps) * i
                drawLine(gridCol, Offset(gx, pad), Offset(gx, pad + h), 1f)
                drawLine(gridCol, Offset(pad, gy), Offset(pad + w, gy), 1f)
            }

            // 2. 绘制连续光滑响应曲线
            val path = Path()
            val step = 100
            for (s in 0..step) {
                val xVal = s / step.toFloat()
                val yVal = config.evaluate(xVal)
                val sx = pad + xVal * w
                val sy = pad + (1f - yVal) * h
                if (s == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
            }
            drawPath(path, colors.accent, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))

            // 3. 绘制控制点
            config.points.forEachIndexed { idx, pt ->
                val cx = pad + pt.x * w
                val cy = pad + (1f - pt.y) * h
                val isSel = idx == selectedIdx

                if (isSel) {
                    drawCircle(colors.accent.copy(alpha = 0.3f), 10.dp.toPx(), Offset(cx, cy))
                }
                drawCircle(colors.panel, 5.5.dp.toPx(), Offset(cx, cy))
                drawCircle(colors.accent, 4.dp.toPx(), Offset(cx, cy))
            }
        }
    }
}
