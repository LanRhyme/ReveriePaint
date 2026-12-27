// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.Point2D
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Android layer editor's Steffen interpolation in 0..255 coordinates.
 * Sort, merge near-duplicate x positions and compute tangents once per edit.
 */
class ToneSpline(points: List<Point2D>) {
    private val x: FloatArray
    private val y: FloatArray
    private val tangent: FloatArray
    private val first: Float
    private val last: Float

    init {
        val sorted = points.filter { it.x.isFinite() && it.y.isFinite() }.sortedBy { it.x }.distinctBy { (it.x * 10f).roundToInt() }
        val n = sorted.size
        first = sorted.firstOrNull()?.x ?: 0f
        last = sorted.lastOrNull()?.x ?: 255f
        x = FloatArray(n) { sorted[it].x.coerceIn(0f, 255f) }
        y = FloatArray(n) { sorted[it].y.coerceIn(0f, 255f) }
        tangent = FloatArray(n)
        if (n >= 2) {
            val width = FloatArray(n - 1) { x[it + 1] - x[it] }
            val slope = FloatArray(n - 1) { if (width[it] == 0f) 0f else (y[it + 1] - y[it]) / width[it] }
            tangent[0] = slope.first()
            tangent[n - 1] = slope.last()
            for (i in 1 until n - 1) {
                val a = slope[i - 1]
                val b = slope[i]
                if (a * b <= 0f) continue
                val sum = width[i - 1] + width[i]
                val p = if (sum != 0f) (a * width[i] + b * width[i - 1]) / sum else 0f
                val sign = if (b >= 0f) 1f else -1f
                tangent[i] = sign * minOf(abs(a), abs(b), .5f * abs(p))
            }
        }
    }

    fun evaluate(curX: Float): Float {
        if (curX.isNaN()) return 0f
        if (x.isEmpty()) return curX.coerceIn(0f, 255f)
        if (x.size == 1 || curX <= first) return y.first()
        if (curX >= last) return y.last()
        var left = 0
        var right = x.lastIndex
        while (left + 1 < right) {
            val mid = (left + right) / 2
            if (curX > x[mid]) left = mid else right = mid
        }
        val width = x[right] - x[left]
        val t = if (width == 0f) 0f else (curX - x[left]) / width
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2
        val value = h00 * y[left] + h10 * width * tangent[left] + h01 * y[right] + h11 * width * tangent[right]
        return value.coerceIn(0f, 255f)
    }
}

/** Compose the master channel first, then apply per-channel curves to its integer output. */
fun curveTable(channels: List<List<Point2D>>): IntArray {
    val tables = Array(4) { channel ->
        val curve = ToneSpline(channels.getOrNull(channel).orEmpty())
        IntArray(256) { curve.evaluate(it.toFloat()).roundToInt() }
    }
    return IntArray(256) {
        val m = tables[0][it]
        (255 shl 24) or (tables[1][m] shl 16) or (tables[2][m] shl 8) or tables[3][m]
    }
}

/** Straight ARGB interpolation, preserving hidden RGB in a fully transparent stop. */
fun gradientTable(stops: List<GradientColorStop>, reverse: Boolean): IntArray {
    val sorted = stops.filter { it.position.isFinite() }.sortedBy { it.position }
    if (sorted.isEmpty()) return IntArray(256) { (255 shl 24) or (it * 0x010101) }
    val lut = IntArray(256)
    var right = 1
    for (i in 0..255) {
        val t = i / 255f
        val color = when {
            t <= sorted.first().position -> sorted.first().colorArgb
            t >= sorted.last().position -> sorted.last().colorArgb
            else -> {
                while (sorted[right].position < t) right++
                val a = sorted[right - 1]
                val b = sorted[right]
                val span = b.position - a.position
                val f = if (span > 0f) (t - a.position) / span else 0f
                fun channel(shift: Int): Int {
                    val start = ((a.colorArgb ushr shift) and 255) / 255f
                    val end = ((b.colorArgb ushr shift) and 255) / 255f
                    return ((start + (end - start) * f) * 255f).roundToInt().coerceIn(0, 255) shl shift
                }
                channel(24) or channel(16) or channel(8) or channel(0)
            }
        }
        lut[if (reverse) 255 - i else i] = color
    }
    return lut
}
