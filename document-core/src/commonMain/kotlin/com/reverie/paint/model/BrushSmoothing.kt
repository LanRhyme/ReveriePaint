// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** A complete filter snapshot. Only the legacy global path merges Basic strength with Streamline. */
data class BrushSmoothing(
    val mode: Int = BASIC,
    val strength: Double = 0.0,
    val options: StrokeFilterOptions = StrokeFilterOptions(),
    val minDistance: Double = 30.0,
    val maxDistance: Double = 30.0,
    val linked: Boolean = true,
    val pressure: Boolean = true,
    val scalable: Boolean = true,
    val tail: Double = 0.5,
) {
    val enabled get() = mode != OFF && (mode != BASIC || strength > 0.0)

    val shouldFinish get() = enabled && (mode != STABILIZER || options.finishCurve)

    fun resolve(custom: BrushSmoothing?, streamline: Double): BrushSmoothing {
        if (custom != null) return custom
        if (mode != BASIC || !streamline.isFinite() || streamline <= strength) return this
        return copy(strength = streamline.coerceAtMost(1.0))
    }

    companion object {
        const val OFF = 0
        const val BASIC = 1
        const val WEIGHTED = 2
        const val DYNAMIC = 3
        const val STABILIZER = 4
        const val PIXEL = 5
        const val MIN_DISTANCE = 1.0
        const val MAX_DISTANCE = 300.0
    }
}
