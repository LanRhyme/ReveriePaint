// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getCategoryPresetScroll
import com.reverie.paint.core.saveCategoryPresetScroll
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** 五种排版共享一个滚动位置。搜索结果临时使用自己的位置，不改分组的阅读进度。 */
@Composable
internal fun rememberBrushShelfState(vm: PaintViewModel, category: String, filtering: Boolean): LazyGridState {
    val original = remember(vm) { category }
    return key(category) {
        val initial = remember {
            vm.categoryPresetScrollMap[category]
                ?: if (category == original) vm.getCategoryPresetScroll(category) else (0 to 0)
        }
        val normal = rememberLazyGridState(initial.first.coerceAtLeast(0), initial.second.coerceAtLeast(0))
        // 只在布局就绪且滚动停下后记录。切分组时不能把旧列表的布局数据写给新分组。
        LaunchedEffect(normal, vm) {
            snapshotFlow {
                if (normal.isScrollInProgress || normal.layoutInfo.totalItemsCount == 0) null
                else normal.firstVisibleItemIndex to normal.firstVisibleItemScrollOffset
            }.filterNotNull().collect { (index, offset) ->
                vm.saveCategoryPresetScroll(category, index, offset)
            }
        }
        DisposableEffect(normal, vm) {
            onDispose {
                if (vm.brushPanelSelectedCategory == category && normal.layoutInfo.totalItemsCount > 0) {
                    vm.saveCategoryPresetScroll(
                        category, normal.firstVisibleItemIndex, normal.firstVisibleItemScrollOffset,
                    )
                }
            }
        }
        if (filtering) rememberLazyGridState() else normal
    }
}

/** 在旧排版最后一次测量时取锚点，下一次测量直接使用新列数，避免显示首行后再滚回。 */
internal fun LazyGridState.preserveBrushPosition(mode: BrushPanelViewMode, active: BrushPresetInfo?) {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return
    val selected = active?.let { brush -> info.visibleItemsInfo.firstOrNull { it.key == brush.id } }
    val anchor = brushShelfAnchor(
        mode, firstVisibleItemIndex, firstVisibleItemScrollOffset,
        selected?.index, selected?.offset?.y ?: 0, selected?.size?.height ?: 0, info.viewportSize.height,
    )
    requestScrollToItem(anchor.index, anchor.offset)
}

/** 已可见的分类和笔刷保持原位。仅被裁切的卡片只补齐缺少的一段。 */
internal suspend fun LazyGridState.revealBrush(index: Int) {
    if (index < 0) return
    val info = snapshotFlow { layoutInfo }.first { it.totalItemsCount > 0 && it.viewportSize.height > 0 }
    if (index >= info.totalItemsCount) return
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        if (Motion.enabled) animateScrollToItem(index) else scrollToItem(index)
        return
    }
    revealClippedBrush(item.offset.y, item.size.height, info.viewportStartOffset, info.viewportEndOffset)
}

/** 两个方向的收藏栏等距排列。选择屏外笔刷时贴近原视口一侧，手动滚动不触发定位。 */
internal suspend fun LazyListState.revealBrush(index: Int) {
    if (index < 0) return
    val info = snapshotFlow { layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
    if (index >= info.totalItemsCount) return
    val anchor = info.visibleItemsInfo.first()
    val start = info.viewportStartOffset + info.beforeContentPadding
    val end = info.viewportEndOffset - info.afterContentPadding
    if (end <= start || anchor.size <= 0) return
    val stride = anchor.size + info.mainAxisItemSpacing
    val position = anchor.offset + (index - anchor.index) * stride
    revealClippedBrush(position, anchor.size, start, end)
}

private suspend fun ScrollableState.revealClippedBrush(start: Int, size: Int, low: Int, high: Int) {
    val delta = brushRevealDelta(start, size, low, high)
    if (delta == 0) return
    if (Motion.enabled) animateScrollBy(delta.toFloat(), Motion.spatial(245)) else scrollBy(delta.toFloat())
}
