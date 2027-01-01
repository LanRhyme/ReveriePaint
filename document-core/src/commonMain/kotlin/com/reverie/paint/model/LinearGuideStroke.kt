// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.hypot

/**
 * Derive one affine map per branch at pen-down, from the same transformation as the Android brush.
 * The wide basis keeps rounding error small even when the symmetry origin is thousands of pixels away.
 */
fun DrawingGuideConfig.symmetryTransforms(width: Int, height: Int): FloatArray? {
    val count = symmetryBranchCount()
    if (count == 0 || !assistedDrawing || width <= 0 || height <= 0) return null
    val x = FloatArray(count)
    val y = FloatArray(count)
    val values = FloatArray(count * 6)
    val span = 8192f
    if (writeSymmetricPoints(0f, 0f, width, height, x, y) != count) return null
    for (i in 0 until count) {
        values[6 * i + 2] = x[i]
        values[6 * i + 5] = y[i]
    }
    for (axis in 0..1) {
        val u = if (axis == 0) span else 0f
        val v = if (axis == 1) span else 0f
        if (writeSymmetricPoints(u, v, width, height, x, y) != count) return null
        for (i in 0 until count) {
            val offset = i * 6
            values[offset + axis] = (x[i] - values[offset + 2]) / span
            values[offset + axis + 3] = (y[i] - values[offset + 5]) / span
        }
    }
    return values
}

/** Per-stroke axis lock. A short drag is resolved on release. Resting taps leave only a single dab. */
class LinearGuideStroke(
    private val guide: DrawingGuideConfig,
    private val origin: Point2D,
    private val width: Int,
    private val height: Int,
    private val dpPerPixel: Float,
) {
    private var locked: AssistedDrawingGeometry.LockedAssistRay? = null
    private val fisheye = if (guide.mode == GuideMode.PERSPECTIVE && guide.perspectiveFisheye) {
        FisheyeStroke(guide, origin, width, height)
    } else null
    private var pendingX = origin.x
    private var pendingY = origin.y
    var x = origin.x
        private set
    var y = origin.y
        private set

    fun sample(rawX: Float, rawY: Float): Boolean {
        if (!rawX.isFinite() || !rawY.isFinite()) return false
        pendingX = rawX
        pendingY = rawY
        return project(AssistedDrawingGeometry.DIRECTION_LOCK_THRESHOLD_DP)
    }

    fun finish(): Boolean = locked == null && fisheye?.locked != true &&
        project(AssistedDrawingGeometry.SHORT_STROKE_COMMIT_DP)

    private fun project(threshold: Float): Boolean {
        val dx = pendingX - origin.x
        val dy = pendingY - origin.y
        if (fisheye != null) {
            if (!fisheye.locked && hypot(dx, dy) * dpPerPixel < threshold) return false
            fisheye.project(pendingX, pendingY)
            x = fisheye.x
            y = fisheye.y
            return x.isFinite() && y.isFinite()
        }
        var axis = locked
        if (axis == null) {
            if (hypot(dx, dy) * dpPerPixel < threshold) return false
            axis = AssistedDrawingGeometry.selectLinearAssistRay(
                guide, origin, Point2D(pendingX, pendingY), width, height,
            ) ?: return false
            locked = axis
        }
        // Equivalent to projectPointOntoRay, with no per-sample Point2D allocation.
        val distance = dx * axis.dirX + dy * axis.dirY
        x = origin.x + distance * axis.dirX
        y = origin.y + distance * axis.dirY
        return x.isFinite() && y.isFinite()
    }

    fun interface Sink {
        fun emit(x: Float, y: Float, pressure: Float, time: Long, tilt: PenTilt)
    }

    /** Replay the projected points with their original sensor values, including before direction lock. */
    class Buffered(private val guide: LinearGuideStroke, private val sink: Sink) {
        private val times = LongArray(256)
        private val stride = 6
        private val points = FloatArray(times.size * stride)
        private var count = 0
        private var farthest = 0
        private var distance = 0f

        fun sample(x: Float, y: Float, pressure: Float, time: Long, tilt: PenTilt = PenTilt.Upright) {
            if (!x.isFinite() || !y.isFinite()) return
            if (guide.sample(x, y)) {
                if (count > 0) replay()
                sink.emit(guide.x, guide.y, pressure, time, tilt)
                return
            }
            if (count == times.size) return
            val offset = count * stride
            points[offset] = x
            points[offset + 1] = y
            points[offset + 2] = pressure
            points[offset + 3] = tilt.x
            points[offset + 4] = tilt.y
            points[offset + 5] = tilt.rotation
            times[count++] = time
            val d = hypot(x - guide.origin.x, y - guide.origin.y)
            if (d >= distance) {
                distance = d
                farthest = offset
            }
        }

        fun finish() {
            if (count == 0) return
            // Pen-up may drift back to the starting point. Use the farthest retained sample to resolve a short drag.
            guide.pendingX = points[farthest]
            guide.pendingY = points[farthest + 1]
            if (guide.finish()) replay()
            count = 0
        }

        private fun tiltAt(offset: Int) = PenTilt.of(points[offset + 3], points[offset + 4], points[offset + 5])

        private fun replay() {
            val axis = guide.locked
            val fish = guide.fisheye
            if (axis != null) {
                val origin = guide.origin
                val limit = ((guide.pendingX - origin.x) * axis.dirX +
                    (guide.pendingY - origin.y) * axis.dirY) * axis.forwardSign
                var previous = 0f
                for (i in 0 until count) {
                    val offset = i * stride
                    // Same monotone forward projection as projectPreLockForwardT, without boxing Point2D.
                    val raw = ((points[offset] - origin.x) * axis.dirX +
                        (points[offset + 1] - origin.y) * axis.dirY) * axis.forwardSign
                    val forward = raw.coerceIn(previous, limit.coerceAtLeast(previous))
                    if (forward - previous < .05f) continue
                    sink.emit(
                        origin.x + axis.dirX * axis.forwardSign * forward,
                        origin.y + axis.dirY * axis.forwardSign * forward,
                        points[offset + 2], times[i], tiltAt(offset),
                    )
                    previous = forward
                }
            } else if (fish != null) {
                for (i in 0 until count) {
                    val offset = i * stride
                    fish.project(points[offset], points[offset + 1])
                    sink.emit(fish.x, fish.y, points[offset + 2], times[i], tiltAt(offset))
                }
            }
            count = 0
        }
    }
}

/** Keep a single curve through pen-down. A stroke starting beyond the rim stays freehand. */
private class FisheyeStroke(
    guide: DrawingGuideConfig,
    private val origin: Point2D,
    width: Int,
    height: Int,
) {
    private val cx = (guide.fisheyeCenterX * width).toDouble()
    private val cy = (guide.fisheyeCenterY * height).toDouble()
    private val radius = (guide.fisheyeRadius * minOf(width, height)).toDouble().coerceAtLeast(1.0)
    private val freehand = hypot(origin.x - cx, origin.y - cy) > radius
    private val radial = guide.fisheyeSnapTarget == FISHEYE_SNAP_CENTER_RAY
    private var family = -1
    private var angle = 0.0
    val locked get() = freehand || family >= 0
    var x = origin.x
        private set
    var y = origin.y
        private set

    fun project(px: Float, py: Float) {
        if (freehand) {
            x = px
            y = py
            return
        }
        if (!locked) lock(px, py)
        FisheyeGuideGeometry.snapSample(px, py, cx, cy, radius, family, angle) { sx, sy ->
            x = sx
            y = sy
        }
    }

    private fun lock(px: Float, py: Float) = with(FisheyeGuideGeometry) {
        val (dx, dy, dz) = directionFromDocument(origin.x.toDouble(), origin.y.toDouble(), cx, cy, radius)
        if (radial) {
            family = 2
            angle = if (hypot(dx, dy) > 1e-6) azimuthOf(dx, dy) else azimuthOf(px - cx, py - cy)
        } else {
            family = chooseCurveFamily(
                dx, dy, dz, (px - origin.x).toDouble(), (py - origin.y).toDouble(), cx, cy, radius,
            )
            angle = if (family == 0) horizontalParameter(dx, dy, dz) else verticalParameter(dx, dy, dz)
        }
    }
}
