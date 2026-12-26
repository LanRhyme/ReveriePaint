// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.round

const val MIN_CANVAS_SIZE = 8
const val MAX_CANVAS_SIZE = 8192
const val MIN_CANVAS_DPI = 72
const val MAX_CANVAS_DPI = 1200

enum class CanvasUnit(val symbol: String) { PX("PX"), MM("mm"), CM("cm"), INCH("in") }

private fun Int.safeDpi() = coerceIn(MIN_CANVAS_DPI, MAX_CANVAS_DPI)

private fun inches(value: Double, unit: CanvasUnit, dpi: Int): Double = when (unit) {
    CanvasUnit.PX -> value / dpi.safeDpi()
    CanvasUnit.MM -> value / 25.4
    CanvasUnit.CM -> value / 2.54
    CanvasUnit.INCH -> value
}

private fun fromInches(value: Double, unit: CanvasUnit, dpi: Int) = when (unit) {
    CanvasUnit.PX -> value * dpi.safeDpi()
    CanvasUnit.MM -> value * 25.4
    CanvasUnit.CM -> value * 2.54
    CanvasUnit.INCH -> value
}

fun pxToUnit(px: Double, unit: CanvasUnit, dpi: Int): Double =
    if (unit == CanvasUnit.PX) px else fromInches(px / dpi.safeDpi(), unit, dpi)

fun unitToPx(value: Double, unit: CanvasUnit, dpi: Int): Int {
    val pixels = if (unit == CanvasUnit.PX) value else inches(value, unit, dpi) * dpi.safeDpi()
    return round(pixels).toInt()
}

/** Android's compact, locale-independent display. Round ties to even and preserve fractional trailing zeroes. */
fun formatUnitValue(value: Double, unit: CanvasUnit): String = when (unit) {
    CanvasUnit.PX -> round(value).toInt().toString()
    CanvasUnit.MM -> decimal(value, 10, 1)
    CanvasUnit.CM, CanvasUnit.INCH -> decimal(value, 100, 2)
}

private fun decimal(value: Double, factor: Int, digits: Int): String {
    val scaled = round(value * factor)
    val rounded = scaled / factor
    if (!rounded.isFinite()) return rounded.toString()
    if (rounded % 1.0 == 0.0) return rounded.toInt().toString()
    val sign = if (scaled < 0) "-" else ""
    val magnitude = abs(scaled).toLong()
    val fraction = (magnitude % factor).toString().padStart(digits, '0')
    return sign + (magnitude / factor) + "." + fraction
}

/**
 * One measurement in its original units. Switching units only changes its representation.
 * At a new print density the same physical length may represent a different number of pixels.
 */
data class CanvasLength(val value: Double, val unit: CanvasUnit, val dpi: Int) {
    fun pixelsAt(targetDpi: Int): Int {
        if (unit != CanvasUnit.PX || targetDpi.safeDpi() == dpi.safeDpi()) return unitToPx(value, unit, targetDpi)
        return unitToPx(inches(value, unit, dpi), CanvasUnit.INCH, targetDpi)
    }

    /** Five fractional digits for editing, independent of the lower precision used in print-size hints. */
    fun inputText(target: CanvasUnit, targetDpi: Int): String {
        if (target == CanvasUnit.PX) return pixelsAt(targetDpi).toString()
        val converted = if (target == unit) value else fromInches(inches(value, unit, dpi), target, targetDpi)
        val text = decimal(converted, 100_000, 5)
        return if ('.' in text) text.trimEnd('0') else text
    }
}
