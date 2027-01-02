/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.isCurrentlyDark
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import top.reverienook.revo.ui.RevoColors
import top.reverienook.revo.ui.RevoContrast
import top.reverienook.revo.ui.RevoPalette
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

/** 为使用 Material 正文字体的设置和表单提供应用色板。 */
@Composable
internal fun PaintRevoTheme(vm: PaintViewModel, content: @Composable () -> Unit) {
    PaintRevoTheme(paintRevoStyle(vm), content)
}

@Composable
internal fun PaintRevoTheme(style: RevoStyle, content: @Composable () -> Unit) {
    RevoTheme(style) {
        val base = RevoTheme.colors
        val app = Theme.current
        val colors = remember(base, app) { base.withPaintSurfaces(app) }
        // 始终保留同一层 Provider，切换风格时不重建正在显示的页面。
        CompositionLocalProvider(RevoPaletteCompat.LOCAL_COLORS provides colors, content = content)
    }
}

/** 只替换库中没有的表面色板，保留 RevoUI 已解析的强调色及其前景色。 */
internal fun RevoColors.withPaintSurfaces(app: AppColors): RevoColors {
    if (app.style != ThemeStyle.ONE_UI) return this
    return copy(
        bg = app.bg,
        panel = app.panel,
        panelHi = app.panelHi,
        text = app.text,
        subText = app.subText,
        icon = app.icon,
        border = app.border,
        hairline = app.hairline,
    )
}

// 页面和弹窗共用窗口解析的样式，根节点保留绘画界面行高，嵌套控件无需重复建主题。
internal val LocalPaintRevoStyle = compositionLocalOf { RevoStyle() }

@Composable
internal fun PaintRevoTheme(content: @Composable () -> Unit) {
    val style = LocalPaintRevoStyle.current
    if (RevoTheme.current == style) {
        content()
    } else {
        val textStyle = LocalTextStyle.current
        PaintRevoTheme(style) {
            CompositionLocalProvider(LocalTextStyle provides textStyle, content = content)
        }
    }
}

@Composable
internal fun paintRevoStyle(vm: PaintViewModel) = paintRevoStyle(
    dark = vm.isCurrentlyDark(),
    primary = Theme.current.accent,
    cardRadius = Theme.corners.card,
    style = vm.themeStyle,
    contrast = vm.themeContrast,
    speed = vm.uiAnimationSpeed,
    blurEnabled = vm.blurBackground && RevoTheme.supportsBlur,
)

// AndroidWindowHost 已解析壁纸、预设或自定义颜色，主色和卡片圆角都应直接传递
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
        // 选用接近的 Material 基色，控件的表面色由 withPaintSurfaces 对齐。
        ThemeStyle.ONE_UI -> if (dark) RevoPalette.Neutral else RevoPalette.Glow
        ThemeStyle.VIBRANT_GLOW -> RevoPalette.Glow
        else -> RevoPalette.Morandi
    },
    contrast = when (contrast) {
        "SOFT" -> RevoContrast.Soft
        "HIGH" -> RevoContrast.High
        else -> RevoContrast.Standard
    },
    motion = speed.revoMotion,
    blurEnabled = blurEnabled,
)
