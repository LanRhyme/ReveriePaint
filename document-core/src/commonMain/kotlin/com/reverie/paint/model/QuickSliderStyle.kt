// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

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
