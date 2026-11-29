/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint

/** 设备是否支持真实背景模糊（RenderEffect 需 API 31+） */
val deviceSupportsBlur: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * 玻璃拟态统一样式工厂。全 app 浮层只允许经此创建 [HazeStyle]，
 * 保证 blurRadius / noiseFactor / 色调全局一致。
 *
 * 降级：调用方 gating `vm.blurBackground && hazeState != null` 之外，
 * 不支持设备已在 PaintViewModel 单点强制关闭（见 syncSettingsFromPrefs），
 * 走实色半透明 + [glassBorder] 的质感降级路径。
 */
object Glass {
    val blurRadius = 24.dp
    private const val noiseFactor = 0.02f

    /** 浮层条：顶栏/工具滑轨/侧栏大面板/底部栏 */
    @Composable
    fun barStyle(alpha: Float = 0.90f): HazeStyle = style(alpha)

    /** 弹出层：对话框/浮动弹窗，更透更虚 */
    @Composable
    fun popupStyle(alpha: Float = 0.88f): HazeStyle = style(alpha)

    /** 主页悬浮胶囊/底栏：兼顾可读性与真实背景模糊的磨砂玻璃 */
    @Composable
    fun dockStyle(alpha: Float? = null): HazeStyle {
        val isDark = Morandi.panel.luminance() < 0.5f
        val effectiveAlpha = (alpha ?: if (isDark) 0.60f else 0.68f).coerceIn(0.05f, 0.96f)
        val bg = Morandi.bg
        val tintColor = Morandi.panel.copy(alpha = effectiveAlpha)
        return remember(bg, tintColor) {
            HazeStyle(
                backgroundColor = bg,
                tint = HazeTint(tintColor),
                blurRadius = 26.dp,
                noiseFactor = 0.03f,
            )
        }
    }

    @Composable
    private fun style(alpha: Float): HazeStyle {
        val c = Morandi.panel.copy(alpha = alpha.coerceIn(0.05f, 0.96f))
        return remember(c) {
            HazeStyle(
                backgroundColor = c,
                tint = HazeTint(c),
                blurRadius = blurRadius,
                noiseFactor = noiseFactor,
            )
        }
    }
}

/**
 * 主页同款微光感玻璃描边画刷：上缘柔和受光高光 -> 下缘微弱收边。
 */
fun glassRimBrush(isDark: Boolean): Brush = if (isDark) {
    Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.20f),
            Color.White.copy(alpha = 0.05f),
        ),
    )
} else {
    Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.72f),
            Color.Black.copy(alpha = 0.08f),
        ),
    )
}

/**
 * 方向性微光玻璃描边：复刻主页底栏/卡片的 0.75dp 极细渐变微光边缘。
 */
@Composable
fun Modifier.glassBorder(shape: Shape): Modifier {
    val isDark = Morandi.panel.luminance() < 0.5f
    val rimBrush = remember(isDark) { glassRimBrush(isDark) }
    return this.drawWithContent {
        drawContent()
        val strokePx = 0.75.dp.toPx().coerceAtLeast(1f)
        val outline = shape.createOutline(size, layoutDirection, this)
        drawOutline(
            outline = outline,
            brush = rimBrush,
            style = Stroke(width = strokePx),
        )
    }
}
