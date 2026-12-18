/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import com.reverie.paint.model.*

/** Document-space paths detached from the editable handles before dispatch to the render thread. */
internal class ShapeInk(val paths: List<Path>, val fill: Boolean, val stroke: Boolean)

internal fun PaintViewModel.shapeInk(): ShapeInk {
    val state = shapeState
    val type = state.type
    val fillMode = state.fillMode
    val path = Path()
    when (type) {
        ShapeType.LINE -> {
            path.moveTo(state.p1.x, state.p1.y)
            path.lineTo(state.p2.x, state.p2.y)
        }
        ShapeType.RECT, ShapeType.ROUNDED_RECT, ShapeType.ELLIPSE -> {
            val box = state.box()
            val a = box.first
            val b = box.second
            val rect = RectF(a.x, a.y, b.x, b.y)
            when (type) {
                ShapeType.ELLIPSE -> path.addOval(rect, Path.Direction.CW)
                ShapeType.ROUNDED_RECT -> {
                    val r = state.cornerRadius.coerceIn(0f, minOf(box.width, box.height) / 2f)
                    path.addRoundRect(rect, r, r, Path.Direction.CW)
                }
                else -> path.addRect(rect, Path.Direction.CW)
            }
            if (box.angle != 0f) {
                path.transform(Matrix().apply { setRotate(box.angle, box.center.x, box.center.y) })
            }
        }
        ShapeType.REGULAR_POLYGON -> {
            val center = Point2D((state.p1.x + state.p2.x) / 2f, (state.p1.y + state.p2.y) / 2f)
            val radius = kotlin.math.hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y) / 2f
            if (radius > 1f) {
                val pts = ShapeGeometry.generateRegularPolygon(center, radius, state.polygonSides, state.rotationDegrees)
                path.moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) {
                    path.lineTo(pts[i].x, pts[i].y)
                }
                path.close()
            }
        }
        ShapeType.STAR -> {
            val center = Point2D((state.p1.x + state.p2.x) / 2f, (state.p1.y + state.p2.y) / 2f)
            val outerR = kotlin.math.hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y) / 2f
            val innerR = outerR * state.starInnerRatio.coerceIn(0.1f, 0.9f)
            if (outerR > 1f) {
                val pts = ShapeGeometry.generateStar(center, outerR, innerR, state.starPoints, state.rotationDegrees)
                path.moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) {
                    path.lineTo(pts[i].x, pts[i].y)
                }
                path.close()
            }
        }
        ShapeType.POLYLINE, ShapeType.POLYGON -> {
            if (state.nodes.size >= 2) {
                path.moveTo(state.nodes[0].pos.x, state.nodes[0].pos.y)
                for (i in 1 until state.nodes.size) {
                    path.lineTo(state.nodes[i].pos.x, state.nodes[i].pos.y)
                }
                if (type == ShapeType.POLYGON || state.closed) {
                    path.close()
                }
            }
        }
        ShapeType.BEZIER -> {
            if (state.nodes.size >= 2) {
                path.moveTo(state.nodes[0].pos.x, state.nodes[0].pos.y)
                for (i in 1 until state.nodes.size) {
                    val prev = state.nodes[i - 1]
                    val curr = state.nodes[i]
                    path.cubicTo(prev.cpOut.x, prev.cpOut.y, curr.cpIn.x, curr.cpIn.y, curr.pos.x, curr.pos.y)
                }
                if (state.closed) {
                    val last = state.nodes.last()
                    val first = state.nodes.first()
                    path.cubicTo(last.cpOut.x, last.cpOut.y, first.cpIn.x, first.cpIn.y, first.pos.x, first.pos.y)
                    path.close()
                }
            }
        }
    }

    val paths = mutableListOf(path)
    if (!path.isEmpty) {
        for (matrix in state.branchMatrices(drawingGuide, docWidth, docHeight)) {
            // Keep reflected contours separate: opposite winding must not cut holes in overlapping fills.
            val branch = Path()
            path.transform(matrix, branch)
            paths.add(branch)
        }
    }
    val line = type == ShapeType.LINE || type == ShapeType.POLYLINE
    return ShapeInk(paths, !line && fillMode != ShapeFillMode.STROKE, line || fillMode != ShapeFillMode.FILL)
}
