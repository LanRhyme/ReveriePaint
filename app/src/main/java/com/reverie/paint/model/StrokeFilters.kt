/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** Reused for every sample of one pointer. Distances are in document pixels. */
internal class StrokeFilters {
    var x = 0f
        private set
    var y = 0f
        private set
    var pressure = 0.0
        private set
    var tiltX = 0.0
        private set
    var tiltY = 0.0
        private set
    var rotation = 0.0
        private set

    private var vx = 0.0
    private var vy = 0.0
    private var previousX = 0f
    private var previousY = 0f
    private val pending = Sample()
    private var hasPending = false

    private class Sample {
        var x = 0f
        var y = 0f
        var p = 0.0
        var tx = 0.0
        var ty = 0.0
        var angle = 0.0

        fun set(x: Float, y: Float, p: Double, tx: Double, ty: Double, angle: Double) {
            this.x = x
            this.y = y
            this.p = p
            this.tx = tx
            this.ty = ty
            this.angle = angle
        }
    }

    private val window = Array(MAX_SAMPLES) { Sample() }
    private var head = 0
    private var count = 1
    private var sumX = 0.0
    private var sumY = 0.0
    private var sumP = 0.0
    private var sumTx = 0.0
    private var sumTy = 0.0
    private var sumAngle = 0.0
    private var previousAngle = 0.0

    fun begin(x: Float, y: Float, p: Double, tx: Double, ty: Double, angle: Double, samples: Int) {
        this.x = x
        this.y = y
        pressure = p
        tiltX = tx
        tiltY = ty
        rotation = angle
        vx = 0.0
        vy = 0.0
        previousX = x
        previousY = y
        hasPending = false
        head = 0
        count = samples.coerceIn(1, MAX_SAMPLES)
        for (i in 0 until count) window[i].set(x, y, p, tx, ty, angle)
        sumX = x.toDouble() * count
        sumY = y.toDouble() * count
        sumP = p * count
        sumTx = tx * count
        sumTy = ty * count
        sumAngle = angle * count
        previousAngle = angle
    }

    /** KisToolDyna mass and quadratic drag. Split slow Android events into interpolated 4 ms steps. */
    fun dynamic(px: Float, py: Float, dtMs: Long, mass: Double, drag: Double) {
        val inertia = 1.0 + 159.0 * mass.coerceIn(0.0, 1.0)
        val resistance = drag.coerceIn(0.0, 1.0)
        val damping = 0.5 * resistance * resistance
        val duration = dtMs.coerceIn(1, 32) / 4.0
        val steps = ceil(duration).toInt()
        val dt = duration / steps
        val retain = Math.pow(1.0 - damping, dt)
        for (i in 1..steps) {
            val t = i.toDouble() / steps
            val targetX = previousX + (px - previousX) * t
            val targetY = previousY + (py - previousY) * t
            vx = (vx + (targetX - x) * dt / inertia) * retain
            vy = (vy + (targetY - y) * dt / inertia) * retain
            x = (x + vx * dt).toFloat()
            y = (y + vy * dt).toFloat()
        }
        previousX = px
        previousY = py
    }

    /** Constant-time rolling mean, initially padded with the pen-down sample. */
    fun stabilize(
        px: Float, py: Float, p: Double, tx: Double, ty: Double, angle: Double,
        delay: Double, sensors: Boolean,
    ): Boolean {
        if (delay > 0 && hypot((px - x).toDouble(), (py - y).toDouble()) <= delay) return false
        val old = window[head]
        // Unwrap across +180° / -180° before averaging barrel rotation.
        previousAngle += Math.IEEEremainder(angle - previousAngle, 360.0)
        sumX += px.toDouble() - old.x
        sumY += py.toDouble() - old.y
        sumP += p - old.p
        sumTx += tx - old.tx
        sumTy += ty - old.ty
        sumAngle += previousAngle - old.angle
        old.set(px, py, p, tx, ty, previousAngle)
        head = (head + 1) % count
        x = (sumX / count).toFloat()
        y = (sumY / count).toFloat()
        pressure = if (sensors) (sumP / count).coerceIn(0.0, 1.0) else p
        tiltX = if (sensors) sumTx / count else tx
        tiltY = if (sensors) sumTy / count else ty
        rotation = if (sensors) BarrelRotationPolicy.normalizeDegrees(sumAngle / count) else angle
        return true
    }

    /** Keep a neighboring cell tentative so diagonal corners replace an extra stair-step pixel. */
    fun pixel(px: Float, py: Float, p: Double, tx: Double, ty: Double, angle: Double): Boolean {
        val adjacent = abs(px - x) <= 1f && abs(py - y) <= 1f
        // A sparse sample may be waiting behind a tentative neighbor. Never drop that
        // distant point when the pointer immediately reverses direction.
        val flush = hasPending && (!adjacent || abs(pending.x - x) > 1f || abs(pending.y - y) > 1f)
        if (flush) {
            x = pending.x
            y = pending.y
            pressure = pending.p
            tiltX = pending.tx
            tiltY = pending.ty
            rotation = pending.angle
        } else if (!adjacent) {
            x = px
            y = py
            pressure = p
            tiltX = tx
            tiltY = ty
            rotation = angle
            return true
        }
        hasPending = px != x || py != y
        pending.set(px, py, p, tx, ty, angle)
        return flush
    }

    companion object {
        const val MAX_SAMPLES = 300
        fun center(coord: Float): Float = floor(coord) + 0.5f
    }
}

internal data class StrokeFilterOptions(
    val mass: Double = 0.01,
    val drag: Double = 0.98,
    val samples: Int = 20,
    val delay: Double = 0.0,
    val finishCurve: Boolean = true,
    val stabilizeSensors: Boolean = true,
    val weightedSpeed: Double = 2.5,
) {
    fun bounded(): StrokeFilterOptions = copy(
        mass = if (mass.isFinite()) mass.coerceIn(0.0, 1.0) else 0.01,
        drag = if (drag.isFinite()) drag.coerceIn(0.0, 1.0) else 0.98,
        samples = samples.coerceIn(1, StrokeFilters.MAX_SAMPLES),
        delay = if (delay.isFinite()) delay.coerceIn(0.0, 100.0) else 0.0,
        weightedSpeed = if (weightedSpeed.isFinite()) weightedSpeed.coerceIn(0.1, 10.0) else 2.5,
    )

    fun writeTo(json: JSONObject) {
        json.put("stroke_mass", mass)
        json.put("stroke_drag", drag)
        json.put("stroke_samples", samples)
        json.put("stroke_delay", delay)
        json.put("stroke_finish_curve", finishCurve)
        json.put("stroke_stabilize_sensors", stabilizeSensors)
        json.put("stroke_weighted_speed", weightedSpeed)
    }

    companion object {
        fun readFrom(json: JSONObject): StrokeFilterOptions {
            val defaults = StrokeFilterOptions()
            return StrokeFilterOptions(
                mass = json.optDouble("stroke_mass", defaults.mass),
                drag = json.optDouble("stroke_drag", defaults.drag),
                samples = json.optInt("stroke_samples", defaults.samples),
                delay = json.optDouble("stroke_delay", defaults.delay),
                finishCurve = json.optBoolean("stroke_finish_curve", defaults.finishCurve),
                stabilizeSensors = json.optBoolean("stroke_stabilize_sensors", defaults.stabilizeSensors),
                weightedSpeed = json.optDouble("stroke_weighted_speed", defaults.weightedSpeed),
            ).bounded()
        }
    }
}
