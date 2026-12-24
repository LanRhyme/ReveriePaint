// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.ceil
import kotlin.math.floor

/** 手动画框受可落笔区域限制。全部内容可额外包含越过边界的笔锋。 */
internal data class ExportRectDraft(val x: String, val y: String, val width: String, val height: String) {
    constructor(area: InfiniteExportArea) : this(
        area.x.toString(), area.y.toString(), area.width.toString(), area.height.toString(),
    )

    fun area(): InfiniteExportArea? {
        val rect = InfiniteExportArea(
            x.toIntOrNull() ?: return null, y.toIntOrNull() ?: return null,
            width.toIntOrNull() ?: return null, height.toIntOrNull() ?: return null,
        )
        return rect.takeIf { it.valid }
    }
}

/** 拖动起终点已经反算到文档空间，反向拖动或镜像时保持包含全部触及的像素。 */
internal fun draggedExportArea(x1: Float, y1: Float, x2: Float, y2: Float): InfiniteExportArea? {
    if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite() || x1 == x2 || y1 == y2) return null
    val limit = InfiniteTileWindow.LIMIT
    val left = floor(minOf(x1, x2)).toInt().coerceAtLeast(-limit)
    val top = floor(minOf(y1, y2)).toInt().coerceAtLeast(-limit)
    val right = ceil(maxOf(x1, x2)).toInt().coerceAtMost(limit)
    val bottom = ceil(maxOf(y1, y2)).toInt().coerceAtMost(limit)
    if (left >= right || top >= bottom) return null
    return InfiniteExportArea(left, top, right - left, bottom - top)
}
