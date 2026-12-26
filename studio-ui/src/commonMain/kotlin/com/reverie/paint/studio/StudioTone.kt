// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import com.reverie.paint.model.GradientColorStop
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The Android layer editor's Steffen interpolation in 0..255 coordinates.
 * Sort, merge near-duplicate x positions and compute tangents once per edit.
 */
class SteffenSpline(points: List<Offset>) {
    private val x: FloatArray
    private val y: FloatArray
    private val tangent: FloatArray
    private val first: Float
    private val last: Float

    init {
        val sorted = points.filter { it.isFinite }.sortedBy { it.x }.distinctBy { (it.x * 10f).roundToInt() }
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

fun evaluateSteffenSpline(points: List<Offset>, curX: Float) = SteffenSpline(points).evaluate(curX)

fun calculateMonotoneCubicSplineLUT(points: List<Offset>): ByteArray {
    val spline = SteffenSpline(points)
    return ByteArray(256) { spline.evaluate(it.toFloat()).roundToInt().toByte() }
}

private fun rgb(r: Int, g: Int, b: Int): Int =
    (255 shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

private fun gray(i: Int) = rgb(i, i, i)

private class Sample(val position: Float, val color: Color)

/** Snapshot both fields once, so Android's observable stops and the studio's ARGB stops use the same interpolation. */
fun <T> generateGradientLUTFromStops(
    stops: List<T>,
    reverse: Boolean,
    position: (T) -> Float,
    color: (T) -> Color,
): IntArray {
    val sorted = stops.mapNotNull {
        val x = position(it)
        val c = color(it)
        if (x.isFinite() && c.isSpecified) Sample(x, c) else null
    }.sortedBy { it.position }
    if (sorted.isEmpty()) return IntArray(256, ::gray)
    val lut = IntArray(256)
    var right = 1
    for (i in 0..255) {
        val t = i / 255f
        val c = when {
            t <= sorted.first().position -> sorted.first().color
            t >= sorted.last().position -> sorted.last().color
            else -> {
                while (sorted[right].position < t) right++
                val a = sorted[right - 1]
                val b = sorted[right]
                val span = b.position - a.position
                val f = if (span > 0f) (t - a.position) / span else 0f
                // Keep the original straight-component Color quantization, including hidden RGB at zero alpha.
                Color(
                    a.color.red + f * (b.color.red - a.color.red),
                    a.color.green + f * (b.color.green - a.color.green),
                    a.color.blue + f * (b.color.blue - a.color.blue),
                    a.color.alpha + f * (b.color.alpha - a.color.alpha),
                )
            }
        }
        val alpha = (c.alpha * 255).toInt().coerceIn(0, 255)
        val red = (c.red * 255).toInt().coerceIn(0, 255)
        val green = (c.green * 255).toInt().coerceIn(0, 255)
        val blue = (c.blue * 255).toInt().coerceIn(0, 255)
        lut[if (reverse) 255 - i else i] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    }
    return lut
}

internal val identityCurve = listOf(Offset.Zero, Offset(255f, 255f))

/** One immutable adjustment. Opacity is blended by the host, independently of the table's alpha. */
data class StudioTone(val adjustment: Adjustment = Curves(), val opacity: Int = 255) {
    init { require(opacity in 0..255) }

    sealed interface Adjustment

    /** Channel order is composite RGB, red, green, blue. */
    data class Curves(val channels: List<List<Offset>> = List(4) { identityCurve }) : Adjustment
    data class GradientMap(val stops: List<GradientColorStop>, val reverse: Boolean = false) : Adjustment
    data class Levels(val black: Float = 0f, val white: Float = 255f, val gamma: Float = 1f) : Adjustment
    data class Exposure(val ev: Float = 0f, val gamma: Float = 1f) : Adjustment
    data class Posterize(val levels: Int = 4) : Adjustment
    data class Threshold(val value: Int = 128) : Adjustment
    data class Balance(val red: Float = 0f, val green: Float = 0f, val blue: Float = 0f) : Adjustment
    data class Temperature(val warmth: Int = 0, val tint: Int = 0) : Adjustment

    companion object {
        fun threshold(value: Int) = StudioTone(Threshold(value))
    }

    val luminance: Boolean get() = adjustment is GradientMap || adjustment is Threshold

    /** Match ReverieCoreFilterKernels, including truncation after gamma and posterization. */
    fun table(): IntArray = when (val a = adjustment) {
        is Curves -> a.table()
        is GradientMap -> generateGradientLUTFromStops(a.stops, a.reverse, { it.position }, { Color(it.colorArgb) })
        is Levels -> {
            val black = a.black.finite(0f).toDouble().coerceIn(0.0, 254.0)
            val white = a.white.finite(255f).toDouble().coerceIn(black + 1.0, 255.0)
            val power = 1.0 / a.gamma.finite(1f).toDouble().coerceAtLeast(.05)
            IntArray(256) { gray(gamma((it - black) / (white - black), power)) }
        }
        is Exposure -> {
            val scale = 2.0.pow(a.ev.finite(0f).toDouble())
            val power = 1.0 / a.gamma.finite(1f).toDouble().coerceAtLeast(.1)
            IntArray(256) { gray(gamma(it / 255.0 * scale, power)) }
        }
        is Posterize -> {
            val step = 255.0 / (a.levels.coerceIn(2, 32) - 1)
            IntArray(256) { gray(((it / step).roundToInt() * step).toInt()) }
        }
        is Threshold -> {
            val threshold = a.value.coerceIn(1, 255)
            IntArray(256) { gray(if (it >= threshold) 255 else 0) }
        }
        is Balance -> {
            val r = (a.red.finite(0f).coerceIn(-100f, 100f) * 1.28).toInt()
            val g = (a.green.finite(0f).coerceIn(-100f, 100f) * 1.28).toInt()
            val b = (a.blue.finite(0f).coerceIn(-100f, 100f) * 1.28).toInt()
            IntArray(256) { rgb(it + r, it + g, it + b) }
        }
        is Temperature -> {
            val temp = a.warmth.coerceIn(-100, 100)
            val tint = a.tint.coerceIn(-100, 100)
            IntArray(256) { rgb(it + temp + tint / 2, it - tint, it - temp + tint / 2) }
        }
    }
}

private fun Float.finite(default: Float) = if (isFinite()) this else default

private fun gamma(value: Double, power: Double) = (value.coerceIn(0.0, 1.0).pow(power) * 255.0).toInt()

private fun StudioTone.Curves.table(): IntArray {
    val tables = Array(4) { channel ->
        channels.getOrNull(channel)?.takeUnless { it == identityCurve }?.let(::calculateMonotoneCubicSplineLUT)
    }
    fun lookup(channel: Int, value: Int) = tables[channel]?.get(value)?.toInt()?.and(255) ?: value
    return IntArray(256) {
        val master = lookup(0, it)
        rgb(lookup(1, master), lookup(2, master), lookup(3, master))
    }
}
