// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** HSV sliders activate a random sensor only when the preset has no active curve. */
fun DynamicOptionConfig.withColorJitter(amount: Double): DynamicOptionConfig = when {
    amount !in 0.0..1.0 -> this
    amount > 1e-4 && !enabled -> copy(
        enabled = true,
        sensorId = BrushSensor.FUZZY.id,
        strength = if (strength > .001f) strength else 1f,
    )
    amount <= 1e-4 && enabled && sensorId == BrushSensor.FUZZY.id -> copy(enabled = false)
    else -> this
}

/** Toggling a curve must also update its scalar. Preserve a separately edited nonzero amount. */
fun DynamicOptionConfig.colorJitterAmount(previous: Double): Double = when {
    enabled && previous <= .001 -> strength.toDouble().coerceIn(.05, 1.0)
    !enabled && previous > .001 -> 0.0
    else -> previous
}
