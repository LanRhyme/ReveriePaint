/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.min

/**
 * 滚动指示器（ReScrollIndicator）几何、进度与交互坐标映射的纯计算工具。
 */
object ScrollIndicatorMath {

    /**
     * 根据容器高度计算滚动条轨道长度（dp）。
     * 默认约为容器高度的 38%，夹紧在 [96dp, 240dp] 之间；极矮容器内留出 16dp 边距避免溢出。
     */
    fun computeTrackLengthDp(
        containerHeightDp: Float,
        fraction: Float = 0.38f,
        minDp: Float = 96f,
        maxDp: Float = 240f,
    ): Float {
        if (containerHeightDp <= 0f) return 180f
        val availableMax = (containerHeightDp - 16f).coerceAtLeast(48f)
        val clampedMin = min(minDp, availableMax)
        val clampedMax = min(maxDp, availableMax)
        return (containerHeightDp * fraction).coerceIn(clampedMin, clampedMax)
    }

    /**
     * 计算紧凑型胶囊滑块长度（px），默认 32dp，并在极短轨道上防止超出轨道比例。
     */
    fun computeCompactThumbLengthPx(
        trackLengthPx: Float,
        preferredThumbPx: Float,
        maxFraction: Float = 0.45f,
    ): Float {
        if (trackLengthPx <= 0f) return 0f
        val cap = (trackLengthPx * maxFraction).coerceAtLeast(1f)
        return preferredThumbPx.coerceIn(1f, cap)
    }

    /**
     * 按视口与内容总高度比例计算滑块长度（px）。
     */
    fun computeThumbLengthPx(
        viewportPx: Float,
        contentPx: Float,
        trackLengthPx: Float,
        minThumbPx: Float,
        maxFraction: Float = 0.55f,
    ): Float {
        if (trackLengthPx <= 0f) return 0f
        val safeMin = min(minThumbPx.coerceAtLeast(1f), trackLengthPx)
        val safeMax = (trackLengthPx * maxFraction).coerceIn(safeMin, trackLengthPx)
        if (viewportPx <= 0f || contentPx <= 0f || contentPx <= viewportPx) {
            return safeMax
        }
        val proportional = trackLengthPx * (viewportPx / contentPx)
        return proportional.coerceIn(safeMin, safeMax)
    }

    /**
     * 将轨道上的点击/拖拽坐标映射到 [0f, 1f] 滚动进度（以滑块中心对齐指针）。
     */
    fun pointerToProgress(
        pointerPx: Float,
        trackLengthPx: Float,
        thumbLengthPx: Float,
    ): Float {
        val travel = trackLengthPx - thumbLengthPx
        if (travel <= 0.5f) return 0f
        return ((pointerPx - thumbLengthPx * 0.5f) / travel).coerceIn(0f, 1f)
    }

    /**
     * 将 [0f, 1f] 滚动进度转换为滑块偏移量（px）。
     */
    fun progressToThumbOffsetPx(
        progress: Float,
        trackLengthPx: Float,
        thumbLengthPx: Float,
    ): Float {
        val travel = (trackLengthPx - thumbLengthPx).coerceAtLeast(0f)
        return progress.coerceIn(0f, 1f) * travel
    }

    /**
     * 计算基于精确像素的 ScrollState 进度。
     */
    fun computeScrollProgress(scrollValue: Int, maxValue: Int): Float {
        if (maxValue <= 0) return 0f
        return (scrollValue.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 判断是否达到显示滚动条的最小可滚动距离门槛。
     * 当 `minOverflowRatio` 与 `minOverflowPx` 均为 0 时，只要可滚动即返回 true。
     */
    fun meetsScrollOverflowThreshold(
        canScroll: Boolean,
        viewportPx: Float,
        scrollablePx: Float,
        minOverflowRatio: Float = 0f,
        minOverflowPx: Float = 0f,
    ): Boolean {
        if (!canScroll) return false
        if (minOverflowRatio <= 0f && minOverflowPx <= 0f) return true
        if (viewportPx <= 0f) return false
        val required = maxOf(
            viewportPx * minOverflowRatio.coerceAtLeast(0f),
            minOverflowPx.coerceAtLeast(0f),
        )
        return scrollablePx >= required
    }

    /**
     * 估算延迟列表/网格的完整内容总高度（含上下内边距与主轴间距）。
     */
    fun estimateLazyContentHeightPx(
        avgLineSizePx: Float,
        totalLines: Int,
        mainAxisSpacingPx: Float = 0f,
        beforeContentPaddingPx: Float = 0f,
        afterContentPaddingPx: Float = 0f,
    ): Float {
        if (totalLines <= 0) return (beforeContentPaddingPx + afterContentPaddingPx).coerceAtLeast(0f)
        val spacing = mainAxisSpacingPx.coerceAtLeast(0f)
        return beforeContentPaddingPx.coerceAtLeast(0f) +
            afterContentPaddingPx.coerceAtLeast(0f) +
            avgLineSizePx.coerceAtLeast(0f) * totalLines +
            spacing * (totalLines - 1).coerceAtLeast(0)
    }

    /**
     * 计算延迟列表/网格的归一化滚动进度，并在两端强制对齐 0f / 1f。
     * 注意: `firstVisibleLineOffsetPx` 为首可见行顶边相对静止起点的已滚过偏移 (`-item.offset`)。
     */
    fun computeLazyProgress(
        firstVisibleLineIndex: Int,
        firstVisibleLineOffsetPx: Int,
        avgLineSizePx: Float,
        totalLines: Int,
        viewportPx: Float,
        canScrollBackward: Boolean,
        canScrollForward: Boolean,
        mainAxisSpacingPx: Float = 0f,
        beforeContentPaddingPx: Float = 0f,
        afterContentPaddingPx: Float = 0f,
    ): Float {
        if (totalLines <= 0 || avgLineSizePx <= 0f) return 0f
        if (!canScrollBackward) return 0f
        if (!canScrollForward) return 1f
        val estimatedTotal = estimateLazyContentHeightPx(
            avgLineSizePx = avgLineSizePx,
            totalLines = totalLines,
            mainAxisSpacingPx = mainAxisSpacingPx,
            beforeContentPaddingPx = beforeContentPaddingPx,
            afterContentPaddingPx = afterContentPaddingPx,
        )
        val scrollable = (estimatedTotal - viewportPx).coerceAtLeast(1f)
        val stepPx = avgLineSizePx + mainAxisSpacingPx.coerceAtLeast(0f)
        val currentOffset = firstVisibleLineIndex.coerceAtLeast(0) * stepPx +
            firstVisibleLineOffsetPx.coerceAtLeast(0)
        return (currentOffset / scrollable).coerceIn(0f, 1f)
    }

    /**
     * 将 [0f, 1f] 进度转换为 LazyList / LazyGrid 的 `(targetItemIndex, targetOffsetPx)`。
     */
    fun progressToLazyTarget(
        progress: Float,
        totalItems: Int,
        itemsPerLine: Int,
        avgLineSizePx: Float,
        viewportPx: Float,
        mainAxisSpacingPx: Float = 0f,
        beforeContentPaddingPx: Float = 0f,
        afterContentPaddingPx: Float = 0f,
    ): Pair<Int, Int> {
        if (totalItems <= 0) return 0 to 0
        val clamped = progress.coerceIn(0f, 1f)
        if (clamped <= 0.001f) return 0 to 0
        val safePerLine = itemsPerLine.coerceAtLeast(1)
        val totalLines = ((totalItems + safePerLine - 1) / safePerLine).coerceAtLeast(1)
        if (clamped >= 0.999f) {
            val endOffset = (avgLineSizePx + afterContentPaddingPx).toInt().coerceAtLeast(0)
            return (totalItems - 1) to endOffset
        }
        val estimatedHeight = estimateLazyContentHeightPx(
            avgLineSizePx = avgLineSizePx,
            totalLines = totalLines,
            mainAxisSpacingPx = mainAxisSpacingPx,
            beforeContentPaddingPx = beforeContentPaddingPx,
            afterContentPaddingPx = afterContentPaddingPx,
        )
        val scrollable = (estimatedHeight - viewportPx).coerceAtLeast(0f)
        val targetOffset = clamped * scrollable
        val stepPx = (avgLineSizePx + mainAxisSpacingPx.coerceAtLeast(0f)).coerceAtLeast(1f)
        val targetLine = (targetOffset / stepPx).toInt().coerceIn(0, totalLines - 1)
        val offsetInLine = (targetOffset - targetLine * stepPx).toInt().coerceAtLeast(0)
        val targetItemIndex = (targetLine * safePerLine).coerceIn(0, totalItems - 1)
        return targetItemIndex to offsetInLine
    }
}
