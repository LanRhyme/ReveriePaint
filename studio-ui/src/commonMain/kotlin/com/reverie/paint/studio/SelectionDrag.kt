// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.math.floor
import kotlin.math.roundToInt

/** Selection geometry is preview-only until the native engine accepts the completed edit. */
class SelectionDrag(
    private val document: StudioDocument,
    private val startX: Float,
    private val startY: Float,
    val moving: Boolean,
) {
    fun preview(x: Float, y: Float): CanvasArea {
        val w = document.width
        val h = document.height
        val source = document.selection
        if (moving && source != null) {
            val dx = (x - startX).coerceIn(-w.toFloat(), w.toFloat()).roundToInt()
            val dy = (y - startY).coerceIn(-h.toFloat(), h.toFloat()).roundToInt()
            return source.copy(
                x = (source.x + dx).coerceIn(0, w - source.width),
                y = (source.y + dy).coerceIn(0, h - source.height),
            )
        }
        val firstX = floor(startX).toInt().coerceIn(0, w - 1)
        val firstY = floor(startY).toInt().coerceIn(0, h - 1)
        val lastX = floor(x).toInt().coerceIn(0, w - 1)
        val lastY = floor(y).toInt().coerceIn(0, h - 1)
        val left = minOf(firstX, lastX)
        val top = minOf(firstY, lastY)
        return CanvasArea(left, top, maxOf(firstX, lastX) - left + 1, maxOf(firstY, lastY) - top + 1)
    }
}
