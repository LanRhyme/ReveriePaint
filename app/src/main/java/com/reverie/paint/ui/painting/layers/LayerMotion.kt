// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import top.reverienook.revo.ui.rememberRevoPosition

/** 手指拖动时直接显示采样位置。松手、取消及另一行打开时都交给同一个弹簧收尾。 */
@Composable
internal fun rememberLayerDrawerPosition(revealed: Boolean, widthPx: Int, swipePx: Float): State<Float> {
    val tracking = swipePx.isFinite()
    val rest = if (revealed) -widthPx.coerceAtLeast(0).toFloat() else 0f
    return rememberRevoPosition(
        targetValue = if (tracking) swipePx else rest,
        tracking = tracking,
        durationMillis = 215,
        visibilityThreshold = 0.5f,
        label = "layerDrawer",
    )
}
