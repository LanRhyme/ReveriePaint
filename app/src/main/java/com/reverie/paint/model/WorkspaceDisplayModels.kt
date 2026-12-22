/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.max
import kotlin.math.roundToInt

/** Once per setup revision, independent of the build number or automatic update checks. */
internal enum class WorkspaceSetupStage {
    FIRST_RUN, UPGRADE, DONE;

    companion object {
        fun fromPrefs(previouslySetUp: Boolean, completed: Boolean) = when {
            completed -> DONE
            previouslySetUp -> UPGRADE
            else -> FIRST_RUN
        }
    }
}

/**
 * 全局 UI 与字体缩放边界/步进规范。
 */
object AppScaleConfig {
    const val UI_MIN = 0.80f
    const val UI_MAX = 1.25f
    const val FONT_MIN = 0.85f
    const val FONT_MAX = 1.30f
    const val STEP = 0.05f

    fun sanitizeUiScale(scale: Float): Float = snapStep(scale, UI_MIN, UI_MAX)

    fun sanitizeFontScale(scale: Float): Float = snapStep(scale, FONT_MIN, FONT_MAX)

    private fun snapStep(raw: Float, minVal: Float, maxVal: Float): Float {
        if (raw.isNaN() || raw.isInfinite()) return 1.0f
        val clamped = raw.coerceIn(minVal, maxVal)
        return ((clamped / STEP).roundToInt() * STEP).coerceIn(minVal, maxVal)
    }
}

/**
 * 首页默认入口模式：画室主页 / 画廊 / 隐藏主页。
 */
enum class HomeEntryMode(val id: Int) {
    STUDIO(0),
    GALLERY(1),
    HIDDEN(2),
    ;

    val studioHomeVisible: Boolean
        get() = this != HIDDEN

    val defaultTab: Int
        get() = if (this == STUDIO) 0 else 1

    // Setup only changes visibility. Do not replace an existing Gallery start tab with Studio.
    internal fun withHomeVisible(visible: Boolean): HomeEntryMode = when {
        !visible -> HIDDEN
        this == HIDDEN -> STUDIO
        else -> this
    }

    fun sanitizeSelectedTab(tab: Int): Int {
        val clamped = tab.coerceIn(0, 2)
        return if (this == HIDDEN && clamped == 0) 1 else clamped
    }

    fun backTargetTab(): Int = if (this == STUDIO) 0 else 1

    companion object {
        fun fromPrefs(studioHomeVisible: Boolean, defaultTab: Int): HomeEntryMode = when {
            !studioHomeVisible -> HIDDEN
            defaultTab == 0 -> STUDIO
            else -> GALLERY
        }

        fun fromId(id: Int): HomeEntryMode =
            entries.firstOrNull { it.id == id } ?: STUDIO
    }
}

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

/**
 * 绘画界面快捷滑块视觉风格：经典线条 / 胶囊圆钮 / 填充胶囊 / CapyCanvas。
 */
enum class QuickSliderStyle(val id: String) {
    CLASSIC("CLASSIC"),
    PILL_KNOB("PILL_KNOB"),
    PILL_FILL("PILL_FILL"),
    CAPY("CAPY"),
    ;

    companion object {
        // Spring overshoot must not reach either layout or the rounded outline.
        fun safeThumbDimension(dp: Float): Float = if (dp.isFinite() && dp > 0f) dp else 0f

        fun fromId(raw: String?): QuickSliderStyle =
            entries.firstOrNull { it.id == raw } ?: CLASSIC
    }
}
