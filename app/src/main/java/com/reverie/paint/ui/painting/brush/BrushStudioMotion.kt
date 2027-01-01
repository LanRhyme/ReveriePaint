// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import top.reverienook.revo.ui.rememberRevoPosition

/** 已经可见的标签留在手指下面。只补足被裁掉的边缘，不把每次点击都滚到第一格。 */
internal fun brushTabScroll(current: Int, viewport: Int, start: Int, end: Int): Int {
    val here = current.coerceAtLeast(0)
    if (viewport <= 0 || end <= start) return here
    return when {
        start < here || end.toLong() - start >= viewport -> start.coerceAtLeast(0)
        end - here > viewport -> (end - viewport).coerceAtLeast(0)
        else -> here
    }
}

/** 工具区会因语言、字号换行。优先留出落笔空间，小窗口则不再缩短画纸。 */
internal fun scratchpadVisibleHeight(height: Int, travel: Int, minimum: Int, fraction: Float): Int {
    val full = height.coerceAtLeast(0)
    val distance = travel.coerceIn(0, full - minimum.coerceIn(0, full))
    val progress = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    return full - (distance * (1f - progress)).roundToInt()
}

/**
 * 画纸始终按展开尺寸测量，只改变可见区。上方控制栏和下方色板按正常布局跟随，
 * 关联原生试画板与双缓冲的 onSizeChanged 只接收真实尺寸变化。
 */
@Composable
internal fun Modifier.scratchpadViewport(expanded: Boolean): Modifier {
    val extent by rememberRevoPosition(
        if (expanded) 1f else 0f, tracking = false, durationMillis = 270, label = "scratchpadHeight",
    )
    return clipToBounds().layout { measurable, limits ->
        val full = if (limits.hasBoundedHeight) limits.maxHeight else limits.minHeight
        val child = measurable.measure(limits.copy(minHeight = full))
        val visible = scratchpadVisibleHeight(child.height, 80.dp.roundToPx(), 40.dp.roundToPx(), extent)
        layout(child.width, limits.constrainHeight(visible)) { child.place(0, 0) }
    }
}
