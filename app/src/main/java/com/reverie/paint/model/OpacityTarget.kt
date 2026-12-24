/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Shared opacity controls follow the active tool. Brush-specific editors bypass this mapping. */
internal enum class OpacityTarget(private val minimum: Double) {
    BRUSH(0.0),
    FILL(0.0),
    GRADIENT(0.01);

    fun clamp(value: Double): Double = if (value.isFinite()) value.coerceIn(minimum, 1.0) else 1.0

    companion object {
        fun forTool(toolId: String): OpacityTarget = when (toolId) {
            Tool.FILL.id -> FILL
            Tool.GRADIENT.id -> GRADIENT
            else -> BRUSH
        }
    }
}
