/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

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
