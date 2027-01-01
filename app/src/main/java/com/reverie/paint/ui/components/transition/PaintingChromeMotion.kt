/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components.transition

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * 绘画页边缘工具栏/顶栏的丝滑错峰入场进度 (0f -> 1f)。
 *
 * 仅驱动图层阶段属性, 避免触发布局重算或浮窗尺寸测算抖动; 自动适配标准 / 极速 / 关闭三档动效。
 */
@Composable
fun rememberChromeEntranceProgress(
    revealed: Boolean,
    delayMs: Int = 0,
): State<Float> {
    val speed = Motion.currentSpeed
    val anim = remember { Animatable(if (revealed && speed == UiAnimationSpeed.OFF) 1f else 0f) }
    LaunchedEffect(revealed, speed, delayMs) {
        val target = if (revealed) 1f else 0f
        if (speed == UiAnimationSpeed.OFF || anim.value == target) {
            anim.snapTo(target)
            return@LaunchedEffect
        }
        // 只给首次入场错峰，半途反向时直接接回当前位置。
        if (revealed && anim.value == 0f) {
            delay(if (speed == UiAnimationSpeed.FAST) delayMs / 2L else delayMs.toLong())
        }
        anim.animateTo(target, Motion.spatial(if (revealed) 285 else 205))
    }
    return anim.asState()
}

/**
 * 按面板所贴屏幕边缘做轻柔滑入 + 微缩放 + 淡入 (纯 graphicsLayer 阶段读值, 零重组)。
 */
fun Modifier.paintingChromeEntrance(
    progress: State<Float>,
    edge: PanelEdge,
    distance: Dp = 22.dp,
    initialScale: Float = 0.97f,
): Modifier = graphicsLayer {
    val p = progress.value
    alpha = p.coerceIn(0f, 1f)
    if (abs(1f - p) > 0.001f) {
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
