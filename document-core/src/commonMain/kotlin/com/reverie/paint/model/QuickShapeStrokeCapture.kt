/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.hypot

/** Bounded, allocation-free collection of the effective samples actually sent to the brush engine. */
class QuickShapeStrokeCapture(private val capacity: Int = QuickShapeReplay.MAX_SAMPLES) {
    companion object {
        const val DEFAULT_HOLD_DELAY_MS = 450
        const val MIN_HOLD_DELAY_MS = 150
        const val MAX_HOLD_DELAY_MS = 1200
        private const val SLOP_DP = 5f
        private const val MIN_TRAVEL_DP = 48f

        fun holdDelayMs(value: Int): Int = value.coerceIn(MIN_HOLD_DELAY_MS, MAX_HOLD_DELAY_MS)
    }

    private val data = FloatArray(capacity * 6)
    var count = 0
        private set
    var overflowed = false
        private set
    var travelled = 0f
        private set
    private var anchorX = 0f
    private var anchorY = 0f
    var lastMovementMs = 0L
        private set

    fun begin(screenX: Float, screenY: Float, nowMs: Long) {
        count = 0
        overflowed = !screenX.isFinite() || !screenY.isFinite()
        travelled = 0f
        anchorX = screenX; anchorY = screenY; lastMovementMs = nowMs
    }

    /** Pass screen coordinates, not document coordinates. Reset the host timer only on a true result. */
    fun movedOnScreen(screenX: Float, screenY: Float, nowMs: Long, density: Float): Boolean =
        density.isFinite() && density > 0f && moved(screenX, screenY, nowMs, SLOP_DP * density)

    /** Recheck at the deadline, before fitting. The host owns pointer capture and tool eligibility. */
    fun ready(nowMs: Long, density: Float, delayMs: Int = DEFAULT_HOLD_DELAY_MS): Boolean =
        !overflowed && count >= 6 && density.isFinite() && density > 0f && travelled >= MIN_TRAVEL_DP * density &&
            nowMs >= lastMovementMs && nowMs - lastMovementMs >= holdDelayMs(delayMs)

    fun moved(screenX: Float, screenY: Float, nowMs: Long, slopPx: Float): Boolean {
        val distance = hypot(screenX - anchorX, screenY - anchorY)
        if (overflowed || !distance.isFinite() || distance <= slopPx) return false
        travelled += distance
        anchorX = screenX; anchorY = screenY; lastMovementMs = nowMs
        return true
    }

    fun append(x: Float, y: Float, pressure: Float, tiltX: Float, tiltY: Float, rotation: Float = 0f) {
        if (overflowed) return
        if (count == capacity || !x.isFinite() || !y.isFinite() || !pressure.isFinite() ||
            !tiltX.isFinite() || !tiltY.isFinite()
        ) {
            overflowed = true
            return
        }
        val i = count++ * 6
        data[i] = x; data[i + 1] = y; data[i + 2] = pressure
        data[i + 3] = tiltX
        data[i + 4] = tiltY
        data[i + 5] = BarrelRotationPolicy.strokeComponent(rotation.toDouble()).toFloat()
    }

    fun recognize(recognizeArcs: Boolean = false, relaxed: Boolean = false,
                  recognizeQuadrilaterals: Boolean = false, recognizeCurves: Boolean = false): QuickShapeResult? =
        if (overflowed) null else QuickShapeFitter.fit(
            (0 until count).map { Point2D(data[it * 6], data[it * 6 + 1]) },
            recognizeArcs, relaxed, recognizeQuadrilaterals, recognizeCurves)

    fun snapshot(): FloatArray = data.copyOf(count * 6)
}
