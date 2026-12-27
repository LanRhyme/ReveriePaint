// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.roundToInt

/** 主题风格标识, 持久化与引擎/UI 两侧共用 (纯常量, 不依赖 UI 主题实现)。 */
object ThemeStyle {
    const val MORANDI_TINTED = "MORANDI_TINTED"
    const val NEUTRAL_STUDIO = "NEUTRAL_STUDIO"
    const val WARM_EARTHY = "WARM_EARTHY"
    const val VIBRANT_GLOW = "VIBRANT_GLOW"
}

/** 全局 UI 圆角缩放范围 [MIN_CORNER_SCALE]..[MAX_CORNER_SCALE]。 */
const val MIN_CORNER_SCALE: Float = 0.0f
const val MAX_CORNER_SCALE: Float = 1.6f

/**
 * 界面动效速度档位：
 * - [NORMAL]: 标准 (1.0x / ~200ms)，保持莫兰迪柔和微动效
 * - [FAST]: 极速 (0.45x / ~90ms)，面板展开收起在 0.1s 以内，保障极速绘画心流
 * - [OFF]: 关闭 (0x / 瞬时)，彻底消除等待与重绘开销
 */
enum class UiAnimationSpeed(
    val id: String,
) {
    NORMAL("normal"),
    FAST("fast"),
    OFF("off"),
    ;

    companion object {
        fun fromId(id: String?): UiAnimationSpeed = entries.find { it.id == id } ?: NORMAL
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
