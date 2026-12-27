// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import com.reverie.paint.model.GradientColorStop
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.document.ToneSpline
import com.reverie.paint.document.curveTable
import com.reverie.paint.document.gradientTable
import com.reverie.paint.model.Point2D
import kotlin.math.pow
import kotlin.math.roundToInt

class SteffenSpline(points: List<Offset>) {
    private val curve = ToneSpline(points.map { Point2D(it.x, it.y) })
    fun evaluate(curX: Float): Float = curve.evaluate(curX)
}

fun evaluateSteffenSpline(points: List<Offset>, curX: Float) = SteffenSpline(points).evaluate(curX)

fun calculateMonotoneCubicSplineLUT(points: List<Offset>): ByteArray {
    val spline = SteffenSpline(points)
    return ByteArray(256) { spline.evaluate(it.toFloat()).roundToInt().toByte() }
}

private fun rgb(r: Int, g: Int, b: Int): Int =
    (255 shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

private fun gray(i: Int) = rgb(i, i, i)

/** Snapshot both fields once to share the editor and document gradient sampler. */
fun <T> generateGradientLUTFromStops(
    stops: List<T>,
    reverse: Boolean,
    position: (T) -> Float,
    color: (T) -> Color,
): IntArray = gradientTable(
    stops.mapNotNull {
        val x = position(it)
        val c = color(it)
        if (x.isFinite() && c.isSpecified) GradientColorStop(x, c.toArgb()) else null
    },
    reverse,
)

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

private fun StudioTone.Curves.table(): IntArray = curveTable(
    channels.map { channel -> channel.map { Point2D(it.x, it.y) } },
)
