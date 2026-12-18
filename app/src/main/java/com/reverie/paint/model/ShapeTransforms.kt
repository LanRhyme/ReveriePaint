/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.atan2

/** Normalized coordinates in the unrotated box. AUTO keeps the opposite corner fixed on resize. */
enum class ShapePivot(val u: Float, val v: Float) {
    AUTO(0.5f, 0.5f),
    TOP_LEFT(0f, 0f), TOP(0.5f, 0f), TOP_RIGHT(1f, 0f),
    LEFT(0f, 0.5f), CENTER(0.5f, 0.5f), RIGHT(1f, 0.5f),
    BOTTOM_LEFT(0f, 1f), BOTTOM(0.5f, 1f), BOTTOM_RIGHT(1f, 1f),
}

internal data class ShapeBox(val center: Point2D, val width: Float, val height: Float, val angle: Float) {
    val first get() = Point2D(center.x - width / 2, center.y - height / 2)
    val second get() = Point2D(center.x + width / 2, center.y + height / 2)

    fun point(pivot: ShapePivot): Point2D = ShapeGeometry.rotatePoint(
        Point2D(center.x + (pivot.u - 0.5f) * width, center.y + (pivot.v - 0.5f) * height), center, angle,
    )

    fun rotate(pivot: ShapePivot, down: Point2D, touch: Point2D): ShapeBox {
        val fixed = point(pivot)
        fun direction(p: Point2D) = atan2(p.y - fixed.y, p.x - fixed.x)
        if (touch == fixed || down == fixed) return this
        val delta = Math.toDegrees((direction(touch) - direction(down)).toDouble()).toFloat()
        return copy(center = ShapeGeometry.rotatePoint(center, fixed, delta), angle = (angle + delta) % 360f)
    }

    fun resize(pivot: ShapePivot, handle: Int, down: Point2D, touch: Point2D, square: Boolean): ShapeBox {
        val right = handle == ShapeHandleId.CORNER_TR || handle == ShapeHandleId.CORNER_BR
        val bottom = handle == ShapeHandleId.CORNER_BL || handle == ShapeHandleId.CORNER_BR
        val du = (if (right) 1f else 0f) - pivot.u
        val dv = (if (bottom) 1f else 0f) - pivot.v
        val local = ShapeGeometry.rotatePoint(touch, down, -angle)
        // Dragging a handle on the pivot's row/column leaves that dimension unchanged.
        val w = if (du == 0f) width else (width + (local.x - down.x) / du).coerceAtLeast(2f)
        val h = if (dv == 0f) height else (height + (local.y - down.y) / dv).coerceAtLeast(2f)
        if (!square) return resized(pivot, w, h)
        val side = if (abs(w - width) >= abs(h - height)) w else h
        return resized(pivot, side, side)
    }

    fun resized(pivot: ShapePivot, w: Float, h: Float): ShapeBox {
        val shifted = Point2D(center.x + (pivot.u - 0.5f) * (width - w), center.y + (pivot.v - 0.5f) * (height - h))
        return ShapeBox(ShapeGeometry.rotatePoint(shifted, center, angle), w, h, angle)
    }

    companion object {
        fun fromCorners(a: Point2D, b: Point2D, angle: Float) = ShapeBox(
            Point2D((a.x + b.x) / 2, (a.y + b.y) / 2), abs(b.x - a.x), abs(b.y - a.y), angle,
        )
    }
}

/** Each guide branch is a rigid transform, so the mapped X axis and handedness determine Y. */
internal fun DrawingGuideConfig.shapeTransforms(width: Int, height: Int): List<FloatArray> {
    if (!assistedDrawing || mode != GuideMode.SYMMETRY || width <= 0 || height <= 0) return emptyList()
    val span = maxOf(width, height).toFloat()
    val origins = computeSymmetricPoints(Point2D(0f, 0f), width, height)
    val endpoints = computeSymmetricPoints(Point2D(span, 0f), width, height)
    if (origins.size != endpoints.size) return emptyList()
    return origins.mapIndexed { index, origin ->
        val dx = (endpoints[index].x - origin.x) / span
        val dy = (endpoints[index].y - origin.y) / span
        val sign = if (isSymmetricBranchReflected(index)) -1f else 1f
        floatArrayOf(dx, -sign * dy, origin.x, dy, sign * dx, origin.y, 0f, 0f, 1f)
    }
}
