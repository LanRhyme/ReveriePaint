// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.BrushPanelViewMode
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoTheme

private object BrushMarker
private object BrushProperties
private data class StrokeSlot(val id: String)

/** 分组、笔刷和快捷浮条各有自己的宿主。只有可见的选中项绘制底色，滚动时不会追赶列表。 */
@Composable
internal fun BoxScope.BrushSelection(
    host: RevoFlightScope,
    slot: Any,
    shape: Shape,
    opacity: Float,
    borderWidth: Dp = 0.dp,
    borderOpacity: Float = 1f,
) {
    val accent = RevoTheme.colors.accent
    val edge = if (borderWidth > 0.dp) Modifier.border(borderWidth, accent.copy(alpha = borderOpacity), shape)
    else Modifier
    Box(
        with(host) {
            Modifier.matchParentSize().flightItem(BrushMarker, slot, durationMillis = 235, arcHeight = 3.dp)
                .background(accent.copy(alpha = opacity), shape).then(edge)
        },
    )
}

/** 只移动缩略图，文字、星标和触摸区域始终位于新排版。属性页和旧列表重叠时只保留一个图层。 */
@Composable
internal fun Modifier.brushThumb(
    host: RevoFlightScope,
    id: String,
    mode: BrushPanelViewMode?,
    active: Boolean,
): Modifier {
    if (!active) return drawWithContent { }
    return with(host) {
        this@brushThumb.flightItem(id, slot = mode ?: BrushProperties, durationMillis = 295, arcHeight = 7.dp)
    }
}

@Composable
internal fun Modifier.brushStroke(host: RevoFlightScope, id: String, mode: BrushPanelViewMode): Modifier =
    with(host) { this@brushStroke.flightItem(StrokeSlot(id), slot = mode, durationMillis = 245) }
