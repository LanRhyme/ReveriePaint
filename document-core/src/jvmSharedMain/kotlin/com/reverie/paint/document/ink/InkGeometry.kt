// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.floor

internal const val EPS = 1e-6
internal val InkPoint.px get() = x.toDouble()
internal val InkPoint.py get() = y.toDouble()
internal fun InkPoint.samePosition(other: InkPoint) = x == other.x && y == other.y
internal val InkStroke.closed get() = points.size > 2 && points.first().samePosition(points.last())

internal data class InkBox(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    fun contains(x: Double, y: Double) = x in left..right && y in top..bottom

    fun touches(other: InkBox) =
        right >= other.left && bottom >= other.top && left <= other.right && top <= other.bottom

    fun touches(a: InkPoint, b: InkPoint, pad: Double = 0.0) =
        right + pad >= minOf(a.px, b.px) && bottom + pad >= minOf(a.py, b.py) &&
            left - pad <= maxOf(a.px, b.px) && top - pad <= maxOf(a.py, b.py)

    fun expanded(pad: Double) = InkBox(left - pad, top - pad, right + pad, bottom + pad)
}

internal fun List<InkPoint>.bounds(
    first: Int = 0, last: Int = lastIndex, includeWidth: Boolean = false,
): InkBox {
    var left = Double.POSITIVE_INFINITY
    var top = left
    var right = -left
    var bottom = -left
    var width = 0f
    for (i in first..last) {
        val p = this[i]
        left = minOf(left, p.px)
        top = minOf(top, p.py)
        right = maxOf(right, p.px)
        bottom = maxOf(bottom, p.py)
        if (includeWidth) width = maxOf(width, p.width)
    }
    val pad = width * .5
    return InkBox(left - pad, top - pad, right + pad, bottom + pad)
}

/** Consecutive blocks share a boundary point, so sparse travel never leaves an untested segment. */
internal const val TRACE_BLOCK = 32

internal fun List<InkPoint>.traceBounds(pad: Double): List<InkBox> =
    (0 until maxOf(1, lastIndex) step TRACE_BLOCK).map { start ->
        bounds(start, minOf(lastIndex, start + TRACE_BLOCK)).expanded(pad)
    }

internal fun project(x: Double, y: Double, a: InkPoint, b: InkPoint): Double {
    val dx = b.px - a.px
    val dy = b.py - a.py
    val length2 = dx * dx + dy * dy
    if (length2 <= EPS) return 0.0
    return (((x - a.px) * dx + (y - a.py) * dy) / length2).coerceIn(0.0, 1.0)
}

internal fun distanceSquared(x: Double, y: Double, a: InkPoint, b: InkPoint, t: Double = project(x, y, a, b)): Double {
    val dx = x - a.px - (b.px - a.px) * t
    val dy = y - a.py - (b.py - a.py) * t
    return dx * dx + dy * dy
}

internal fun InkPoint.mix(b: InkPoint, t: Double): InkPoint {
    if (t <= 0.0) return this
    if (t >= 1.0) return b
    fun blend(a: Float, b: Float) = (a + (b.toDouble() - a) * t).toFloat()
    return InkPoint(
        blend(x, b.x), blend(y, b.y), blend(width, b.width), blend(pressure, b.pressure),
        blend(tiltX, b.tiltX), blend(tiltY, b.tiltY), blend(rotation, b.rotation), blend(elapsedMs, b.elapsedMs),
        if (t < .5) brushId else b.brushId,
    )
}

internal data class InkHit(val stroke: Int, val offset: Double)

/** Reverse paint order and strict comparison select the topmost stroke on a tie. */
internal fun InkDrawing.nearest(p: InkPoint, radius: Double, endsOnly: Boolean): InkHit? {
    var best = Double.POSITIVE_INFINITY
    var stroke = -1
    var offset = 0.0
    for (i in strokes.indices.reversed()) {
        val line = strokes[i]
        val points = line.points
        val last = points.lastIndex
        if (endsOnly && (last == 0 || line.closed)) continue
        val count = if (endsOnly) 2 else maxOf(1, last)
        for (j in 0 until count) {
            val index = if (endsOnly) j * last else j
            val a = points[index]
            val b = if (endsOnly || last == 0) a else points[index + 1]
            val t = project(p.px, p.py, a, b)
            val d = distanceSquared(p.px, p.py, a, b, t)
            val reach = radius + (a.width + (b.width - a.width) * t) * .5
            if (d < best && d <= reach * reach) {
                best = d
                stroke = i
                offset = index + t
            }
        }
    }
    return if (stroke < 0) null else InkHit(stroke, offset)
}

/** Arc positions are segment index plus fraction. A descending span crosses a closed line's seam. */
internal data class InkSpan(val start: Double, val end: Double) {
    fun contains(t: Double) = if (start <= end) t in start..end else t >= start || t <= end

    fun points(line: InkStroke): List<InkPoint> {
        val result = ArrayList<InkPoint>()
        val points = line.points
        fun at(t: Double): InkPoint {
            val i = t.toInt().coerceIn(0, points.size - 2)
            return points[i].mix(points[i + 1], t - i)
        }
        fun append(from: Double, to: Double) {
            if (to - from <= EPS) return
            if (result.isEmpty()) result.add(at(from))
            var i = floor(from + EPS).toInt() + 1
            while (i < to - EPS) result.add(points[i++])
            result.add(at(to))
        }
        if (start <= end) append(start, end) else {
            append(start, points.lastIndex.toDouble())
            append(0.0, end)
        }
        return result
    }
}

/** Clip the gesture parameter to the intersection of linear half-planes f(t) >= 0. */
internal class InkWindow {
    var lo = 0.0
    var hi = 1.0

    fun reset() {
        lo = 0.0
        hi = 1.0
    }

    fun intersects(a: InkPoint, b: InkPoint, box: InkBox): Boolean {
        reset()
        return clip(a.px - box.left, b.px - box.left) && clip(box.right - a.px, box.right - b.px) &&
            clip(a.py - box.top, b.py - box.top) && clip(box.bottom - a.py, box.bottom - b.py)
    }

    fun clip(f0: Double, f1: Double): Boolean {
        if (f0 < 0 && f1 < 0) return false
        if (f0 < 0) lo = maxOf(lo, f0 / (f0 - f1))
        if (f1 < 0) hi = minOf(hi, f0 / (f0 - f1))
        return lo <= hi
    }
}
