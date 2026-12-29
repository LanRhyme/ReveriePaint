// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.ShapeGeometry
import com.reverie.paint.model.ShapeHandleId
import com.reverie.paint.model.ShapeType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Test in document coordinates. The first handle wins a tie, including coincident Bézier anchors. */
internal fun PaintingShapeState.hitHandle(pos: Offset, dp: Float): Int {
    var best = ShapeHandleId.NONE
    var bestNode = -1
    var distance = 28f * dp
    var local = pos
    fun candidate(id: Int, x: Float, y: Float, node: Int = -1) {
        val d = hypot(local.x - x, local.y - y)
        if (d < distance) {
            distance = d
            best = id
            bestNode = node
        }
    }
    when (type) {
        ShapeType.LINE -> {
            val mid = (p1 + p2) / 2f
            candidate(ShapeHandleId.LINE_P1, p1.x, p1.y)
            candidate(ShapeHandleId.LINE_P2, p2.x, p2.y)
            candidate(ShapeHandleId.TRANSLATE_BODY, mid.x, mid.y)
            if (best == ShapeHandleId.NONE && ShapeGeometry.distanceToSegment(
                    Point2D(pos.x, pos.y), Point2D(p1.x, p1.y), Point2D(p2.x, p2.y),
                ) < distance
            ) return ShapeHandleId.TRANSLATE_BODY
        }
        ShapeType.RECT, ShapeType.ROUNDED_RECT, ShapeType.ELLIPSE -> {
            val first = Point2D(p1.x, p1.y)
            val end = ShapeGeometry.effectiveBoxEnd(first, Point2D(p2.x, p2.y), keepAspect)
            val (tl, br) = ShapeGeometry.normalizeRect(first, end)
            val center = Point2D((tl.x + br.x) / 2f, (tl.y + br.y) / 2f)
            if (abs(rotationDegrees) > .01f) {
                val rotated = ShapeGeometry.rotatePoint(Point2D(pos.x, pos.y), center, -rotationDegrees)
                local = Offset(rotated.x, rotated.y)
            }
            candidate(ShapeHandleId.ROTATE, center.x, tl.y - 28f * dp)
            candidate(ShapeHandleId.CORNER_TL, tl.x, tl.y)
            candidate(ShapeHandleId.CORNER_TR, br.x, tl.y)
            candidate(ShapeHandleId.CORNER_BR, br.x, br.y)
            candidate(ShapeHandleId.CORNER_BL, tl.x, br.y)
            if (type == ShapeType.ROUNDED_RECT) {
                val r = cornerRadius.coerceIn(0f, minOf(br.x - tl.x, br.y - tl.y) / 2f)
                if (r > 4f * dp) candidate(ShapeHandleId.CORNER_RADIUS, tl.x + r, tl.y + r)
            }
            if (best == ShapeHandleId.NONE && local.x in tl.x..br.x && local.y in tl.y..br.y) {
                return ShapeHandleId.TRANSLATE_BODY
            }
        }
        ShapeType.REGULAR_POLYGON, ShapeType.STAR -> {
            val center = (p1 + p2) / 2f
            val radius = hypot(p2.x - p1.x, p2.y - p1.y) / 2f
            val angle = (-PI / 2.0).toFloat() + (rotationDegrees * (PI / 180.0)).toFloat()
            candidate(ShapeHandleId.STAR_OUTER, center.x + radius * cos(angle), center.y + radius * sin(angle))
            if (type == ShapeType.STAR) {
                val inner = radius * starInnerRatio
                val a = angle + (PI / starPoints).toFloat()
                candidate(ShapeHandleId.STAR_INNER, center.x + inner * cos(a), center.y + inner * sin(a))
            }
            candidate(ShapeHandleId.TRANSLATE_BODY, center.x, center.y)
            if (best == ShapeHandleId.NONE && hypot(pos.x - center.x, pos.y - center.y) < radius) {
                return ShapeHandleId.TRANSLATE_BODY
            }
        }
        ShapeType.POLYLINE, ShapeType.POLYGON, ShapeType.BEZIER -> {
            val bezier = type == ShapeType.BEZIER
            for (i in nodes.indices) {
                val node = nodes[i]
                val anchor = node.pos
                candidate(ShapeHandleId.NODE_ANCHOR_BASE + i, anchor.x, anchor.y, i)
                if (!bezier) continue
                val cpIn = node.cpIn
                val cpOut = node.cpOut
                if (hypot(cpIn.x - anchor.x, cpIn.y - anchor.y) > 2f * dp) {
                    candidate(ShapeHandleId.NODE_CP_IN_BASE + i, cpIn.x, cpIn.y, i)
                }
                if (hypot(cpOut.x - anchor.x, cpOut.y - anchor.y) > 2f * dp) {
                    candidate(ShapeHandleId.NODE_CP_OUT_BASE + i, cpOut.x, cpOut.y, i)
                }
            }
        }
    }
    if (bestNode >= 0) selectedNodeIndex = bestNode
    return best
}
