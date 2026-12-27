// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.pow

/** Applied to global stylus pressure before stroke smoothing. Curve IDs match the brush archive. */
data class BrushPressure(val enabled: Boolean = true, val curve: Int = 0) {
    init {
        require(curve in 0..3)
    }

    companion object {
        val Default = BrushPressure()

        fun response(global: Double, curve: Int): Double {
            val p = if (global.isFinite()) global.coerceIn(0.0, 1.0) else 1.0
            return when (curve) {
                1 -> p.pow(.6)
                2 -> p.pow(1.8)
                3 -> p * p * (3.0 - 2.0 * p)
                else -> p
            }
        }
    }
}
