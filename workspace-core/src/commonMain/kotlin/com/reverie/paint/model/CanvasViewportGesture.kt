// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Keep subpixel scroll input between events, even when the next zoom rounds to the same Float. */
class CanvasScrollZoom {
    private var preciseZoom = 1.0
    private var last: CanvasViewportTransform? = null

    fun step(
        view: CanvasViewportTransform,
        delta: Float,
        sensitivity: Int,
        pivotX: Float,
        pivotY: Float,
    ): CanvasViewportTransform? {
        if (!delta.isFinite() || delta == 0f || sensitivity <= 0 ||
            !pivotX.isFinite() || !pivotY.isFinite() || !view.zoom.isFinite() || view.zoom <= 0f
        ) return null
        // A coarse wheel event retains the existing one-step behavior. Trackpads can send fractions.
        val ticks = -delta.toDouble().coerceIn(-1.0, 1.0) * sensitivity / 100.0
        val base = if (last === view) preciseZoom else view.zoom.toDouble()
        preciseZoom = (base * 1.2.pow(ticks)).coerceIn(minOf(.1, base), maxOf(16.0, base))
        val zoom = preciseZoom.toFloat()
        if (zoom == view.zoom) {
            last = view
            return null
        }
        val ratio = zoom.toDouble() / view.zoom
        val x = (pivotX + (view.panX.toDouble() - pivotX) * ratio).toFloat()
        val y = (pivotY + (view.panY.toDouble() - pivotY) * ratio).toFloat()
        if (!x.isFinite() || !y.isFinite()) return null
        return view.copy(zoom = zoom, panX = x, panY = y).also { last = it }
    }
}

/** The pivot is a screen offset from the viewport center. Rotate the original pan exactly once. */
fun CanvasViewportTransform.rotateAround(
    degrees: Float,
    pivotX: Float,
    pivotY: Float,
): CanvasViewportTransform? {
    if (!degrees.isFinite() || !rotation.isFinite()) return null
    val radians = RotationSnap.shortestDelta(rotation, degrees) * (PI / 180.0)
    val c = cos(radians)
    val s = sin(radians)
    val dx = panX.toDouble() - pivotX
    val dy = panY.toDouble() - pivotY
    val x = (pivotX + dx * c - dy * s).toFloat()
    val y = (pivotY + dx * s + dy * c).toFloat()
    if (!x.isFinite() || !y.isFinite()) return null
    return copy(rotation = degrees % 360f, panX = x, panY = y)
}
