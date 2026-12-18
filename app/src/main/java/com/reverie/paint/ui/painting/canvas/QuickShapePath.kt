/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import com.reverie.paint.core.QuickShapeDraft
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeType
import com.reverie.paint.model.shapeTransforms
import kotlin.math.PI

/** UI-thread path in document coordinates. No brush transactions or point sampling on moves. */
internal class QuickShapePath {
    private val path = Path()
    private val rotation = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var guide: com.reverie.paint.model.DrawingGuideConfig? = null
    private var docWidth = 0
    private var docHeight = 0
    private var mirrors = emptyList<Matrix>()

    fun draw(
        canvas: Canvas, draft: QuickShapeDraft, shape: QuickShapeResult,
        width: Float, color: Int, opacity: Float, imgW: Float, imgH: Float,
    ) {
        if (draft.width <= 0 || draft.height <= 0 || width <= 0f || !width.isFinite()) return
        if (guide !== draft.symmetryGuide || docWidth != draft.width || docHeight != draft.height) {
            guide = draft.symmetryGuide
            docWidth = draft.width
            docHeight = draft.height
            mirrors = draft.symmetryGuide?.shapeTransforms(docWidth, docHeight)?.map {
                Matrix().apply { setValues(it) }
            }.orEmpty()
        }
        paint.color = color
        paint.alpha = (paint.alpha * opacity).toInt().coerceIn(0, 255)
        paint.strokeWidth = width
        build(shape)
        canvas.save()
        canvas.translate(-imgW / 2f, -imgH / 2f)
        canvas.clipRect(0f, 0f, imgW, imgH)
        canvas.scale(imgW / docWidth, imgH / docHeight)
        canvas.drawPath(path, paint)
        for (i in mirrors.indices) {
            canvas.save()
            canvas.concat(mirrors[i])
            canvas.drawPath(path, paint)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun build(shape: QuickShapeResult) {
        path.rewind()
        val points = shape.points
        val cx = shape.center.x
        val cy = shape.center.y
        val rx = shape.radiusX
        val ry = shape.radiusY
        val degrees = shape.rotationRad * (180f / PI.toFloat())
        when (shape.type) {
            QuickShapeType.CIRCLE, QuickShapeType.ELLIPSE, QuickShapeType.RECTANGLE -> {
                if (shape.type == QuickShapeType.RECTANGLE) {
                    path.addRect(cx - rx, cy - ry, cx + rx, cy + ry, Path.Direction.CW)
                } else {
                    path.addOval(cx - rx, cy - ry, cx + rx, cy + ry, Path.Direction.CW)
                }
                rotation.setRotate(degrees, cx, cy)
                path.transform(rotation)
            }
            QuickShapeType.ARC -> path.arcTo(
                cx - rx, cy - rx, cx + rx, cy + rx, degrees, shape.arcSweepRad * (180f / PI.toFloat()), true,
            )
            QuickShapeType.QUADRILATERAL, QuickShapeType.CONTOUR -> {
                if (points.size != 8) return
                path.moveTo(points[0].x, points[0].y)
                for (i in 0..6 step 2) {
                    val next = points[(i + 2) % 8]
                    if (shape.contourCurved) curve(points[i], points[i + 1], next)
                    else path.lineTo(next.x, next.y)
                }
                path.close()
            }
            QuickShapeType.CURVE -> {
                if (points.size != 3) return
                path.moveTo(points[0].x, points[0].y)
                curve(points[0], points[1], points[2])
            }
            QuickShapeType.LINE, QuickShapeType.TRIANGLE -> {
                if (points.size < 2) return
                path.moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
                if (shape.type == QuickShapeType.TRIANGLE) path.close()
            }
            QuickShapeType.NONE -> Unit
        }
    }

    private fun curve(a: Point2D, mid: Point2D, b: Point2D) {
        path.quadTo(2f * mid.x - (a.x + b.x) / 2f, 2f * mid.y - (a.y + b.y) / 2f, b.x, b.y)
    }
}
