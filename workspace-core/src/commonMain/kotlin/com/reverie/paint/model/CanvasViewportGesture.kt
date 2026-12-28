// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** Tool.ZOOM uses the original press as pivot. Reuse the result fields on the Android move path. */
class CanvasZoomGesture {
    private var active = false
    private var startX = 0f
    private var startY = 0f
    private var startZoom = 1f
    private var startPanX = 0f
    private var startPanY = 0f
    private var startedAt = 0L
    var zoom = 1f
        private set
    var panX = 0f
        private set
    var panY = 0f
        private set

    fun begin(x: Float, y: Float, zoom: Float, panX: Float, panY: Float, time: Long) {
        active = x.isFinite() && y.isFinite() && zoom.isFinite() && zoom > 0f && panX.isFinite() && panY.isFinite()
        startX = x
        startY = y
        startZoom = zoom
        startPanX = panX
        startPanY = panY
        startedAt = time
    }

    fun cancel() {
        active = false
    }

    /** Return true only for a live drag beyond slop, or a quick tap on release. */
    fun update(
        x: Float, y: Float, width: Int, height: Int, density: Float, minimumZoom: Float, time: Long, released: Boolean,
    ): Boolean {
        if (!active) return false
        if (released) active = false
        if (!x.isFinite() || !y.isFinite() || width <= 0 || height <= 0 || !density.isFinite() ||
            density <= 0f || !minimumZoom.isFinite() || minimumZoom <= 0f || minimumZoom > 128f
        ) return false
        val dx = x - startX
        val dy = y - startY
        val distance = hypot(dx, dy)
        val slop = 8f * density
        val factor = if (released) {
            if (time - startedAt !in 0L..299L || distance >= slop) return false
            1.25f
        } else {
            if (distance < slop) return false
            val raw = dx + dy
            val delta = if (raw > 0f) raw - slop else raw + slop
            exp((delta / 300f).toDouble()).toFloat()
        }
        val target = (startZoom * factor).coerceIn(minimumZoom, 128f)
        val ratio = target / startZoom
        val pivotX = startX - width / 2f
        val pivotY = startY - height / 2f
        val nextX = pivotX - ratio * (pivotX - startPanX)
        val nextY = pivotY - ratio * (pivotY - startPanY)
        if (!nextX.isFinite() || !nextY.isFinite()) return false
        zoom = target
        panX = nextX
        panY = nextY
        return true
    }
}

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
