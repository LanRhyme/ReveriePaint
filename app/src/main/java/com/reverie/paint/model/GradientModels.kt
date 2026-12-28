/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import com.reverie.paint.R

/**
 * 渐变形状类型
 */
enum class GradientType(val id: Int, val labelRes: Int) {
    LINEAR(0, R.string.gradient_type_linear),
    RADIAL(1, R.string.gradient_type_radial),
    CONICAL(2, R.string.gradient_type_angle),
    SYMMETRIC(3, R.string.gradient_type_symmetric),
    DIAMOND(4, R.string.gradient_type_diamond);

    companion object {
        fun fromId(id: Int): GradientType = entries.find { it.id == id } ?: LINEAR
    }
}

/**
 * 渐变边缘扩展/重复方式
 */
enum class GradientRepeat(val id: Int, val labelRes: Int) {
    NONE(0, R.string.gradient_repeat_none),
    LOOP(1, R.string.gradient_repeat_loop),
    MIRROR(2, R.string.gradient_repeat_mirror);

    companion object {
        fun fromId(id: Int): GradientRepeat = entries.find { it.id == id } ?: NONE
    }
}

/**
 * 预设渐变数据
 */
data class GradientPreset(
    val id: String,
    val nameRes: Int? = null,
    val nameStr: String? = null,
    val stops: List<GradientColorStop>,
    val isBuiltIn: Boolean = false,
)
