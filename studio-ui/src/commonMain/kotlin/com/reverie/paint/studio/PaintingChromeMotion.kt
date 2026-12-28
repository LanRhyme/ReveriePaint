/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PanelEdge
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.abs

/** The canvas host opens this gate after the wave has cleared the viewport. */
val LocalCanvasChromeRevealed = compositionLocalOf { true }

internal val ChromeSlideDistance = 26.dp

@Stable
data class PaintingChromeEntrance(
    val topBar: State<Float>,
    val toolRail: State<Float>,
    val sliderRail: State<Float>,
)

@Composable
fun rememberPaintingChromeEntrance(revealed: Boolean): PaintingChromeEntrance {
    val motion = RevoTheme.motion
    val top = rememberChromeEntranceProgress(revealed, motion, 0)
    val tools = rememberChromeEntranceProgress(revealed, motion, 45)
    val sliders = rememberChromeEntranceProgress(revealed, motion, 85)
    return remember(top, tools, sliders) { PaintingChromeEntrance(top, tools, sliders) }
}

/**
 * 绘画页边缘工具栏/顶栏的丝滑错峰入场进度 (0f -> 1f)。
 *
 * 仅驱动图层阶段属性, 避免触发布局重算或浮窗尺寸测算抖动; 自动适配标准 / 极速 / 关闭三档动效。
 */
@Composable
private fun rememberChromeEntranceProgress(
    revealed: Boolean,
    motion: RevoMotion,
    delayMs: Int,
): State<Float> {
    val anim = remember { Animatable(if (revealed && motion == RevoMotion.Off) 1f else 0f) }
    LaunchedEffect(revealed, motion) {
        if (!revealed) {
            if (motion == RevoMotion.Off || anim.value == 0f) {
                anim.snapTo(0f)
            } else {
                anim.animateTo(0f, motion.exitTween(140))
            }
            return@LaunchedEffect
        }
        if (motion == RevoMotion.Off) {
            anim.snapTo(1f)
        } else {
            val stagger = if (motion == RevoMotion.Fast) delayMs / 2 else delayMs
            // Keep the hold and the spring on the same frame clock. A wall-clock delay can
            // resume on a worker while an offscreen Compose scene is dispatching its next frame.
            if (stagger > 0) anim.animateTo(anim.value, snap(delayMillis = stagger))
            anim.animateTo(1f, motion.enterSpring())
        }
    }
    return anim.asState()
}

/**
 * 按面板所贴屏幕边缘做轻柔滑入 + 微缩放 + 淡入 (纯 graphicsLayer 阶段读值, 零重组)。
 */
fun Modifier.paintingChromeEntrance(
    progress: State<Float>,
    edge: PanelEdge,
    distance: Dp = ChromeSlideDistance,
    initialScale: Float = 0.94f,
    origin: TransformOrigin = TransformOrigin.Center,
): Modifier = graphicsLayer {
    val p = progress.value
    alpha = p.coerceIn(0f, 1f)
    if (abs(1f - p) > 0.001f) {
        transformOrigin = origin
        val inv = 1f - p
        val offsetPx = distance.toPx() * inv
        when (edge) {
            PanelEdge.TOP -> translationY = -offsetPx
            PanelEdge.BOTTOM -> translationY = offsetPx
            PanelEdge.LEFT -> translationX = -offsetPx
            PanelEdge.RIGHT -> translationX = offsetPx
        }
        val s = initialScale + (1f - initialScale) * p
        scaleX = s
        scaleY = s
    }
}
