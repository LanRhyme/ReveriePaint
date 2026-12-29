// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import com.reverie.paint.model.RotationSnap
import com.reverie.paint.model.rotateAround
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** Holding R or long pressing turns the view about its center. Keep the raw angle independent of cardinal snaps. */
internal class CanvasHoldRotation(
    private val viewport: StudioViewport,
    private val origin: Offset,
    time: Long,
    private val density: Float,
    private val longPress: Boolean = false,
) {
    private val startedAt = time
    private val initial = viewport.view
    private var last = initial
    private val width = viewport.width
    private val height = viewport.height
    private val scale = viewport.scale
    private val mirror = viewport.mirrored
    private val flip = viewport.flippedY
    private var previous = if (origin.isFinite) angle(origin) else Float.NaN
    private var anchored = !longPress
    private var raw = initial.rotation

    private fun angle(point: Offset): Float {
        val radians = atan2((point.y - height / 2f).toDouble(), (point.x - width / 2f).toDouble())
        return (radians * (180.0 / PI)).toFloat()
    }

    fun update(point: Offset, time: Long, released: Boolean): Boolean {
        if (viewport.locked || viewport.view !== last || width != viewport.width || height != viewport.height ||
            scale != viewport.scale || mirror != viewport.mirrored || flip != viewport.flippedY ||
            width <= 0 || height <= 0 || !previous.isFinite() || !point.isFinite || !density.isFinite() || density <= 0f
        ) return false
        val rotation = if (released) {
            // Android only uses the up position for tap detection, never for another turn.
            if (longPress || time - startedAt !in 0L..299L || (point - origin).getDistance() >= 8f * density) {
                return true
            }
            0f
        } else {
            val current = angle(point)
            // Android starts a gesture-bound turn on the first move after the timer fires.
            if (!anchored) {
                previous = current
                anchored = true
                return true
            }
            val delta = current - previous
            previous = current
            // Preserve the sign of exact half turns, as in CanvasView.normalizeAngle.
            raw += when {
                delta > 180f -> delta - 360f
                delta < -180f -> delta + 360f
                else -> delta
            }
            val target = RotationSnap.nearestMultiple(raw)
            if (abs(RotationSnap.shortestDelta(raw, target)) <= 2f) target else raw
        }
        val next = initial.rotateAround(rotation, 0f, 0f) ?: return false
        viewport.applyGesture(next)
        last = viewport.view
        return true
    }
}
