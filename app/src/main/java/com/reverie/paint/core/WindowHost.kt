/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import com.reverie.paint.model.UiAnimationSpeed

/** 只在所属窗口挂载期间接收主题、动效和系统栏更新。 */
internal interface WindowHost {
    fun applyTheme(
        context: Context,
        isDark: Boolean,
        accentColorHex: String,
        monetEnabled: Boolean,
        themeContrast: String,
        themeStyle: String,
        canvasBgColorHex: String,
        customAccent: Boolean = false,
    )

    fun applyCornerScale(scale: Float)

    fun applyAnimationSpeed(speed: UiAnimationSpeed)

    fun applyImmersive(enable: Boolean, extendToCutout: Boolean)
}
