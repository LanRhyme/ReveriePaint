// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.hypot

/** Raw pressure before curve mapping. The canvas and pressure test pad measure speed in screen dp. */
class StrokePressureInput {
    private val speed = SpeedPressureSimulator()
    private var influence = 0.0
    private var scale = 1f
    private var lastX = 0f
    private var lastY = 0f
    private var previousTime = 0L
    var deltaMs = 0L
        private set

    fun begin(x: Float, y: Float, pressure: Float, time: Long, dpPerUnit: Float, speedInfluence: Float): Double {
        scale = dpPerUnit
        influence = if (speedInfluence in .05f..1f) speedInfluence.toDouble() else 0.0
        lastX = x
        lastY = y
        previousTime = time
        deltaMs = 0L
        if (influence == 0.0) return pressure.toDouble()
        return (pressure * speed.beginStroke(influence, time)).coerceIn(.02, 1.0)
    }

    fun sample(x: Float, y: Float, pressure: Float, time: Long): Double {
        deltaMs = if (previousTime > 0 && time > previousTime) (time - previousTime).coerceAtMost(100L) else 4L
        previousTime = time
        if (influence == 0.0) return pressure.toDouble()
        val distance = hypot((x - lastX).toDouble(), (y - lastY).toDouble())
        lastX = x
        lastY = y
        val dp = if (scale > .0005f) distance * scale else distance
        return (pressure * speed.onMove(dp, time, influence)).coerceIn(.02, 1.0)
    }
}
