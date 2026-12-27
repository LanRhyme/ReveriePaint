// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.*
import kotlin.math.hypot

/**
 * UI-thread input filter. Freeze the scale and settings for a pen contact, reuse all history buffers
 * and emit the Android catch-up tail before the final native batch is drained.
 */
internal class StrokeSamples {
    private val filter = StrokeSmoothingSession()
    private val speed = SpeedPressureSimulator()
    private var influence = 0.0
    private var lastX = 0f
    private var lastY = 0f
    private var curve: List<Offset>? = null
    private var pressureStrength = 0f
    private var pressure = 1.0
    private var scale = 1f
    private var zoom = 1.0
    private var rawX = 0f
    private var rawY = 0f
    private var previousTime = 0L
    private val pixel get() = filter.activeSmoothing.mode == BrushSmoothing.PIXEL
    val x get() = filter.smoothedStrokeX
    val y get() = filter.smoothedStrokeY
    val p get() = filter.smoothedStrokePressure.toFloat()

    private fun mapPressure(raw: Double): Double {
        val points = curve ?: return raw
        return PressureCurveMath.map(points, raw.toFloat(), { it.x }, { it.y }).toDouble()
    }

    fun begin(
        x: Float, y: Float, p: Float, time: Long,
        settings: BrushSmoothing, pressureStrength: Float, zoom: Float, density: Float,
        speedInfluence: Float = 0f,
        curve: List<Offset>? = null,
    ) {
        this.curve = curve
        this.pressureStrength = pressureStrength
        this.zoom = zoom.toDouble()
        scale = zoom / density
        influence = if (speedInfluence in .05f..1f) speedInfluence.toDouble() else 0.0
        lastX = x
        lastY = y
        pressure = if (influence == 0.0) p.toDouble() else {
            (p * speed.beginStroke(influence, time)).coerceIn(.02, 1.0)
        }
        pressure = mapPressure(pressure)
        filter.activeSmoothing = settings
        rawX = if (pixel) StrokeFilters.center(x) else x
        rawY = if (pixel) StrokeFilters.center(y) else y
        previousTime = time
        filter.beginStrokeSmoothing(rawX, rawY, pressure, 0.0, 0.0, 0.0, time)
    }

    fun sample(x: Float, y: Float, p: Float, time: Long): Boolean {
        val dt = if (previousTime > 0 && time > previousTime) (time - previousTime).coerceAtMost(100L) else 4L
        previousTime = time
        // Measure screen distance before pixel-centering. Freeze zoom and density at press.
        val input = if (influence == 0.0) p.toDouble() else {
            val pixels = hypot((x - lastX).toDouble(), (y - lastY).toDouble())
            lastX = x
            lastY = y
            val dp = if (scale > .0005f) pixels * scale else pixels
            (p * speed.onMove(dp, time, influence)).coerceIn(.02, 1.0)
        }
        pressure = PressureSmoothingMath.step(pressure, mapPressure(input), pressureStrength, dt)
        rawX = if (pixel) StrokeFilters.center(x) else x
        rawY = if (pixel) StrokeFilters.center(y) else y
        return filter.smoothStrokeSample(rawX, rawY, pressure, 0.0, 0.0, 0.0, time, dt, scale, zoom)
    }

    inline fun finish(emit: (Float, Float, Float) -> Unit) {
        if (!filter.activeSmoothing.shouldFinish) return
        val dx = rawX - x
        val dy = rawY - y
        val length = hypot(dx.toDouble(), dy.toDouble())
        val count = if (pixel && length > .5) 1 else StrokeTailMath.catchUpStepCount(length)
        for (step in 1..count) {
            val t = step.toFloat() / count
            val eased = StrokeTailMath.easeOutCubic(t)
            val p = StrokeTailMath.tailPressure(filter.smoothedStrokePressure, pressure, t)
            emit(x + dx * eased, y + dy * eased, p.toFloat())
        }
    }
}
