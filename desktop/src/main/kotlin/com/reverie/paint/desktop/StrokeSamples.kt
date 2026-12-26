// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.*
import kotlin.math.hypot

/**
 * UI-thread input filter. Freeze the scale and settings for a pen contact, reuse all history buffers
 * and emit the Android catch-up tail before the final native batch is drained.
 */
internal class StrokeSamples {
    private val filter = StrokeSmoothingSession()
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

    fun begin(
        x: Float, y: Float, p: Float, time: Long,
        settings: BrushSmoothing, pressureStrength: Float, zoom: Float, density: Float,
    ) {
        this.pressureStrength = pressureStrength
        this.zoom = zoom.toDouble()
        scale = zoom / density
        pressure = p.toDouble()
        filter.activeSmoothing = settings
        rawX = if (pixel) StrokeFilters.center(x) else x
        rawY = if (pixel) StrokeFilters.center(y) else y
        previousTime = time
        filter.beginStrokeSmoothing(rawX, rawY, pressure, 0.0, 0.0, 0.0, time)
    }

    fun sample(x: Float, y: Float, p: Float, time: Long): Boolean {
        val dt = if (previousTime > 0 && time > previousTime) (time - previousTime).coerceAtMost(100L) else 4L
        previousTime = time
        pressure = PressureSmoothingMath.step(pressure, p.toDouble(), pressureStrength, dt)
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
