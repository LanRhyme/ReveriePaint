// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import com.reverie.paint.model.CanvasDecorGeometry
import com.reverie.paint.model.CanvasViewportTransform
import kotlin.math.ceil

/** Grid geometry only changes with the viewport. Drawing a stroke reuses the clipped path. */
internal class StudioPixelGrid {
    private val quadX = FloatArray(4)
    private val quadY = FloatArray(4)
    private val point = FloatArray(2)
    private var lines = FloatArray(0)
    private val path = Path()
    private val paint = Paint().apply {
        style = PaintingStyle.Stroke
        strokeWidth = 0f
        isAntiAlias = false
    }

    private var view: CanvasViewportTransform? = null
    private var mirror = false
    private var flip = false
    private var scale = 0f
    private var screenW = 0
    private var screenH = 0
    private var docW = 0
    private var docH = 0

    fun draw(canvas: Canvas, viewport: StudioViewport, width: Int, height: Int) {
        if (view != viewport.view || scale != viewport.scale || mirror != viewport.mirrored ||
            flip != viewport.flippedY || screenW != viewport.width || screenH != viewport.height ||
            docW != width || docH != height
        ) {
            view = viewport.view
            scale = viewport.scale
            mirror = viewport.mirrored
            flip = viewport.flippedY
            screenW = viewport.width
            screenH = viewport.height
            docW = width
            docH = height
            rebuild(viewport)
        }
        if (!path.isEmpty) canvas.drawPath(path, paint)
    }

    private fun rebuild(viewport: StudioViewport) {
        path.reset()
        for (i in 0..3) {
            val x = if (i == 0 || i == 3) 0f else screenW.toFloat()
            val y = if (i < 2) 0f else screenH.toFloat()
            viewport.screenToDoc(x, y, point)
            quadX[i] = point[0]
            quadY[i] = point[1]
        }
        val x0 = quadX.min().toInt().coerceIn(0, docW)
        val x1 = ceil(quadX.max()).toInt().coerceIn(0, docW)
        val y0 = quadY.min().toInt().coerceIn(0, docH)
        val y1 = ceil(quadY.max()).toInt().coerceIn(0, docH)
        if (x1 <= x0 || y1 <= y0) return
        val count = CanvasDecorGeometry.pixelGridLineCount(x0, x1, y0, y1)
        if (count !in 1..CanvasDecorGeometry.MAX_VISIBLE_GRID_LINES) return
        if (lines.size < count * 4) lines = FloatArray(maxOf(count * 4, lines.size * 2))
        val end = CanvasDecorGeometry.fillClippedPixelGridLines(lines, x0, x1, y0, y1, docW, docH, quadX, quadY)
        // Shared geometry is centered, while StudioCanvas draws tiles relative to the top left.
        val dx = docW * .5f
        val dy = docH * .5f
        for (i in 0 until end step 4) {
            path.moveTo(lines[i] + dx, lines[i + 1] + dy)
            path.lineTo(lines[i + 2] + dx, lines[i + 3] + dy)
        }
        paint.color = Color.White.copy(alpha = CanvasDecorGeometry.pixelGridAlpha(scale))
    }
}
