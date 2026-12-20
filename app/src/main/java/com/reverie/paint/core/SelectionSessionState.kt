/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Path

/** 一次引擎操作的显示结果。位图和轮廓必须在同一次渲染线程调用中生成。 */
// Under memory pressure the engine can still have a selection without a raster preview.
internal class SelectionOverlay(val bitmap: Bitmap?, val outline: Path?)

/** 文档级选区镜像。工具偏好不随文档切换清空。 */
internal class SelectionSessionState {
    var overlay by mutableStateOf<SelectionOverlay?>(null)
    var saved by mutableStateOf<List<SavedSelectionUiItem>>(emptyList())
    var points by mutableStateOf<List<Pair<Int, Int>>>(emptyList())
        private set
    private val segments = mutableListOf<Int>()
    val segmentCounts: List<Int> get() = segments

    fun appendPoint(point: Pair<Int, Int>) {
        segments.add(1)
        points = points + point
    }

    fun appendSegment(segment: List<Pair<Int, Int>>) {
        if (segment.isEmpty()) return
        segments.add(segment.size)
        points = points + segment
    }

    fun undoSegment(): Boolean {
        if (segments.isEmpty()) return false
        points = points.dropLast(segments.removeAt(segments.lastIndex))
        return true
    }

    fun clearLasso() {
        segments.clear()
        points = emptyList()
    }

    fun reset() {
        clearLasso()
        overlay = null
        saved = emptyList()
    }
}
