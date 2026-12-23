// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/**
 * 文档原点不随平移而改变。仅为可见区域分配显示瓦片，按 2 的幂降低远景分辨率。
 * 每个窗口内部使用局部的非负网格坐标，文档坐标允许为负。
 */
internal class InfiniteTileWindow private constructor(
    val left: Int,
    val top: Int,
    val sample: Int,
    val grid: DisplayTileGrid,
) {
    fun localX(x: Int): Int = (x - left).floorDiv(sample)
    fun localY(y: Int): Int = (y - top).floorDiv(sample)

    /** 将开区间右端向上取整，保证子采样下不足一像素的脏区也会重绘。 */
    fun localRight(x: Int): Int = localX(x - 1) + 1
    fun localBottom(y: Int): Int = localY(y - 1) + 1

    fun sourceLeft(tx: Int): Int = left + grid.bufferLeft(tx) * sample
    fun sourceTop(ty: Int): Int = top + grid.bufferTop(ty) * sample

    /** 窗口平移时，仅复用采样位置和四侧过滤边界都相同的位图。 */
    fun reusableIndex(old: InfiniteTileWindow, tx: Int, ty: Int): Int {
        if (old.sample != sample) return -1
        val ox = tx + (left - old.left) / (sample * DisplayTileGrid.TILE)
        val oy = ty + (top - old.top) / (sample * DisplayTileGrid.TILE)
        if (!old.grid.contains(ox, oy)) return -1
        if (sourceLeft(tx) != old.sourceLeft(ox) || sourceTop(ty) != old.sourceTop(oy) ||
            grid.bufferWidth(tx) != old.grid.bufferWidth(ox) || grid.bufferHeight(ty) != old.grid.bufferHeight(oy)
        ) return -1
        return old.grid.tileIndex(ox, oy)
    }

    /** 分配失败后仅降低采样密度，保持整个请求区域仍在视口内。 */
    fun withMinimumSample(old: InfiniteTileWindow?, minimum: Int): InfiniteTileWindow {
        if (sample >= minimum) return this
        return fit(old, left, top, left + grid.width * sample, top + grid.height * sample, minimum) ?: this
    }

    companion object {
        const val LIMIT = 131072
        private const val TILE = DisplayTileGrid.TILE
        const val MAX_SAMPLE = 64

        private const val TILE_BUDGET = 36

        /** 一块约 1 MiB，单个高分辨率窗口最多用堆额度的 1/8 升级至 64 块。 */
        fun tileBudget(heapBytes: Long): Int =
            (heapBytes / (8L * 1024 * 1024)).coerceIn(TILE_BUDGET.toLong(), 64L).toInt()

        /** 任意像素对齐方式下需要的瓦片上界。平移越过网格线不应来回切换采样级别。 */
        private fun fitsBudget(width: Int, height: Int, sample: Int, budget: Int): Boolean {
            val span = TILE * sample
            val cols = 1 + (width + span - 2) / span
            val rows = 1 + (height + span - 2) / span
            return cols * rows <= budget
        }

        /**
         * 视口向外预取最多 1/4 瓦片，预算紧张时先缩小预取区。缩小视图降级后，
         * 放大到再留出 1/8 余量时才恢复精度，避免捏合过程中在临界点反复重建。
         * 当前档位接近原始像素比例时优先恢复清晰度，避免放大后仍看到上一个档位的模糊图。
         */
        fun viewport(
            old: InfiniteTileWindow?,
            l: Int,
            t: Int,
            r: Int,
            b: Int,
            budget: Int = TILE_BUDGET,
            scale: Float = 0f,
        ): InfiniteTileWindow? {
            val x0 = l.coerceAtLeast(-LIMIT)
            val y0 = t.coerceAtLeast(-LIMIT)
            val x1 = r.coerceAtMost(LIMIT)
            val y1 = b.coerceAtMost(LIMIT)
            if (x0 >= x1 || y0 >= y1) return old
            val width = x1 - x0
            val height = y1 - y0
            var sample = 1
            while (sample < MAX_SAMPLE && !fitsBudget(width, height, sample, budget)) sample *= 2
            if (old != null && sample < old.sample && sample * scale < 0.875f &&
                !fitsBudget(width + width / 8, height + height / 8, sample, budget)
            ) {
                sample *= 2
            }
            var pad = TILE * sample / 4
            while (sample < MAX_SAMPLE && pad > 0 &&
                !fitsBudget(width + pad * 2, height + pad * 2, sample, budget)
            ) {
                pad /= 2
            }
            if (old != null && old.sample == sample &&
                old.left <= maxOf(-LIMIT, x0 - pad / 2) && old.top <= maxOf(-LIMIT, y0 - pad / 2) &&
                old.left + old.grid.width * sample >= minOf(LIMIT, x1 + pad / 2) &&
                old.top + old.grid.height * sample >= minOf(LIMIT, y1 + pad / 2) &&
                old.grid.width * sample <= width + 3 * TILE * sample &&
                old.grid.height * sample <= height + 3 * TILE * sample
            ) return old
            return fit(old, x0 - pad, y0 - pad, x1 + pad, y1 + pad, sample, budget)
        }

        /** 同一窗口内移动、落笔、悬停等操作不分配对象。 */
        fun fit(
            old: InfiniteTileWindow?,
            l: Int,
            t: Int,
            r: Int,
            b: Int,
            minimumSample: Int = 1,
            budget: Int = TILE_BUDGET,
        ): InfiniteTileWindow? {
            val x0 = l.coerceAtLeast(-LIMIT)
            val y0 = t.coerceAtLeast(-LIMIT)
            val x1 = r.coerceAtMost(LIMIT)
            val y1 = b.coerceAtMost(LIMIT)
            if (x0 >= x1 || y0 >= y1) return old
            var sample = 1
            while (true) {
                val span = TILE * sample
                val left = x0.floorDiv(span) * span
                val top = y0.floorDiv(span) * span
                val w = ((x1 - left - 1) / span + 1) * TILE
                val h = ((y1 - top - 1) / span + 1) * TILE
                // 最远景全域 8x8，单份显示缓存通常为 36 至 64 块以内。
                if (sample == MAX_SAMPLE || (sample >= minimumSample && (w / TILE) * (h / TILE) <= budget)) {
                    if (old != null && old.left == left && old.top == top && old.sample == sample &&
                        old.grid.width == w && old.grid.height == h
                    ) return old
                    return InfiniteTileWindow(left, top, sample, DisplayTileGrid(w, h))
                }
                sample *= 2
            }
        }
    }
}
