// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.ShapeHandleId
import com.reverie.paint.model.ShapePivot
import com.reverie.paint.model.ShapeType

/** Ink follows every symmetry branch. Handles stay on the editable original at a fixed screen size. */
internal fun DrawScope.drawShapeOverlay(
    state: StudioState,
    accent: Color = state.accent,
    panel: Color = if (state.dark) Color.Black else Color.White,
) {
    val shape = state.shape
    if (!shape.active) return
    state.shapeInk()?.draw(drawContext.canvas)
    val dp = 1.dp.toPx() / state.viewport.scale
    fun handle(point: Offset, selected: Boolean) {
        drawCircle(Color.Black.copy(alpha = .7f), 7f * dp, point)
        drawCircle(if (selected) accent else Color.White, 5f * dp, point)
        drawCircle(if (selected) Color.White else accent, 2.5f * dp, point)
    }
    fun control(point: Offset, target: Point2D, id: Int) {
        val anchor = Offset(target.x, target.y)
        drawLine(Color.White.copy(alpha = .6f), point, anchor, dp)
        drawCircle(Color.Black.copy(alpha = .4f), 4.5f * dp, anchor)
        drawCircle(if (shape.activeHandle == id) Color.White else accent, 3f * dp, anchor)
    }
    val active = shape.activeHandle
    when (shape.type) {
        ShapeType.RECT, ShapeType.ROUNDED_RECT, ShapeType.ELLIPSE -> {
            val box = shape.box()
            val rect = Rect(box.first.x, box.first.y, box.second.x, box.second.y)
            rotate(box.angle, rect.center) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(4f * dp, 4f * dp))
                drawRect(Color.White.copy(alpha = .6f), rect.topLeft, rect.size, style = Stroke(dp, pathEffect = dash))
                val rotation = rect.topCenter - Offset(0f, 28f * dp)
                drawLine(Color.White.copy(alpha = .8f), rect.topCenter, rotation, dp)
                handle(rotation, active == ShapeHandleId.ROTATE)
                if (shape.type == ShapeType.ROUNDED_RECT) {
                    val radius = shape.cornerRadius.coerceIn(0f, rect.minDimension / 2f)
                    val point = rect.topLeft + Offset(radius, radius)
                    drawCircle(Color.White, 4f * dp, point)
                    drawCircle(accent, 2.5f * dp, point)
                }
                handle(rect.topLeft, active == ShapeHandleId.CORNER_TL)
                handle(rect.topRight, active == ShapeHandleId.CORNER_TR)
                handle(rect.bottomRight, active == ShapeHandleId.CORNER_BR)
                handle(rect.bottomLeft, active == ShapeHandleId.CORNER_BL)
                val pivot = shape.effectivePivot
                if (pivot != ShapePivot.AUTO) {
                    val mark = rect.topLeft + Offset(pivot.u * rect.width, pivot.v * rect.height)
                    drawCircle(Color.White, 5f * dp, mark)
                    drawCircle(accent, 3.5f * dp, mark)
                    drawCircle(panel, 1.5f * dp, mark)
                }
            }
        }
        ShapeType.LINE -> {
            handle(shape.p1, active == ShapeHandleId.LINE_P1)
            handle(shape.p2, active == ShapeHandleId.LINE_P2)
            handle((shape.p1 + shape.p2) / 2f, active == ShapeHandleId.TRANSLATE_BODY)
        }
        ShapeType.REGULAR_POLYGON, ShapeType.STAR -> {
            val vertices = shape.radialVertices((shape.p2 - shape.p1).getDistance() / 2f)
            handle((shape.p1 + shape.p2) / 2f, active == ShapeHandleId.TRANSLATE_BODY)
            handle(Offset(vertices[0].x, vertices[0].y), active == ShapeHandleId.STAR_OUTER)
            if (shape.type == ShapeType.STAR) {
                handle(Offset(vertices[1].x, vertices[1].y), active == ShapeHandleId.STAR_INNER)
            }
        }
        ShapeType.POLYLINE, ShapeType.POLYGON, ShapeType.BEZIER -> {
            shape.nodes.forEachIndexed { index, node ->
                val point = Offset(node.pos.x, node.pos.y)
                val selected = index == shape.selectedNodeIndex
                if (shape.type == ShapeType.BEZIER) {
                    if (selected || node.cpIn != node.pos) {
                        control(point, node.cpIn, ShapeHandleId.NODE_CP_IN_BASE + index)
                    }
                    if (selected || node.cpOut != node.pos) {
                        control(point, node.cpOut, ShapeHandleId.NODE_CP_OUT_BASE + index)
                    }
                }
                handle(point, selected)
            }
        }
    }
}
