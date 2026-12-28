// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.SelectionShape
import kotlin.math.abs
import kotlin.math.roundToInt

/** Selection geometry is preview-only until the native engine accepts the completed edit. */
class SelectionDrag(
    val document: StudioDocument,
    private val startX: Float,
    private val startY: Float,
    val moving: Boolean,
    private val tool: StudioTool = StudioTool.Select,
) {
    private val freehand = if (tool == StudioTool.Lasso || tool == StudioTool.EncloseFill) {
        FreehandPath(document)
    } else null
    private var lastPreview: CanvasArea? = null
    val overflow get() = freehand?.overflow == true

    fun preview(x: Float, y: Float): CanvasArea {
        val w = document.width
        val h = document.height
        if (w < 1 || h < 1) return CanvasArea(0, 0, 0, 0)
        val source = document.selection
        if (moving && source != null) {
            val dx = (x - startX).coerceIn(-w.toFloat(), w.toFloat()).roundToInt()
            val dy = (y - startY).coerceIn(-h.toFloat(), h.toFloat()).roundToInt()
            return source.copy(
                x = (source.x + dx).coerceIn(0, w - source.width),
                y = (source.y + dy).coerceIn(0, h - source.height),
            )
        }
        freehand?.let {
            if (!it.append(x, y)) return lastPreview ?: CanvasArea(0, 0, 0, 0)
            return CanvasArea(0, 0, w, h, it.snapshot()).also { area -> lastPreview = area }
        }
        // ReverieCore::selectShape uses the distance between integer endpoints for both shapes.
        val firstX = startX.toInt()
        val firstY = startY.toInt()
        val lastX = x.toInt()
        val lastY = y.toInt()
        val left = minOf(firstX, lastX).coerceIn(0, w - 1)
        val top = minOf(firstY, lastY).coerceIn(0, h - 1)
        val width = abs(lastX.toLong() - firstX).coerceIn(1L, (w - left).toLong()).toInt()
        val height = abs(lastY.toLong() - firstY).coerceIn(1L, (h - top).toLong()).toInt()
        val shape = if (tool == StudioTool.SelectEllipse) SelectionShape.Ellipse else SelectionShape.Rectangle
        return CanvasArea(left, top, width, height, shape)
    }
}
