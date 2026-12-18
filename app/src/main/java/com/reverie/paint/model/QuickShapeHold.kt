/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin

/** Recompute from the held shape, so repeated pointer updates cannot accumulate rounding or scale drift. */
internal object QuickShapeHold {
    private const val STEP = (PI / 12).toFloat()

    fun transform(
        base: QuickShapeResult, start: Point2D, now: Point2D, constrained: Boolean, snapLine: Boolean,
    ): QuickShapeResult {
        if (!now.x.isFinite() || !now.y.isFinite()) return base
        if (base.type == QuickShapeType.LINE) {
            if (base.points.size != 2) return base
            val a = base.points[0]
            val d = (base.points[1] - a) + (now - start)
            val length = hypot(d.x, d.y)
            if (!length.isFinite() || length < 0.01f) return base
            val angle = magnetic(atan2(d.y, d.x))
            val b = if (constrained) a + Point2D(cos(angle), sin(angle)) * length else a + d
            return QuickShapeGeometry.snapLine(
                base.copy(points = listOf(a, b), center = (a + b) / 2f), snapLine && !constrained,
            )
        }
        val shape = if (constrained) regularize(base) else base
        val initial = start - shape.center
        val current = now - shape.center
        val radius = hypot(initial.x, initial.y)
        if (radius < 0.01f || !radius.isFinite()) return shape
        val factor = (hypot(current.x, current.y) / radius).coerceIn(0.02f, 32f)
        var delta = atan2(current.y, current.x) - atan2(initial.y, initial.x)
        if (constrained) {
            val orientation = if (shape.type == QuickShapeType.TRIANGLE && shape.points.size == 3) {
                val side = shape.points[1] - shape.points[0]
                atan2(side.y, side.x)
            } else shape.rotationRad
            delta = magnetic(orientation + delta) - orientation
        }
        return QuickShapeGeometry.rotatedBy(QuickShapeGeometry.scaledBy(shape, factor), delta)
    }

    private fun magnetic(rad: Float) = round(rad / STEP) * STEP

    fun regularize(shape: QuickShapeResult): QuickShapeResult = when (shape.type) {
        QuickShapeType.ELLIPSE -> {
            val r = (shape.radiusX + shape.radiusY) / 2f
            shape.copy(type = QuickShapeType.CIRCLE, radiusX = r, radiusY = r)
        }
        QuickShapeType.RECTANGLE, QuickShapeType.QUADRILATERAL ->
            QuickShapeConversions.convert(shape, QuickShapeConversions.Target.SQUARE)
        QuickShapeType.TRIANGLE -> equilateral(shape)
        else -> shape
    }

    private fun equilateral(shape: QuickShapeResult): QuickShapeResult {
        if (shape.points.size != 3) return shape
        val (a, b, c) = shape.points
        val ab = b - a
        val ac = c - a
        val turn = if (ab.x * ac.y > ab.y * ac.x) 2 * PI / 3 else -2 * PI / 3
        val center = (a + b + c) / 3f
        val radius = shape.points.sumOf { hypot(it.x - center.x, it.y - center.y).toDouble() } / 3
        val angle = atan2(a.y - center.y, a.x - center.x)
        val vertices = List(3) { i ->
            val t = angle + turn * i
            center + Point2D((radius * cos(t)).toFloat(), (radius * sin(t)).toFloat())
        }
        return shape.copy(points = vertices, center = center)
    }
}
