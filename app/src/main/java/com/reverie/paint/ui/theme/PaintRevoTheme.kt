/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.isCurrentlyDark
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import top.reverienook.revo.ui.RevoContrast
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoPalette
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

/** 只包裹已迁移的子树，保留其余页面的 MaterialTheme 和触摸反馈 */
@Composable
internal fun PaintRevoTheme(vm: PaintViewModel, content: @Composable () -> Unit) {
    val style = paintRevoStyle(
        dark = vm.isCurrentlyDark(),
        primary = Theme.current.accent,
        cardRadius = Theme.corners.card,
        style = vm.themeStyle,
        contrast = vm.themeContrast,
        speed = vm.uiAnimationSpeed,
        blurEnabled = vm.blurBackground && RevoTheme.supportsBlur,
    )
    RevoTheme(style, content)
}

// AndroidWindowHost 已解析壁纸或手选种子，主色和卡片圆角都应直接传递
internal fun paintRevoStyle(
    dark: Boolean,
    primary: Color,
    cardRadius: Dp,
    style: String,
    contrast: String,
    speed: UiAnimationSpeed,
    blurEnabled: Boolean,
) = RevoStyle(
    dark = dark,
    primary = primary,
    radius = cardRadius,
    palette = when (style) {
        ThemeStyle.NEUTRAL_STUDIO -> RevoPalette.Neutral
        ThemeStyle.WARM_EARTHY -> RevoPalette.Earth
        ThemeStyle.VIBRANT_GLOW -> RevoPalette.Glow
        else -> RevoPalette.Morandi
    },
    contrast = when (contrast) {
        "SOFT" -> RevoContrast.Soft
        "HIGH" -> RevoContrast.High
        else -> RevoContrast.Standard
    },
    motion = when (speed) {
        UiAnimationSpeed.NORMAL -> RevoMotion.Smooth
        UiAnimationSpeed.FAST -> RevoMotion.Fast
        UiAnimationSpeed.OFF -> RevoMotion.Off
    },
    blurEnabled = blurEnabled,
)
