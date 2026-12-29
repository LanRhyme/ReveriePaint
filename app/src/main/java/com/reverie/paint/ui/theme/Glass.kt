/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.home.homeDockStyle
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
 * 降级时使用半透明底色和 RevoUI 的 `glassBorder` 微光描边。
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
    fun dockStyle(alpha: Float? = null): HazeStyle = homeDockStyle(Morandi.bg, Morandi.panel, alpha)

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
