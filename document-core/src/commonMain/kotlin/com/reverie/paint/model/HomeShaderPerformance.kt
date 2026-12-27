// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.max

/**
 * 主页动态背景性能评估与运行时掉帧保护纯逻辑。
 */
object HomeShaderPerfPolicy {
    const val WARMUP_FRAMES = 8
    const val WINDOW_SIZE = 36
    const val SLOW_FRAME_TRIGGER_COUNT = 12
    const val CONSECUTIVE_SLOW_TRIGGER = 8
    const val PRECHECK_MIN_SAMPLES = 10
    const val PRECHECK_MAX_SLOW_SAMPLES = 3

    fun slowFrameThresholdMs(expectedFrameMs: Float): Float =
        max(28f, expectedFrameMs.coerceIn(6f, 20f) * 1.85f)

    fun isDeviceCapableForDefaultShader(
        totalMemoryMb: Long,
        cpuCores: Int,
        isLowRamDevice: Boolean,
        isPowerSaveMode: Boolean,
        maxDisplayEdgePx: Int,
        sdkInt: Int,
    ): Boolean {
        if (isLowRamDevice || isPowerSaveMode) return false
        if (totalMemoryMb in 1L until 4096L) return false
        if (cpuCores in 1..4) return false
        if (sdkInt >= 33 && maxDisplayEdgePx >= 2400 && totalMemoryMb in 1L..6144L) return false
        return true
    }

    fun evaluatePrecheckSamples(
        frameIntervalsMs: List<Float>,
        expectedFrameMs: Float,
    ): Boolean {
        if (frameIntervalsMs.size < PRECHECK_MIN_SAMPLES) return true
        val samples = frameIntervalsMs.drop(2)
        if (samples.isEmpty()) return true
        val threshold = slowFrameThresholdMs(expectedFrameMs)
        val slowCount = samples.count { it > threshold }
        val avg = samples.sum() / samples.size
        return slowCount < PRECHECK_MAX_SLOW_SAMPLES && avg <= expectedFrameMs.coerceIn(6f, 20f) * 1.65f
    }
}

/**
 * 滑动窗口帧率看门狗：在动态底景运行时检测持续性掉帧。
 */
class ShaderFrameWatchdog(
    expectedFrameMs: Float = 16.67f,
) {
    private val thresholdMs = HomeShaderPerfPolicy.slowFrameThresholdMs(expectedFrameMs)
    private var totalObserved = 0
    private var consecutiveSlow = 0
    private val window = BooleanArray(HomeShaderPerfPolicy.WINDOW_SIZE)
    private var windowCursor = 0
    private var windowCount = 0
    private var windowSlowCount = 0

    fun recordFrameMs(frameDeltaMs: Float): Boolean {
        if (frameDeltaMs <= 0f || frameDeltaMs.isNaN()) return false
        totalObserved++
        if (totalObserved <= HomeShaderPerfPolicy.WARMUP_FRAMES) {
            return false
        }
        val isSlow = frameDeltaMs > thresholdMs
        consecutiveSlow = if (isSlow) consecutiveSlow + 1 else 0

        if (windowCount == window.size) {
            if (window[windowCursor]) {
                windowSlowCount--
            }
        } else {
            windowCount++
        }
        window[windowCursor] = isSlow
        if (isSlow) windowSlowCount++
        windowCursor = (windowCursor + 1) % window.size

        return consecutiveSlow >= HomeShaderPerfPolicy.CONSECUTIVE_SLOW_TRIGGER ||
            windowSlowCount >= HomeShaderPerfPolicy.SLOW_FRAME_TRIGGER_COUNT
    }

    fun reset() {
        totalObserved = 0
        consecutiveSlow = 0
        window.fill(false)
        windowCursor = 0
        windowCount = 0
        windowSlowCount = 0
    }
}
