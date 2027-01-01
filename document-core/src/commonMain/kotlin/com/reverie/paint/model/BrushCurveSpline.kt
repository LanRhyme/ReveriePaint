// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** The editor and rasterizer share a natural cubic spline. Construction is linear after sorting. */
internal class BrushCurveSpline(points: List<CurvePoint>) {
    private val knots = orderedPoints(points)
    private val second = secondDerivatives(knots)

    fun evaluate(raw: Float): Float {
        if (raw.isNaN()) return 0f
        if (knots.isEmpty()) return raw.coerceIn(0f, 1f)
        if (raw <= knots.first().x) return knots.first().y
        if (raw >= knots.last().x) return knots.last().y
        var low = 0
        var high = knots.lastIndex
        while (high - low > 1) {
            val mid = (low + high) ushr 1
            if (raw < knots[mid].x) high = mid else low = mid
        }
        val a = knots[low]
        val b = knots[high]
        val width = b.x.toDouble() - a.x
        val t = (raw.toDouble() - a.x) / width
        val u = 1.0 - t
        val curve = (u * u * u - u) * second[low] + (t * t * t - t) * second[high]
        return (u * a.y + t * b.y + curve * width * width / 6.0).coerceIn(0.0, 1.0).toFloat()
    }

    // Old presets can contain coincident points. Keep the last edit at a given X, never divide by zero.
    private fun orderedPoints(source: List<CurvePoint>): List<CurvePoint> {
        val sorted = source.sortedBy { it.x }
        if ((1 until sorted.size).all { sorted[it].x > sorted[it - 1].x }) return sorted
        return sorted.filterIndexed { i, point -> i == sorted.lastIndex || sorted[i + 1].x != point.x }
    }

    private fun secondDerivatives(points: List<CurvePoint>): DoubleArray {
        val last = points.lastIndex
        val result = DoubleArray(points.size)
        if (last <= 1) return result
        val upper = DoubleArray(last)
        // Solve the tridiagonal system with a zero second derivative at either end. Each row uses
        // the left interval for elimination and the right interval for the next unknown.
        for (i in 1 until last) {
            val point = points[i]
            val left = point.x.toDouble() - points[i - 1].x
            val right = points[i + 1].x.toDouble() - point.x
            val delta = (points[i + 1].y.toDouble() - point.y) / right -
                (point.y.toDouble() - points[i - 1].y) / left
            val pivot = 2.0 * (left + right) - left * upper[i - 1]
            upper[i] = right / pivot
            result[i] = (6.0 * delta - left * result[i - 1]) / pivot
        }
        for (i in last - 1 downTo 1) result[i] -= upper[i] * result[i + 1]
        return result
    }
}
