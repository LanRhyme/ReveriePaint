/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 主页 Shader 动态艺术背景预设。
 */
enum class HomeShaderPreset(val key: String) {
    /** 水彩流体极光：提取当前焦点画作色彩，呈现柔和液体晕染 */
    WATERCOLOR_AURORA("WATERCOLOR_AURORA"),

    /** 柔焦星尘：深邃/清透氛围光斑搭配缓速漂浮微光粒子 */
    SOFT_STARDUST("SOFT_STARDUST"),

    /** 纸纹波光：细腻冷压画纸肌理配合慢速斜向光波 */
    PAPER_RIPPLE("PAPER_RIPPLE"),
    ;

    companion object {
        fun fromKey(key: String?): HomeShaderPreset =
            entries.firstOrNull { it.key == key } ?: WATERCOLOR_AURORA
    }
}
