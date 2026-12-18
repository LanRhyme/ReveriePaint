/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.floor

/** Estimate the visible diameter from three short cross sections of the last native stroke. */
internal object QuickShapeWidth {
    fun measure(
        samples: FloatArray, nominal: Float, fallback: Float, pixel: (Int, Int) -> Int?,
    ): Float {
        if (samples.size < 18 || nominal !in 2f..2048f) return fallback
        val widths = FloatArray(3)
        for (site in 1..3) {
            val i = ((samples.size / 6 - 1) * site / 4).coerceAtLeast(1) * 6
            val dx = samples[i + 6] - samples[i - 6]
            val dy = samples[i + 7] - samples[i - 5]
            val length = hypot(dx, dy)
            if (length < 0.001f) return fallback
            val x = samples[i]
            val y = samples[i + 1]
            fun sample(d: Float) = pixel(
                floor(x - d * dy / length).toInt(), floor(y + d * dx / length).toInt(),
            )
            val center = sample(0f) ?: return fallback
            var width = 0f
            for (sign in -1..1 step 2) {
                var low = 0f
                var high = nominal * 0.75f + 2f
                val background = sample(high * sign) ?: return fallback
                if (difference(center, background) < 48) return fallback
                repeat(10) {
                    val mid = (low + high) / 2f
                    val color = sample(mid * sign) ?: return fallback
                    if (difference(color, center) < difference(color, background)) low = mid else high = mid
                }
                width += (low + high) / 2f
            }
            widths[site - 1] = width
        }
        widths.sort()
        val median = widths[1]
        if (widths[2] - widths[0] > maxOf(2f, median * 0.25f)) return fallback
        return if (median in 1f..(nominal * 1.1f)) median else fallback
    }

    private fun difference(a: Int, b: Int): Int {
        var sum = 0
        for (shift in 0..24 step 8) sum += abs(((a ushr shift) and 255) - ((b ushr shift) and 255))
        return sum
    }
}
