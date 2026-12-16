/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui

import android.content.Context
import android.os.Build
import com.reverie.paint.MainActivity
import com.reverie.paint.core.UiHost
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.buildThemeColors
import com.reverie.paint.ui.theme.getMonetColors
import com.reverie.paint.ui.theme.parseColor
import com.reverie.paint.ui.widget.CreationStatsWidgetHelper
import com.reverie.paint.ui.widget.RecentProjectWidgetHelper

/** UI 宿主的正式实现: 在 MainActivity 启动时注册到 core 的 UiHostRegistry。 */
object AndroidUiHost : UiHost {
    override fun applyTheme(
        context: Context,
        isDark: Boolean,
        accentColorHex: String,
        monetEnabled: Boolean,
        themeContrast: String,
        themeStyle: String,
        canvasBgColorHex: String,
    ) {
        val parsedAccent = parseColor(accentColorHex)
        val baseTheme = if (monetEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getMonetColors(
                context,
                isDark = isDark,
                fallbackAccent = parsedAccent,
                contrast = themeContrast,
                style = themeStyle,
            )
        } else {
            buildThemeColors(
                isDark = isDark,
                accent = parsedAccent,
                contrast = themeContrast,
                style = themeStyle,
            )
        }
        Theme.current = if (canvasBgColorHex.isNotBlank() && canvasBgColorHex != "DEFAULT") {
            try {
                baseTheme.copy(canvasBg = parseColor(canvasBgColorHex))
            } catch (_: Exception) {
                baseTheme
            }
        } else {
            baseTheme
        }
        MainActivity.applySystemBarsTheme(Theme.current, isDark)
    }

    override fun applyCornerScale(scale: Float) {
        Theme.cornerScale = scale
    }

    override fun applyAnimationSpeed(speed: UiAnimationSpeed) {
        Motion.currentSpeed = speed
    }

    override fun applyImmersive(enable: Boolean, extendToCutout: Boolean) {
        MainActivity.applyImmersive(enable, extendToCutout)
    }

    override fun refreshRecentProjectWidget(context: Context) {
        RecentProjectWidgetHelper.notifyAllWidgets(context)
    }

    override fun refreshCreationStatsWidget(context: Context) {
        CreationStatsWidgetHelper.notifyAllWidgets(context)
    }
}
