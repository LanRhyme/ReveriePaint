// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.DockRect
import com.reverie.paint.model.workspace.Tabs
import com.reverie.paint.ui.theme.Motion
import kotlin.math.abs
import kotlin.math.roundToInt
import top.reverienook.revo.ui.rememberRevoPosition
import top.reverienook.revo.ui.revoPlacement

internal const val StudioTabPeriod = 245
private const val DockPeriod = 180

/** 与标签栏同寿命，不随活动面板的替换而重建。快速反向时用屏幕上的位置接续。 */
@Composable
internal fun Modifier.studioTabArrival(tabs: Tabs): Modifier {
    if (tabs.items.size < 2 || !Motion.enabled) return this
    val index = tabs.items.indexOf(tabs.active)
    val position by rememberRevoPosition(
        targetValue = index.toFloat(),
        tracking = tabs.active == DockItem.CANVAS,
        durationMillis = StudioTabPeriod,
        label = "studioActiveTab",
    )
    if (tabs.active == DockItem.CANVAS) return this
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer {
        // 只移动当前面板的内容。外框、命中区域和真实画布保持在工作区给出的坐标。
        val delta = (index - position).coerceIn(-1f, 1f)
        translationX = delta * minOf(size.width * .04f, 10.dp.toPx()) * if (rtl) -1f else 1f
        alpha = 1f - .32f * abs(delta)
    }
}

/** 只在离散停靠目标间平移、伸缩提示框。分隔条、浮窗缩放和脱离吸附继续跟手。 */
@Composable
internal fun Modifier.dockHighlight(
    frame: StudioFrame,
    rect: DockRect,
    z: Float,
    color: Color,
): Modifier {
    if (!Motion.enabled) return studioAt(frame, rect, z).clipToBounds().background(color)
    val origin = frame.origin(rect)
    val extent by animateIntSizeAsState(
        IntSize((rect.w * frame.scale).roundToInt(), (rect.h * frame.scale).roundToInt()),
        animationSpec = Motion.spatial(DockPeriod, visibilityThreshold = IntSize(1, 1)),
        label = "studioDockExtent",
    )
    return absoluteOffset { origin }.zIndex(z)
        .revoPlacement(durationMillis = DockPeriod)
        .layout { measurable, limits ->
            // 边线和标签按当前帧的宽高布局。只裁切最终尺寸会让贴边线在过渡中脱离底色。
            val (w, h) = limits.constrain(extent)
            val child = measurable.measure(Constraints.fixed(w, h))
            layout(w, h) { child.place(0, 0) }
        }
        .clipToBounds().background(color)
}
