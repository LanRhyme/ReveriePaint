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

    fun finish(): Boolean = locked == null && project(AssistedDrawingGeometry.SHORT_STROKE_COMMIT_DP)

    private fun project(threshold: Float): Boolean {
        val dx = pendingX - origin.x
        val dy = pendingY - origin.y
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
}
