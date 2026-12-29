// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.hypot

/** A pen can report full pressure until its first hardware sample. Keep detection across strokes. */
class SpeedPressureSource {
    private var hardwareDetected = false

    fun allowsSimulation(raw: Double, isStylus: Boolean, fingerOnly: Boolean): Boolean {
        if (!isStylus) return true
        if (raw in 0.001..0.985) hardwareDetected = true
        return !fingerOnly || (!hardwareDetected && raw >= .99)
    }
}

/** Raw pressure before curve mapping. The canvas and pressure test pad measure speed in screen dp. */
class StrokePressureInput {
    private val speed = SpeedPressureSimulator()
    private var influence = 0.0
    private var simulating = false
    private var scale = 1f
    private var lastX = 0f
    private var lastY = 0f
    private var previousTime = 0L
    var deltaMs = 0L
        private set

    fun begin(
        x: Float, y: Float, pressure: Float, time: Long, dpPerUnit: Float, speedInfluence: Float,
        simulate: Boolean = true,
    ): Double {
        scale = dpPerUnit
        influence = if (speedInfluence in .05f..1f) speedInfluence.toDouble() else 0.0
        lastX = x
        lastY = y
        previousTime = time
        deltaMs = 0L
        simulating = simulate && influence > 0.0
        if (!simulating) return pressure.toDouble()
        return (pressure * speed.beginStroke(influence, time)).coerceIn(.02, 1.0)
    }

    fun sample(x: Float, y: Float, pressure: Float, time: Long, simulate: Boolean = true): Double {
        deltaMs = if (previousTime > 0 && time > previousTime) (time - previousTime).coerceAtMost(100L) else 4L
        previousTime = time
        if (influence == 0.0) return pressure.toDouble()
        if (!simulate) {
            simulating = false
            lastX = x
            lastY = y
            return pressure.toDouble()
        }
        if (!simulating) {
            speed.beginStroke(influence, time)
            simulating = true
        }
        val distance = hypot((x - lastX).toDouble(), (y - lastY).toDouble())
        lastX = x
        lastY = y
        val dp = if (scale > .0005f) distance * scale else distance
        return (pressure * speed.onMove(dp, time, influence)).coerceIn(.02, 1.0)
    }
}
