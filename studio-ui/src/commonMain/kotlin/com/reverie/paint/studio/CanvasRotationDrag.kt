// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.RotationSnapGesture
import com.reverie.paint.model.rotateAround

/** Capture the press as a fixed pivot. A reset, resize or other input ends this gesture. */
internal class CanvasRotationDrag(
    private val viewport: StudioViewport,
    origin: Offset,
    private val density: Float,
) {
    private val initial = viewport.view
    private var last = initial
    private val width = viewport.width
    private val height = viewport.height
    private val scale = viewport.scale
    private val mirror = viewport.mirrored
    private val flip = viewport.flippedY
    private val x = origin.x - width / 2f
    private val y = origin.y - height / 2f
    private val snap = RotationSnapGesture().apply { begin(initial.rotation) }

    fun move(dx: Float, threshold: Float): Boolean {
        if (viewport.locked || viewport.view !== last || width != viewport.width || height != viewport.height ||
            scale != viewport.scale || mirror != viewport.mirrored || flip != viewport.flippedY
        ) return false
        // 180 dp of travel turns the view by a quarter turn, independent of display density.
        val angle = snap.update(dx * .5f / density, threshold)
        val next = initial.rotateAround(angle, x, y) ?: return false
        viewport.applyGesture(next)
        last = viewport.view
        return true
    }
}
