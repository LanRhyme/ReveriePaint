// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.DisplayTileGrid
import com.reverie.paint.model.InfiniteTileWindow
import java.util.concurrent.atomic.AtomicReferenceArray

/** 主线程按视口更新显示范围。窗口请求合并，手势期间只渲染最新视口。 */
internal fun PaintViewModel.requestInfiniteWindow(bounds: IntArray, scale: Float) {
    val state = displayTiles
    val old = state.requestedWindow
    val next = InfiniteTileWindow.viewport(
        old ?: state.published?.window, bounds[0], bounds[1], bounds[2], bounds[3],
        state.windowTileBudget, scale,
    ) ?: return
    if (next === old) return
    state.requestedWindow = next
    if (old == null && state.published?.window === next) return
    renderHandler?.post {
        if (coreInfinite && state.requestedWindow === next) scheduleRender()
    }
}

/** 只在渲染线程构造。跨窗口共享的位图总是按已绘制处理，避免覆写上帧的 DisplayList。 */
internal fun PaintViewModel.prepareInfiniteGrid(w: Int, h: Int, window: InfiniteTileWindow): PublishedTiles {
    val state = displayTiles
    val previous = state.published
    val staged = state.staging
    if (!displayBufferInvalid) {
        val current = staged ?: previous
        if (current?.window === window && current.grid.width == w && current.grid.height == h) return current
    }
    val grid = window.grid
    val canReuse = !displayBufferInvalid && staged == null && !state.needsFullWrite.any { it }
    state.beginStaging(
        DisplayTileGrid(w, h), AtomicReferenceArray(grid.tileCount), window, constrained = deviceMemory.constrained,
    )
    val next = checkNotNull(state.staging)
    if (canReuse && previous?.window != null) {
        for (i in 0 until grid.tileCount) {
            val slot = window.reusableIndex(previous.window, i % grid.cols, i / grid.cols)
            if (slot < 0) continue
            val tile = previous.tiles.get(slot) ?: continue
            if (tile.isRecycled) continue
            next.tiles.set(i, tile)
            next.markDrawn(i)
            state.needsFullWrite[i] = false
        }
        // 缩小网格可能完全复用，仍需进入一次正常的发布流程。
        if (state.needsFullWrite.none { it }) state.needsFullWrite[0] = true
    }
    displayBufferInvalid = false
    clearRenderWrittenRect()
    return next
}
