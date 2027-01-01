// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components.transition

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.core.Page
import com.reverie.paint.ui.theme.Motion

/** 全屏页面尺寸不参与过渡。波纹接管时也不再叠加页面动画。 */
internal fun appPageTransition(
    from: Page,
    to: Page,
    waveManaged: Boolean,
    layoutDirection: LayoutDirection,
    maxTravelPx: Int,
): ContentTransform {
    val waveRoute = (from == Page.HOME || from == Page.CREATE) && to == Page.PAINTING ||
        from == Page.PAINTING && to == Page.HOME
    if (!Motion.enabled || from == to || (waveRoute && waveManaged)) {
        return ContentTransform(EnterTransition.None, ExitTransition.None, sizeTransform = null)
    }

    // FrontBufferPreviewOverlay 在首笔时按父容器尺寸创建缓冲。画布只能淡入淡出，缩放留给另一页。
    val enter = fadeIn(Motion.effects(165))
    val exit = fadeOut(Motion.effects(135))
    if (to == Page.PAINTING) {
        return ContentTransform(enter, exit + scaleOut(Motion.spatial(235), 1.025f), sizeTransform = null)
    }
    if (from == Page.PAINTING) {
        return ContentTransform(enter + scaleIn(Motion.spatial(285), 1.025f), exit, sizeTransform = null)
    }

    // 创建和回放从末端进入，返回时沿原路退回。限制大屏横移距离，保持两页相对运动一致。
    val forward = to != Page.HOME
    val sign = if (forward == (layoutDirection == LayoutDirection.Ltr)) 1 else -1
    val limit = maxTravelPx.coerceAtLeast(0)
    return ContentTransform(
        enter + slideInHorizontally(Motion.spatial(285)) { sign * minOf(it / 10, limit) },
        exit + slideOutHorizontally(Motion.spatial(285)) { -sign * minOf(it / 10, limit) },
        sizeTransform = null,
    )
}
