/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** View-local coordinates, before cursor prediction. A repeat belongs to the original key press. */
internal class ShortcutZoom {
    private var x = Float.NaN
    private var y = Float.NaN
    private var liftedAt = 0L
    private var pointWidth = 0
    private var pointHeight = 0
    private var anchorX = 0f
    private var anchorY = 0f
    private var held = false

    fun point(px: Float, py: Float, width: Int, height: Int, upTime: Long = 0L) {
        x = px
        y = py
        pointWidth = width
        pointHeight = height
        liftedAt = upTime
    }

    fun leave() {
        x = Float.NaN
    }

    fun reset() {
        leave()
        held = false
    }

    fun hasPoint(width: Int, height: Int, now: Long): Boolean =
        width == pointWidth && height == pointHeight && x >= 0f && x < width && y >= 0f && y < height &&
            (liftedAt == 0L || now - liftedAt in 0L..1500L)

    fun step(
        zoom: Float, rotation: Float, panX: Float, panY: Float,
        width: Int, height: Int, now: Long, increase: Boolean, repeat: Boolean,
        minimumZoom: Float = 0.1f,
    ): CanvasViewportTransform? {
        if (width <= 0 || height <= 0 || !zoom.isFinite() || zoom <= 0 || !rotation.isFinite()) return null
        if (!repeat) {
            val valid = hasPoint(width, height, now)
            anchorX = if (valid) x - width / 2f else 0f
            anchorY = if (valid) y - height / 2f else 0f
            held = true
        } else if (!held) return null
        // A pinch may have taken the view outside the keyboard range. Never step backwards.
        val next = if (increase) minOf(zoom * 1.2f, maxOf(zoom, 16f))
                   else maxOf(zoom / 1.2f, minOf(zoom, minimumZoom))
        if (next == zoom) return null
        val ratio = next.toDouble() / zoom
        val nx = (anchorX + (panX.toDouble() - anchorX) * ratio).toFloat()
        val ny = (anchorY + (panY.toDouble() - anchorY) * ratio).toFloat()
        if (!nx.isFinite() || !ny.isFinite()) return null
        return CanvasViewportTransform(next, rotation, nx, ny)
    }
}
