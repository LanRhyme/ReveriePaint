/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui

import android.content.Context
import android.os.Build
import com.reverie.paint.MainActivity
import com.reverie.paint.core.WindowHost
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.buildThemeColors
import com.reverie.paint.ui.theme.getMonetColors
import com.reverie.paint.ui.theme.parseColor

internal class AndroidWindowHost(private val activity: MainActivity) : WindowHost {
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
        activity.applySystemBarsTheme(Theme.current, isDark)
    }

    override fun applyCornerScale(scale: Float) {
        Theme.cornerScale = scale
    }

    override fun applyAnimationSpeed(speed: UiAnimationSpeed) {
        Motion.currentSpeed = speed
    }

    override fun applyImmersive(enable: Boolean, extendToCutout: Boolean) {
        activity.applyImmersive(enable, extendToCutout)
    }
}
