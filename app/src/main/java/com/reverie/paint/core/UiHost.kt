/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import com.reverie.paint.model.UiAnimationSpeed

/**
 * core 层对 UI 侧的有限回调: 主题/圆角/动效应用、沉浸式系统栏与桌面小组件刷新。
 *
 * 由 UI 层实现并注册到 [UiHostRegistry] (MainActivity 启动时安装),
 * 避免顺序颠倒成 core -> ui/MainActivity 的反向依赖。
 */
interface UiHost {
    fun applyTheme(
        context: Context,
        isDark: Boolean,
        accentColorHex: String,
        monetEnabled: Boolean,
        themeContrast: String,
        themeStyle: String,
        canvasBgColorHex: String,
    )

    fun applyCornerScale(scale: Float)

    fun applyAnimationSpeed(speed: UiAnimationSpeed)

    fun applyImmersive(enable: Boolean, extendToCutout: Boolean)

    fun refreshRecentProjectWidget(context: Context)

    fun refreshCreationStatsWidget(context: Context)
}

object UiHostRegistry {
    @Volatile
    var host: UiHost? = null
}
