// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.SelectionShape
import kotlin.math.floor
import kotlin.math.roundToInt

/** Selection geometry is preview-only until the native engine accepts the completed edit. */
class SelectionDrag(
    val document: StudioDocument,
    private val startX: Float,
    private val startY: Float,
    val moving: Boolean,
    private val tool: StudioTool = StudioTool.Select,
) {
    private var samples: IntArray? = null
    private var size = 0
    private var lastX = startX
    private var lastY = startY
    private var lastPreview: CanvasArea? = null
    var overflow = false
        private set

    private fun lasso(x: Float, y: Float): CanvasArea {
        val nextX = x.coerceIn(0f, document.width.toFloat())
        val nextY = y.coerceIn(0f, document.height.toFloat())
        lastPreview?.let {
            if (!SelectionShape.shouldSample(nextX, nextY, lastX, lastY)) return it
            if (size >= SelectionShape.MAX_POINTS * 2) {
                overflow = true
                return it
            }
        }
        val old = samples
        val points = when {
            old == null -> IntArray(128)
            size == old.size -> old.copyOf(old.size * 2)
            else -> old
        }
        samples = points
        points[size++] = nextX.toInt()
        points[size++] = nextY.toInt()
        lastX = nextX
        lastY = nextY
        // Each preview is a fixed-length view of an append-only buffer. Pack it just once on pen-up.
        val outline = SelectionShape.Lasso(points.asList().subList(0, size))
        return CanvasArea(0, 0, document.width, document.height, outline).also { lastPreview = it }
    }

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
        if (tool == StudioTool.Lasso || tool == StudioTool.EncloseFill) return lasso(x, y)
        val firstX = floor(startX).toInt().coerceIn(0, w - 1)
        val firstY = floor(startY).toInt().coerceIn(0, h - 1)
        val ellipse = tool == StudioTool.SelectEllipse
        val lastX = floor(x).toInt().coerceIn(0, if (ellipse) w else w - 1)
        val lastY = floor(y).toInt().coerceIn(0, if (ellipse) h else h - 1)
        val left = minOf(firstX, lastX)
        val top = minOf(firstY, lastY)
        val width = maxOf(firstX, lastX) - left
        val height = maxOf(firstY, lastY) - top
        // selectShape on Android uses the distance between endpoints. Keep old desktop rectangles inclusive.
        return if (ellipse) {
            CanvasArea(left, top, width.coerceAtLeast(1), height.coerceAtLeast(1), SelectionShape.Ellipse)
        } else {
            CanvasArea(left, top, width + 1, height + 1)
        }
    }
}
