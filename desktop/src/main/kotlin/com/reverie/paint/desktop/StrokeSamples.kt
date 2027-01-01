// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.*
import kotlin.math.hypot

/**
 * UI-thread input filter. Freeze the scale and settings for a pen contact, reuse all history buffers
 * and emit the Android catch-up tail before the final native batch is drained.
 */
internal class StrokeSamples(private val source: SpeedPressureSource = SpeedPressureSource()) {
    private val filter = StrokeSmoothingSession()
    private val input = StrokePressureInput()
    private var curve: List<Offset>? = null
    private var brushPressure: BrushPressure? = null
    private var fingerOnly = true
    private var pressureStrength = 0f
    private var pressure = 1.0
    private var scale = 1f
    private var zoom = 1.0
    private var rawX = 0f
    private var rawY = 0f
    private var deltaX = 0f
    private var deltaY = 0f
    private var taperLength = 0f
    private val pixel get() = filter.activeSmoothing.mode == BrushSmoothing.PIXEL
    val x get() = filter.smoothedStrokeX
    val y get() = filter.smoothedStrokeY
    val p get() = filter.smoothedStrokePressure.toFloat()
    var tilt = PenTilt.Upright
        private set

    private fun mapPressure(raw: Double): Double {
        val brush = brushPressure
        if (brush?.enabled == false) return 1.0
        val global = curve?.let { points ->
            PressureCurveMath.map(points, raw.toFloat(), { it.x }, { it.y }).toDouble()
        } ?: raw
        return if (brush == null) global else BrushPressure.response(global, brush.curve)
    }

    fun begin(
        x: Float, y: Float, p: Float, time: Long,
        settings: BrushSmoothing, pressureStrength: Float, zoom: Float, density: Float,
        speedInfluence: Float = 0f,
        curve: List<Offset>? = null,
        taper: Float = 0f,
        diameter: Float = 0f,
        brushPressure: BrushPressure? = null,
        fingerOnly: Boolean = true,
        isStylus: Boolean = false,
        tilt: PenTilt = PenTilt.Upright,
    ) {
        this.curve = curve
        this.brushPressure = brushPressure
        this.pressureStrength = pressureStrength
        this.zoom = zoom.toDouble()
        scale = zoom / density
        this.fingerOnly = fingerOnly
        val simulate = source.allowsSimulation(p.toDouble(), isStylus, fingerOnly)
        pressure = mapPressure(input.begin(x, y, p, time, scale, speedInfluence, simulate))
        filter.activeSmoothing = settings
        deltaX = 0f
        deltaY = 0f
        taperLength = if (taper in 0f..1f && diameter in BrushSizeLimits.DIAMETERS) diameter * taper * .75f else 0f
        rawX = if (pixel) StrokeFilters.center(x) else x
        rawY = if (pixel) StrokeFilters.center(y) else y
        this.tilt = tilt
        filter.beginStrokeSmoothing(
            rawX, rawY, pressure, tilt.x.toDouble(), tilt.y.toDouble(), tilt.rotation.toDouble(), time,
        )
    }

    fun sample(
        x: Float, y: Float, p: Float, time: Long, isStylus: Boolean = false, tilt: PenTilt = PenTilt.Upright,
    ): Boolean {
        // Measure screen distance before pixel-centering. Freeze zoom and density at press.
        val simulate = source.allowsSimulation(p.toDouble(), isStylus, fingerOnly)
        val raw = input.sample(x, y, p, time, simulate)
        val dt = input.deltaMs
        pressure = PressureSmoothingMath.step(pressure, mapPressure(raw), pressureStrength, dt)
        val nextX = if (pixel) StrokeFilters.center(x) else x
        val nextY = if (pixel) StrokeFilters.center(y) else y
        deltaX = nextX - rawX
        deltaY = nextY - rawY
        rawX = nextX
        rawY = nextY
        val emitted = filter.smoothStrokeSample(
            rawX, rawY, pressure, tilt.x.toDouble(), tilt.y.toDouble(), tilt.rotation.toDouble(), time, dt, scale, zoom,
        )
        if (emitted) {
            this.tilt = PenTilt.of(
                filter.emittedTiltX.toFloat(), filter.emittedTiltY.toFloat(), filter.emittedRotation.toFloat(),
            )
        }
        return emitted
    }

    inline fun finish(emit: (Float, Float, Float) -> Unit) {
        val taper = !pixel && StrokeTailMath.taperWillRun(taperLength.toDouble(), deltaX, deltaY)
        if (!filter.activeSmoothing.shouldFinish && !taper) return
        val dx = rawX - x
        val dy = rawY - y
        val length = hypot(dx.toDouble(), dy.toDouble())
        val plan = StrokeTailMath.tailStepPlan(filter.activeSmoothing.shouldFinish, length, taper, pixel)
        var tailX = x
        var tailY = y
        var tailP = filter.smoothedStrokePressure
        for (step in 1..plan.catchUpSteps) {
            val t = step.toFloat() / plan.catchUpSteps
            val eased = StrokeTailMath.easeOutCubic(t)
            tailX = x + dx * eased
            tailY = y + dy * eased
            tailP = StrokeTailMath.tailPressure(filter.smoothedStrokePressure, pressure, t)
            emit(tailX, tailY, tailP.toFloat())
        }
        if (plan.taperSteps == 0) return
        val distance = hypot(deltaX.toDouble(), deltaY.toDouble()).toFloat()
        val stepLength = taperLength / plan.taperSteps
        val stepX = deltaX / distance * stepLength
        val stepY = deltaY / distance * stepLength
        for (step in 1..plan.taperSteps) {
            tailX += stepX
            tailY += stepY
            tailP = StrokeTailMath.taperPressure(tailP, step, plan.taperSteps)
            emit(tailX, tailY, tailP.toFloat())
        }
    }
}
