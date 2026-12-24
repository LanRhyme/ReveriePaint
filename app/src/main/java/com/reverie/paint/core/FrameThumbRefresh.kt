/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.graphics.Bitmap
import com.reverie.paint.model.TimelineViewMode

/** 主线程串行发布缩略图。一次刷新会取走原生脏帧, 后续请求必须基于发布后的快照。 */
internal class FrameThumbRefresh {
    private var running = false
    private var requested = false

    // 缩略图按画布缩放后线条可能只有一个像素, 稀疏采样会把细线误判为空白。
    // 仅渲染线程使用, 每份文档复用一块缓冲区。
    private val pixels by lazy { IntArray(FRAME_THUMB_W * FRAME_THUMB_H) }

    fun isTransparent(bmp: Bitmap): Boolean {
        val buffer = pixels
        bmp.getPixels(buffer, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return buffer.none { (it ushr 24) != 0 }
    }

    fun begin(): Boolean {
        if (running) {
            requested = true
            return false
        }
        running = true
        return true
    }

    fun finish(): Boolean {
        running = false
        val rerun = requested
        requested = false
        return rerun
    }

    // 翻书按关键帧下标排卡片, 摄影表按时间排格。各自保留可见范围供落笔及异步重试使用。
    var flipbookTrack = -1
    var flipbookIndices = IntRange.EMPTY
    var sheetRows = IntRange.EMPTY

    fun visibleFrames(
        cache: Map<Int, List<Int>>,
        mode: TimelineViewMode,
        timelineRange: IntRange,
        playhead: Int,
    ): ArrayList<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        val small = cache.values.sumOf { it.size } <= 64
        for ((layer, times) in cache) {
            if (times.isEmpty()) continue
            if (small) {
                for (time in times) result.add(layer to time)
                continue
            }
            // 始终保留每轨的首帧和当前曝光。重复项在渲染前按缓存键去重。
            result.add(layer to times.first())
            val active = times.ownerIndex(playhead)
            if (active > 0) result.add(layer to times[active])

            val indices = when (mode) {
                TimelineViewMode.FLIPBOOK -> if (layer == flipbookTrack) flipbookIndices else continue
                TimelineViewMode.XSHEET -> times.visibleIndices(sheetRows)
                else -> times.visibleIndices(timelineRange)
            }
            for (index in indices.first.coerceAtLeast(0)..indices.last.coerceAtMost(times.lastIndex)) {
                result.add(layer to times[index])
            }
        }
        return result
    }

    // 引擎按时间升序返回关键帧。窗口左边界可能在上一张画面的延长曝光内。
    private fun List<Int>.visibleIndices(range: IntRange): IntRange {
        if (range.isEmpty()) return IntRange.EMPTY
        return ownerIndex(range.first)..ownerIndex(range.last)
    }

    private fun List<Int>.ownerIndex(time: Int): Int {
        val index = binarySearch(time)
        return if (index >= 0) index else -index - 2
    }
}
