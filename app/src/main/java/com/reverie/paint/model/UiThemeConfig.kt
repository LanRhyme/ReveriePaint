/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/** 主题风格的持久化标识。 */
object ThemeStyle {
    const val MORANDI_TINTED = "MORANDI_TINTED"
    const val NEUTRAL_STUDIO = "NEUTRAL_STUDIO"
    const val ONE_UI = "ONE_UI"
    const val VIBRANT_GLOW = "VIBRANT_GLOW"

    internal fun fromId(id: String?): String = when (id) {
        "WARM_EARTHY" -> ONE_UI
        MORANDI_TINTED, NEUTRAL_STUDIO, ONE_UI, VIBRANT_GLOW -> id
        else -> MORANDI_TINTED
    }
}

/** 全局 UI 圆角缩放范围 [MIN_CORNER_SCALE]..[MAX_CORNER_SCALE]。 */
const val MIN_CORNER_SCALE: Float = 0.0f
const val MAX_CORNER_SCALE: Float = 1.6f

internal const val DEFAULT_ACCENT_HEX = "#879ED1"

internal val accentPresets =
    listOf(
        DEFAULT_ACCENT_HEX,
        "#768A5A",
        "#A8B490",
        "#BDB79A",
        "#BDA989",
        "#8A665A",
        "#BD8D8B",
        "#9D8BC9",
        "#625A8A",
    )

internal fun isAccentHex(hex: String): Boolean =
    hex.length == 7 && hex.startsWith('#') && (1..6).all { hex[it].digitToIntOrNull(16) != null }

/** 旧版只保存色值，非预设色来自自定义取色器。显式记录来源后允许自定义色与预设同值。 */
internal fun isCustomAccent(hex: String): Boolean = accentPresets.none { it.equals(hex, ignoreCase = true) }
