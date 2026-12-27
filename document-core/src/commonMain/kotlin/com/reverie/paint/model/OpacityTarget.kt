/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.round
import kotlin.math.ulp

/** Shared opacity controls follow the active tool. Brush-specific editors bypass this mapping. */
enum class OpacityTarget(private val minimum: Double) {
    BRUSH(0.0),
    FILL(0.0),
    GRADIENT(0.01);

    fun clamp(value: Double): Double = if (value.isFinite()) value.coerceIn(minimum, 1.0) else 1.0

    /** Keyboard steps stop at 1%, even where the full opacity slider allows zero. */
    fun stepped(value: Double, increase: Boolean): Double {
        val next = (clamp(value) + if (increase) 0.1 else -0.1).coerceIn(0.01, 1.0)
        // Brush and gradient settings can round-trip through Float between keystrokes. At 70% a
        // one-ulp error changes the rounded 8-bit alpha. Keep deliberate fractional percentages.
        val percent = round(next * 100) / 100
        return if (abs(next - percent) <= 1f.ulp) percent else next
    }

    companion object {
        fun forTool(toolId: String): OpacityTarget = when (toolId) {
            "fill" -> FILL
            "gradient" -> GRADIENT
            else -> BRUSH
        }
    }
}
