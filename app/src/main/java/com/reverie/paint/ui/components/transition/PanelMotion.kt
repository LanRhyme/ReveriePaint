// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components.transition

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.ui.theme.Motion

internal class PanelMotion(val enter: EnterTransition, val exit: ExitTransition)

/** 同一边缘的工具面板共用一条进退路径。面板增高时不会再从半个屏幕外滑入。 */
@Composable
internal fun rememberPanelMotion(edge: PanelEdge): PanelMotion {
    val travelPx = with(LocalDensity.current) { 26.dp.roundToPx() }
    return remember(edge, travelPx, Motion.currentSpeed) {
        if (!Motion.enabled) return@remember PanelMotion(EnterTransition.None, ExitTransition.None)
        val offset: (IntSize) -> IntOffset = { size ->
            when (edge) {
                PanelEdge.TOP -> IntOffset(0, -minOf(size.height / 2, travelPx))
                PanelEdge.BOTTOM -> IntOffset(0, minOf(size.height / 2, travelPx))
                PanelEdge.LEFT -> IntOffset(-minOf(size.width / 2, travelPx), 0)
                PanelEdge.RIGHT -> IntOffset(minOf(size.width / 2, travelPx), 0)
            }
        }
        PanelMotion(
            enter = Motion.fadeEnter() + slideIn(Motion.spatial(260), offset),
            exit = Motion.fadeExit() + slideOut(Motion.spatial(195), offset),
        )
    }
}
