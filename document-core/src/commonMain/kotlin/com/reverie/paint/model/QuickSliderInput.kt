/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Fixed digits and a period separator, including trailing zeroes in rail labels. */
expect fun quickSliderFixed(value: Double, decimals: Int): String

/** Keypad values use pixels or percentages. Brush callbacks always receive the original units. */
class QuickSliderInput private constructor(
    val range: ClosedFloatingPointRange<Double>,
    val percent: Boolean,
    val decimals: Int,
) {

    fun text(value: Double): String {
        val display = if (percent) value * 100.0 else value
        val bounded = if (display.isFinite()) display.coerceIn(range) else range.start
        if (decimals == 0) return kotlin.math.round(bounded).toLong().toString()
        return quickSliderFixed(bounded, decimals).trimEnd('0').trimEnd('.')
    }

    fun toParameter(value: Double): Double? {
        if (!value.isFinite() || value !in range) return null
        return if (percent) value / 100.0 else value
    }

    companion object {
        // Some sliders use normalized fractions while color channels already use 0..100.
        fun slider(min: Float, max: Float, unit: String, decimals: Int = 4): QuickSliderInput {
            val percent = unit == "%" && min >= -1f && max <= 1f
            val scale = if (percent) 100.0 else 1.0
            val lower = min.toString().toDouble() * scale
            val upper = max.toString().toDouble() * scale
            return QuickSliderInput(lower..upper.coerceAtLeast(lower), percent, decimals)
        }

        fun size(min: Double, max: Double) = QuickSliderInput(min..max.coerceAtLeast(min), false, 2)
        fun percent(min: Double = 0.0) = QuickSliderInput(min * 100.0..100.0, true, 1)
    }
}
