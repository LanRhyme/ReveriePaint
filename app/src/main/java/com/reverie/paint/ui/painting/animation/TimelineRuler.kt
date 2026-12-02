/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationResetAutoPlaybackRange
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetPlaybackRange
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.playbackStartFrame
import com.reverie.paint.core.scrubAudioAtFrame
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val HANDLE_NONE = 0
private const val HANDLE_START = 1
private const val HANDLE_END = 2

/**
 * 时间轴顶部刻度尺:
 * - 高亮 [playStart..playEnd] 播放区间, 区间外帧号弱化显示
 * - 左右区间端点支持拖拽调整 (实时预览, 松手提交自定义播放范围)
 * - 双击刻度尺重置为自动播放范围
 * - 单指拖动刻度尺平滑刷帧并触发音频实时擦洗
 * - 双指捏合缩放帧宽与平移时间轴
 */
@Composable
internal fun TimelineRuler(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val liveHaptics = rememberUpdatedState(LocalHapticFeedback.current)

    val frameW = vm.anim.frameWidthPx
    val scroll = vm.anim.scrollPx
    val playStart = vm.playbackStartFrame()
    val playEnd = vm.playbackEndFrame()
    val isCustomRange = vm.anim.hasCustomPlaybackRange

    var draggingHandle by remember { mutableIntStateOf(HANDLE_NONE) }
    var previewStart by remember { mutableIntStateOf(playStart) }
    var previewEnd by remember { mutableIntStateOf(playEnd) }
    var hasActivePreview by remember { mutableStateOf(false) }

    val activeStart = if (hasActivePreview) previewStart else playStart
    val activeEnd = if (hasActivePreview) previewEnd else playEnd

    val inRangeColor = Morandi.text
    val outRangeColor = Morandi.subText.copy(alpha = 0.42f)
    val inRangeStyle = remember(inRangeColor) {
        TextStyle(color = inRangeColor, fontSize = 9.5.sp, fontWeight = FontWeight.Medium)
    }
    val outRangeStyle = remember(outRangeColor) {
        TextStyle(color = outRangeColor, fontSize = 9.sp, fontWeight = FontWeight.Normal)
    }
    val cycleLabelStyle = remember {
        TextStyle(color = Morandi.accentHi, fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
    }

    val handleHitRadiusPx = with(density) { 16.dp.toPx() }
    val handleVisualW = with(density) { 6.dp.toPx() }
    val handleCornerPx = with(density) { 2.dp.toPx() }
    val headRadiusPx = with(density) { 3.dp.toPx() }
    val headBottomOffsetPx = with(density) { 4.dp.toPx() }
    val rangeBarTopPx = with(density) { 1.5.dp.toPx() }
    val rangeBarHeightPx = with(density) { 3.dp.toPx() }
    val doubleTapSlopPx = with(density) { 24.dp.toPx() }

    Canvas(
        modifier = modifier
            .pointerInput(vm) {
                val slop = viewConfiguration.touchSlop
                var lastTapMs = 0L
                var lastTapX = -1000f

                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downX = down.position.x
                        val curStart = vm.playbackStartFrame()
                        val curEnd = vm.playbackEndFrame()
                        val curFrameW = vm.anim.frameWidthPx
                        val curScroll = vm.anim.scrollPx

                        val leftHandleX = curStart * curFrameW - curScroll
                        val rightHandleX = (curEnd + 1) * curFrameW - curScroll
                        val distLeft = abs(downX - leftHandleX)
                        val distRight = abs(downX - rightHandleX)

                        val pickedHandle = when {
                            vm.anim.isPlaying -> HANDLE_NONE
                            distLeft <= handleHitRadiusPx && distRight <= handleHitRadiusPx -> {
                                if (distLeft <= distRight) HANDLE_START else HANDLE_END
                            }
                            distLeft <= handleHitRadiusPx -> HANDLE_START
                            distRight <= handleHitRadiusPx -> HANDLE_END
                            else -> HANDLE_NONE
                        }

                        var movedBeyondSlop = false
                        var wasMultiTouch = false
                        var lastDistance = 0f
                        var lastCentroid = down.position
                        var lastScrubFrame = Int.MIN_VALUE

                        if (pickedHandle != HANDLE_NONE) {
                            draggingHandle = pickedHandle
                            previewStart = curStart
                            previewEnd = curEnd
                            hasActivePreview = true
                            liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            down.consume()

                            var lastHapticFrame = if (pickedHandle == HANDLE_START) curStart else curEnd
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                val c = pressed.firstOrNull { it.id == down.id } ?: pressed.first()
                                if (abs(c.position.x - downX) > slop) {
                                    movedBeyondSlop = true
                                }
                                val fw = vm.anim.frameWidthPx
                                val sc = vm.anim.scrollPx
                                if (pickedHandle == HANDLE_START) {
                                    val candidate = ((sc + c.position.x) / fw).roundToInt()
                                        .coerceIn(0, previewEnd)
                                    if (candidate != previewStart) {
                                        previewStart = candidate
                                        if (candidate != lastHapticFrame) {
                                            lastHapticFrame = candidate
                                            liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                } else {
                                    // 右手柄位于 (playEnd + 1) 边界, 反算闭区间末尾帧
                                    val boundary = ((sc + c.position.x) / fw).roundToInt()
                                    val candidate = (boundary - 1).coerceAtLeast(previewStart)
                                    if (candidate != previewEnd) {
                                        previewEnd = candidate
                                        if (candidate != lastHapticFrame) {
                                            lastHapticFrame = candidate
                                            liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                }
                                event.changes.forEach { it.consume() }
                            }

                            val commitStart = previewStart
                            val commitEnd = previewEnd
                            draggingHandle = HANDLE_NONE
                            hasActivePreview = false
                            if (movedBeyondSlop || commitStart != curStart || commitEnd != curEnd) {
                                vm.animationSetPlaybackRange(commitStart, commitEnd)
                            } else {
                                val now = SystemClock.uptimeMillis()
                                if (now - lastTapMs <= 300L && abs(downX - lastTapX) <= doubleTapSlopPx) {
                                    lastTapMs = 0L
                                    vm.animationResetAutoPlaybackRange()
                                    liveHaptics.value.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else {
                                    lastTapMs = now
                                    lastTapX = downX
                                }
                            }
                            continue
                        }

                        // 非手柄区域: 单指刷帧 + 音频擦洗, 双指捏合缩放平移, 双击重置自动范围
                        fun scrubAt(x: Float) {
                            val f = ((vm.anim.scrollPx + x) / vm.anim.frameWidthPx).toInt().coerceAtLeast(0)
                            if (f != lastScrubFrame) {
                                lastScrubFrame = f
                                vm.animationSeek(f)
                                vm.scrubAudioAtFrame(f)
                            }
                        }

                        scrubAt(downX)

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                wasMultiTouch = true
                                movedBeyondSlop = true
                                val p0 = pressed[0].position
                                val p1 = pressed[1].position
                                val centroid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                                val dx = p0.x - p1.x
                                val dy = p0.y - p1.y
                                val distance = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                                if (lastDistance > 0f) {
                                    val oldWidth = vm.anim.frameWidthPx
                                    val newWidth = (oldWidth * (distance / lastDistance).coerceIn(0.85f, 1.15f))
                                        .coerceIn(96f, 480f)
                                    val frameAtPivot = (vm.anim.scrollPx + centroid.x) / oldWidth
                                    vm.anim.scrollPx = (frameAtPivot * newWidth - centroid.x).coerceAtLeast(0f)
                                    vm.anim.frameWidthPx = newWidth
                                    vm.anim.scrollPx = (vm.anim.scrollPx - (centroid.x - lastCentroid.x))
                                        .coerceAtLeast(0f)
                                }
                                lastDistance = distance
                                lastCentroid = centroid
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            if (wasMultiTouch) {
                                lastDistance = 0f
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            val c = pressed.firstOrNull { it.id == down.id } ?: pressed.first()
                            if (abs(c.position.x - downX) > slop) {
                                movedBeyondSlop = true
                            }
                            scrubAt(c.position.x)
                            c.consume()
                        }

                        if (!wasMultiTouch && !movedBeyondSlop) {
                            val now = SystemClock.uptimeMillis()
                            if (now - lastTapMs <= 300L && abs(downX - lastTapX) <= doubleTapSlopPx) {
                                lastTapMs = 0L
                                vm.animationResetAutoPlaybackRange()
                                liveHaptics.value.performHapticFeedback(HapticFeedbackType.LongPress)
                            } else {
                                lastTapMs = now
                                lastTapX = downX
                            }
                        }
                    }
                }
            },
    ) {
        val first = ((scroll / frameW).toInt() - 2).coerceAtLeast(0)
        val last = ((scroll + size.width) / frameW).toInt() + 2

        // 播放区间高亮条 [activeStart..activeEnd]
        val rangeLeftX = activeStart * frameW - scroll
        val rangeRightX = (activeEnd + 1) * frameW - scroll
        val clippedLeft = rangeLeftX.coerceIn(0f, size.width)
        val clippedRight = rangeRightX.coerceIn(0f, size.width)
        if (clippedRight > clippedLeft) {
            val fillAlpha = if (isCustomRange || hasActivePreview) 0.16f else 0.09f
            val barAlpha = if (isCustomRange || hasActivePreview) 0.85f else 0.45f
            drawRect(
                color = Morandi.accent.copy(alpha = fillAlpha),
                topLeft = Offset(clippedLeft, 0f),
                size = Size(clippedRight - clippedLeft, size.height),
            )
            drawRoundRect(
                color = Morandi.accent.copy(alpha = barAlpha),
                topLeft = Offset(clippedLeft, rangeBarTopPx),
                size = Size(clippedRight - clippedLeft, rangeBarHeightPx),
                cornerRadius = CornerRadius(rangeBarHeightPx / 2f, rangeBarHeightPx / 2f),
            )
        }

        // 曝光循环段括弧: 顶部细线 + ×N 标记 (与播放区间高亮区分, 用 accentHi)
        for (c in vm.anim.cycles) {
            val cLeft = c.startFrame * frameW - scroll
            val cRight = (c.endFrame + 1) * frameW - scroll
            if (cRight < 0f || cLeft > size.width) continue
            val l = cLeft.coerceAtLeast(0f)
            val r = cRight.coerceAtMost(size.width)
            drawLine(
                color = Morandi.accentHi,
                start = Offset(l, 2f),
                end = Offset(r, 2f),
                strokeWidth = 2.5f,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Morandi.accentHi,
                start = Offset(cLeft.coerceIn(0f, size.width), 0f),
                end = Offset(cLeft.coerceIn(0f, size.width), 5f),
                strokeWidth = 2f,
            )
            drawLine(
                color = Morandi.accentHi,
                start = Offset(cRight.coerceIn(0f, size.width), 0f),
                end = Offset(cRight.coerceIn(0f, size.width), 5f),
                strokeWidth = 2f,
            )
            if (r - l > 34f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = "×${c.plays}",
                    topLeft = Offset(l + 3f, 4f),
                    style = cycleLabelStyle,
                    size = Size.Unspecified,
                )
            }
        }

        // 摄影机关键帧标记: 顶部小三角, 与循环段括弧区分
        for (key in vm.anim.cameraKeys) {
            val kx = key.time * frameW + frameW / 2f - scroll
            if (kx < -6f || kx > size.width + 6f) continue
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(kx - 4f, 0f)
                lineTo(kx + 4f, 0f)
                lineTo(kx, 6f)
                close()
            }
            drawPath(path, Morandi.accent.copy(alpha = 0.9f))
        }

        // 帧刻度与帧号 (1-based 显示)
        for (f in first..last) {
            if (f < 0) continue
            val screenX = f * frameW - scroll
            val inRange = f in activeStart..activeEnd
            val major = f == 0 || (f + 1) % 5 == 0
            val lineColor = if (major) {
                if (inRange) Morandi.subText else Morandi.subText.copy(alpha = 0.32f)
            } else {
                if (inRange) Morandi.border.copy(alpha = 0.85f) else Morandi.border.copy(alpha = 0.30f)
            }
            if (major || frameW > 26f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = (f + 1).toString(),
                    topLeft = Offset(screenX + 4f, rangeBarTopPx + rangeBarHeightPx + 1f),
                    style = if (inRange) inRangeStyle else outRangeStyle,
                    size = Size.Unspecified,
                )
            }
            val tickH = if (major) 6f else 4f
            drawLine(
                color = lineColor,
                start = Offset(screenX, size.height - tickH),
                end = Offset(screenX, size.height),
                strokeWidth = 1f,
            )
        }

        // 左右播放区间可拖拽括弧手柄
        val handleH = (size.height - rangeBarTopPx * 2f).coerceAtLeast(8f)
        val leftActive = draggingHandle == HANDLE_START
        val rightActive = draggingHandle == HANDLE_END

        if (rangeLeftX in (-handleVisualW * 2f)..(size.width + handleVisualW * 2f)) {
            val col = when {
                leftActive -> Morandi.accentHi
                isCustomRange -> Morandi.accent
                else -> Morandi.accent.copy(alpha = 0.65f)
            }
            drawRoundRect(
                color = col,
                topLeft = Offset(rangeLeftX - handleVisualW * 0.35f, rangeBarTopPx),
                size = Size(handleVisualW, handleH),
                cornerRadius = CornerRadius(handleCornerPx, handleCornerPx),
            )
            // 括弧顶底小横挑 (朝向区间内侧)
            drawLine(
                color = Color.White.copy(alpha = 0.85f),
                start = Offset(rangeLeftX + handleVisualW * 0.15f, rangeBarTopPx + handleH * 0.28f),
                end = Offset(rangeLeftX + handleVisualW * 0.15f, rangeBarTopPx + handleH * 0.72f),
                strokeWidth = 1.4f,
                cap = StrokeCap.Round,
            )
        }

        if (rangeRightX in (-handleVisualW * 2f)..(size.width + handleVisualW * 2f)) {
            val col = when {
                rightActive -> Morandi.accentHi
                isCustomRange -> Morandi.accent
                else -> Morandi.accent.copy(alpha = 0.65f)
            }
            drawRoundRect(
                color = col,
                topLeft = Offset(rangeRightX - handleVisualW * 0.65f, rangeBarTopPx),
                size = Size(handleVisualW, handleH),
                cornerRadius = CornerRadius(handleCornerPx, handleCornerPx),
            )
            drawLine(
                color = Color.White.copy(alpha = 0.85f),
                start = Offset(rangeRightX - handleVisualW * 0.15f, rangeBarTopPx + handleH * 0.28f),
                end = Offset(rangeRightX - handleVisualW * 0.15f, rangeBarTopPx + handleH * 0.72f),
                strokeWidth = 1.4f,
                cap = StrokeCap.Round,
            )
        }

        // 当前播放头圆点
        val headScreenX = vm.anim.currentTime * frameW + frameW / 2f - scroll
        if (headScreenX in -10f..(size.width + 10f)) {
            drawCircle(
                color = Morandi.accent,
                radius = headRadiusPx,
                center = Offset(headScreenX, size.height - headBottomOffsetPx),
            )
        }
    }
}
