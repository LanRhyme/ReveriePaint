// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Global stylus response. Callers retain their own point type and keep samples sorted by input pressure. */
object PressureCurveMath {
    const val CUSTOM = 4

    fun <Point> preset(index: Int, point: (Float, Float) -> Point): List<Point> {
        val start = point(0f, 0f)
        val end = point(1f, 1f)
        return when (index) {
            1 -> listOf(start, point(.30f, .65f), end)
            2 -> listOf(start, point(.70f, .35f), end)
            3 -> listOf(start, point(.35f, .15f), point(.65f, .85f), end)
            else -> listOf(start, end)
        }
    }

    /** Android's cubic Hermite interpolation. Inline the coordinate reads on the stroke hot path. */
    inline fun <Point> map(
        points: List<Point>,
        raw: Float,
        xOf: (Point) -> Float,
        yOf: (Point) -> Float,
    ): Float {
        val x = if (raw.isFinite()) raw.coerceIn(0f, 1f) else 1f
        val n = points.size
        if (n < 2) return x
        val first = points[0]
        val last = points[n - 1]
        if (n == 2) {
            if (xOf(first) == 0f && yOf(first) == 0f && xOf(last) == 1f && yOf(last) == 1f) return x
            val dx = (xOf(last) - xOf(first)).coerceAtLeast(.0001f)
            val t = ((x - xOf(first)) / dx).coerceIn(0f, 1f)
            return (yOf(first) + t * (yOf(last) - yOf(first))).coerceIn(0f, 1f)
        }
        if (x <= xOf(first)) return yOf(first).coerceIn(0f, 1f)
        if (x >= xOf(last)) return yOf(last).coerceIn(0f, 1f)

        var i = 0
        while (i < n - 2 && xOf(points[i + 1]) < x) i++
        val p0 = if (i > 0) points[i - 1] else points[i]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = if (i + 2 < n) points[i + 2] else p2
        val dx = (xOf(p2) - xOf(p1)).coerceAtLeast(.0001f)
        val t = ((x - xOf(p1)) / dx).coerceIn(0f, 1f)
        val m1 = (yOf(p2) - yOf(p0)) / (xOf(p2) - xOf(p0)).coerceAtLeast(.0001f)
        val m2 = (yOf(p3) - yOf(p1)) / (xOf(p3) - xOf(p1)).coerceAtLeast(.0001f)
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2
        return (h00 * yOf(p1) + h10 * dx * m1 + h01 * yOf(p2) + h11 * dx * m2).coerceIn(0f, 1f)
    }
}
