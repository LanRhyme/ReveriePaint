// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/**
 * 将文档脏区向外取整，逐块裁到包含过滤边界的位图，再合并到 [out] (x, y, w, h)。
 * 没有有效交集或包围盒超过半张位图时，调用方直接重绘整块。
 */
internal fun InfiniteTileWindow.partialDirtyRegion(
    tx: Int,
    ty: Int,
    rects: IntArray,
    count: Int,
    out: IntArray,
): Boolean {
    val x = grid.bufferLeft(tx)
    val y = grid.bufferTop(ty)
    val w = grid.bufferWidth(tx)
    val h = grid.bufferHeight(ty)
    var left = w
    var top = h
    var right = 0
    var bottom = 0
    for (i in 0 until count) {
        val b = i * 4
        if (rects[b + 2] <= 0 || rects[b + 3] <= 0) continue
        val l = maxOf(0, localX(rects[b]) - x)
        val t = maxOf(0, localY(rects[b + 1]) - y)
        val r = minOf(w, localRight(rects[b] + rects[b + 2]) - x)
        val end = minOf(h, localBottom(rects[b + 1] + rects[b + 3]) - y)
        if (r <= l || end <= t) continue
        left = minOf(left, l)
        top = minOf(top, t)
        right = maxOf(right, r)
        bottom = maxOf(bottom, end)
    }
    if (right <= left || bottom <= top || (right - left) * (bottom - top) * 2 > w * h) return false
    out[0] = left
    out[1] = top
    out[2] = right - left
    out[3] = bottom - top
    return true
}
