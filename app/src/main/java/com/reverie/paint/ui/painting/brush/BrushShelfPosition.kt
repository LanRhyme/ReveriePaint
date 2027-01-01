// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.model.BrushPanelViewMode

internal val BrushPanelViewMode.columns: Int get() = if (isGrid) gridColumns else 1

/** 原生序号不会跟着列表排序改变。定位和缩略图交接必须命中同一支笔。 */
internal fun List<BrushPresetInfo>.brushAtNativeIndex(index: Int): BrushPresetInfo? =
    getOrNull(index)?.takeIf { it.index == index } ?: firstOrNull { it.index == index }

/** 只在用户切换视图时取一次可见项。保留当前笔刷的纵向位置，屏外选中项不能带走视口。 */
internal data class BrushShelfAnchor(val index: Int, val offset: Int)

internal fun brushShelfAnchor(
    mode: BrushPanelViewMode,
    firstIndex: Int,
    firstOffset: Int,
    selectedIndex: Int?,
    selectedTop: Int,
    selectedHeight: Int,
    viewportHeight: Int,
): BrushShelfAnchor {
    val visible = selectedIndex != null && selectedIndex >= 0 && selectedHeight > 0 && viewportHeight > 0 &&
        selectedTop < viewportHeight && selectedTop > -selectedHeight
    val index = selectedIndex?.takeIf { visible } ?: firstIndex.coerceAtLeast(0)
    val row = index - index % mode.columns
    // requestScrollToItem 的正偏移表示已滚过的距离，负偏移将目标行留在视口中间。
    val offset = if (visible) {
        -selectedTop.coerceIn(0, (viewportHeight - selectedHeight).coerceAtLeast(0))
    } else firstOffset.coerceAtLeast(0)
    return BrushShelfAnchor(row, if (row == 0) offset.coerceAtLeast(0) else offset)
}

/** 完整可见时静止。空间比单格还小时优先露出起点，避免两端反复拉扯。 */
internal fun brushRevealDelta(start: Int, size: Int, viewportStart: Int, viewportEnd: Int): Int {
    if (size <= 0 || viewportEnd <= viewportStart) return 0
    val lastStart = (viewportEnd - size).coerceAtLeast(viewportStart)
    return start - start.coerceIn(viewportStart, lastStart)
}

/** 折叠时没有列表可量。按同一组格宽、间隔和内边距提前定位，展开首帧就能交接选中的图。 */
internal fun collapsedBrushAnchor(
    selected: Int,
    firstIndex: Int,
    firstOffset: Int,
    cell: Int,
    gap: Int,
    viewport: Int,
): BrushShelfAnchor? {
    if (selected < 0 || cell <= 0 || viewport <= 0) return null
    val stride = cell.toLong() + gap.coerceAtLeast(0)
    val position = (selected - firstIndex.coerceAtLeast(0)) * stride - firstOffset
    val last = (viewport - cell).coerceAtLeast(0)
    return when {
        position < 0 -> BrushShelfAnchor(selected, 0)
        position > last -> BrushShelfAnchor(selected, -last)
        else -> null
    }
}

/** 仅当卡片靠近视口边缘时滚动。极小面板把两个加速区各自限制在一半之内。 */
internal fun brushScrollFraction(top: Float, bottom: Float, edge: Float): Float {
    if (bottom <= 0 || edge <= 0) return 0f
    val band = minOf(edge, bottom / 2f)
    val position = top.coerceIn(0f, bottom)
    return when {
        position < band -> position / band - 1f
        position > bottom - band -> 1f - (bottom - position) / band
        else -> 0f
    }
}
