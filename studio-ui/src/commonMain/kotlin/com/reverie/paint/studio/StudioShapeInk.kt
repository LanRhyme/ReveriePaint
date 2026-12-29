// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntRect
import com.reverie.paint.model.*
import kotlin.math.ceil

/** A document-space snapshot. Drawing never reads the handles or changes the caller's canvas transform. */
class StudioShapeInk internal constructor(
    val bounds: IntRect,
    private val paths: List<Path>,
    private val color: Color,
    private val fill: Boolean,
    private val outline: Float?,
) {
    fun draw(canvas: Canvas) {
        val paint = Paint().also {
            it.isAntiAlias = true
            it.color = color
            it.strokeCap = StrokeCap.Round
            it.strokeJoin = StrokeJoin.Round
            if (outline != null) it.strokeWidth = outline
        }
        // Separate draws preserve overlap even when a reflected contour has the opposite winding.
        for (path in paths) {
            if (fill) {
                paint.style = PaintingStyle.Fill
                canvas.drawPath(path, paint)
            }
            if (outline != null) {
                paint.style = PaintingStyle.Stroke
                canvas.drawPath(path, paint)
            }
        }
    }
}

fun StudioState.shapeInk(): StudioShapeInk? {
    val w = document.width
    val h = document.height
    if (!shape.active || w <= 0 || h <= 0) return null
    val original = shape.documentPath()
    if (original.isEmpty) return null
    val width = shape.strokeWidth.takeIf { it > 0f } ?: diameterFor(StudioTool.Brush).coerceAtLeast(1f)
    val paths = mutableListOf<Path>()
    val pad = maxOf(4f, width) + 4f
    var left = w
    var top = h
    var right = 0
    var bottom = 0
    fun include(path: Path) {
        // Inflate before clipping because a horizontal or vertical line has zero-area bounds.
        val part = path.getBounds().inflate(pad).intersect(Rect(0f, 0f, w.toFloat(), h.toFloat()))
        if (part.isEmpty) return
        paths.add(path)
        left = minOf(left, part.left.toInt())
        top = minOf(top, part.top.toInt())
        right = maxOf(right, ceil(part.right).toInt())
        bottom = maxOf(bottom, ceil(part.bottom).toInt())
    }
    include(original)
    for (branch in guides.resolve(w, h).shapeTransforms(w, h)) {
        val copy = Path()
        copy.addPath(original)
        copy.transform(branch.guideMatrix())
        include(copy)
    }
    if (paths.isEmpty()) return null
    val line = shape.type == ShapeType.LINE || shape.type == ShapeType.POLYLINE
    val alpha = (brushOpacity.coerceIn(0f, 1f) * 255).toInt()
    val ink = Color((color.toArgb() and 0xffffff) or (alpha shl 24))
    return StudioShapeInk(
        IntRect(left, top, right, bottom), paths, ink,
        fill = !line && shape.fillMode != ShapeFillMode.STROKE,
        outline = width.takeIf { line || shape.fillMode != ShapeFillMode.FILL },
    )
}

// Guide transforms use Android's row-major 3x3 layout. Compose stores a transposed 4x4.
private fun FloatArray.guideMatrix() = Matrix().also {
    it[0, 0] = this[0]
    it[1, 0] = this[1]
    it[3, 0] = this[2]
    it[0, 1] = this[3]
    it[1, 1] = this[4]
    it[3, 1] = this[5]
}

private fun PaintingShapeState.documentPath(): Path {
    val path = Path()
    when (type) {
        ShapeType.LINE -> {
            path.moveTo(p1.x, p1.y)
            path.lineTo(p2.x, p2.y)
        }
        ShapeType.RECT, ShapeType.ROUNDED_RECT, ShapeType.ELLIPSE -> {
            val box = box()
            val rect = Rect(box.first.x, box.first.y, box.second.x, box.second.y)
            when (type) {
                ShapeType.ELLIPSE -> path.addOval(rect)
                ShapeType.ROUNDED_RECT -> {
                    val radius = cornerRadius.coerceIn(0f, rect.minDimension / 2f)
                    path.addRoundRect(RoundRect(rect, CornerRadius(radius)))
                }
                else -> path.addRect(rect)
            }
            if (box.angle != 0f) {
                path.transform(Matrix().apply {
                    translate(box.center.x, box.center.y)
                    rotateZ(box.angle)
                    translate(-box.center.x, -box.center.y)
                })
            }
        }
        ShapeType.REGULAR_POLYGON, ShapeType.STAR -> {
            val radius = (p2 - p1).getDistance() / 2f
            if (radius <= 1f) return path
            val points = radialVertices(radius)
            path.moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
            path.close()
        }
        ShapeType.POLYLINE, ShapeType.POLYGON, ShapeType.BEZIER -> {
            if (nodes.size < 2) return path
            path.moveTo(nodes.first().pos.x, nodes.first().pos.y)
            for (i in 1 until nodes.size) {
                if (type == ShapeType.BEZIER) path.segment(nodes[i - 1], nodes[i])
                else path.lineTo(nodes[i].pos.x, nodes[i].pos.y)
            }
            if (type == ShapeType.POLYGON || closed) {
                if (type == ShapeType.BEZIER) path.segment(nodes.last(), nodes.first())
                path.close()
            }
        }
    }
    return path
}

private fun Path.segment(a: ShapeNode, b: ShapeNode) {
    cubicTo(a.cpOut.x, a.cpOut.y, b.cpIn.x, b.cpIn.y, b.pos.x, b.pos.y)
}

internal fun PaintingShapeState.radialVertices(radius: Float): List<Point2D> {
    val center = Point2D((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)
    return if (type == ShapeType.STAR) {
        val inner = radius * starInnerRatio.coerceIn(.1f, .9f)
        ShapeGeometry.generateStar(center, radius, inner, starPoints, rotationDegrees)
    } else {
        ShapeGeometry.generateRegularPolygon(center, radius, polygonSides, rotationDegrees)
    }
}
