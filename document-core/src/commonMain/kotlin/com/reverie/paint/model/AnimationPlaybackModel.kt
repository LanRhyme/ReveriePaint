/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.roundToInt

/** 动画播放模式: 循环 / 往返 / 单次 */
enum class AnimationPlaybackMode {
    LOOP,
    PING_PONG,
    ONCE;

    fun nextMode() = when (this) {
        LOOP -> PING_PONG
        PING_PONG -> ONCE
        ONCE -> LOOP
    }
}

/** 时间轴视图模式: 底栏 / 翻页书 / 多轨时间轴 / X-sheet 摄影表 */
enum class TimelineViewMode {
    BAR,
    FLIPBOOK,
    TIMELINE,
    XSHEET,
}

/** 单步播放推进计算结果 */
data class PlaybackStepResult(
    val nextFrame: Int,
    val nextDirection: Int,
    val shouldStop: Boolean,
    val wrapped: Boolean,
)

/** 纯 Kotlin 动画播放范围与逐帧推进逻辑 */
object AnimationPlaybackModel {
    /** 播放代理帧长边上限: 预览用降采样分辨率, 暂停后恢复全分辨率 */
    const val PROXY_LONG_EDGE = 1280

    /**
     * 计算播放代理帧尺寸: 长边不超过 [longEdgeCap], 保持文档宽高比, 绝不放大。
     * 非法输入 (<=0) 返回 1x1, 保证调用方拿到的尺寸永远可分配。
     */
    fun proxySize(docW: Int, docH: Int, longEdgeCap: Int = PROXY_LONG_EDGE): Pair<Int, Int> {
        val w = docW.coerceAtLeast(1)
        val h = docH.coerceAtLeast(1)
        val cap = longEdgeCap.coerceAtLeast(1)
        val longEdge = maxOf(w, h)
        if (longEdge <= cap) return w to h
        return if (w >= h) {
            cap to maxOf(1, (h.toFloat() * cap / w).roundToInt())
        } else {
            maxOf(1, (w.toFloat() * cap / h).roundToInt()) to cap
        }
    }
    /**
     * 根据所有非空轨道的关键帧与末帧保持时长计算自动播放区间 (闭区间)。
     * 无非空轨道时回退到 `0..maxOf(0, fallbackLength - 1)`。
     */
    fun computeAutoPlaybackRange(
        keyframeCache: Map<Int, List<Int>>,
        lastFrameHold: Map<Int, Int>,
        fallbackLength: Int,
    ): IntRange {
        var minStart = Int.MAX_VALUE
        var maxEnd = Int.MIN_VALUE
        var hasAnyKeyframe = false

        for ((layer, times) in keyframeCache) {
            if (times.isEmpty()) continue
            var trackMin = Int.MAX_VALUE
            var trackMax = Int.MIN_VALUE
            for (t in times) {
                val safeT = t.coerceAtLeast(0)
                if (safeT < trackMin) trackMin = safeT
                if (safeT > trackMax) trackMax = safeT
            }
            val hold = (lastFrameHold[layer] ?: 1).coerceAtLeast(1)
            val trackEnd = trackMax + hold - 1
            if (trackMin < minStart) minStart = trackMin
            if (trackEnd > maxEnd) maxEnd = trackEnd
            hasAnyKeyframe = true
        }

        if (!hasAnyKeyframe) {
            val end = maxOf(0, fallbackLength - 1)
            return 0..end
        }
        val end = maxOf(minStart, maxEnd)
        return minStart..end
    }

    /**
     * 计算播放时的下一帧位置与方向。
     */
    fun stepPlaybackFrame(
        current: Int,
        start: Int,
        end: Int,
        mode: AnimationPlaybackMode,
        direction: Int,
    ): PlaybackStepResult {
        if (start >= end) {
            return PlaybackStepResult(
                nextFrame = start,
                nextDirection = 1,
                shouldStop = true,
                wrapped = false,
            )
        }

        return when (mode) {
            AnimationPlaybackMode.LOOP -> {
                if (current >= end || current < start) {
                    PlaybackStepResult(
                        nextFrame = start,
                        nextDirection = 1,
                        shouldStop = false,
                        wrapped = current >= end,
                    )
                } else {
                    PlaybackStepResult(
                        nextFrame = current + 1,
                        nextDirection = 1,
                        shouldStop = false,
                        wrapped = false,
                    )
                }
            }

            AnimationPlaybackMode.ONCE -> {
                if (current >= end) {
                    PlaybackStepResult(
                        nextFrame = end,
                        nextDirection = 1,
                        shouldStop = true,
                        wrapped = false,
                    )
                } else {
                    val next = if (current < start) start else current + 1
                    PlaybackStepResult(
                        nextFrame = next,
                        nextDirection = 1,
                        shouldStop = false,
                        wrapped = false,
                    )
                }
            }

            AnimationPlaybackMode.PING_PONG -> {
                val dir = if (direction < 0) -1 else 1
                when {
                    current < start -> PlaybackStepResult(
                        nextFrame = start,
                        nextDirection = 1,
                        shouldStop = false,
                        wrapped = false,
                    )

                    current > end -> PlaybackStepResult(
                        nextFrame = end,
                        nextDirection = -1,
                        shouldStop = false,
                        wrapped = false,
                    )

                    dir > 0 -> {
                        if (current >= end) {
                            PlaybackStepResult(
                                nextFrame = (end - 1).coerceAtLeast(start),
                                nextDirection = -1,
                                shouldStop = false,
                                wrapped = false,
                            )
                        } else {
                            PlaybackStepResult(
                                nextFrame = current + 1,
                                nextDirection = 1,
                                shouldStop = false,
                                wrapped = false,
                            )
                        }
                    }

                    else -> {
                        if (current <= start) {
                            PlaybackStepResult(
                                nextFrame = (start + 1).coerceAtMost(end),
                                nextDirection = 1,
                                shouldStop = false,
                                wrapped = true,
                            )
                        } else {
                            PlaybackStepResult(
                                nextFrame = current - 1,
                                nextDirection = -1,
                                shouldStop = false,
                                wrapped = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
