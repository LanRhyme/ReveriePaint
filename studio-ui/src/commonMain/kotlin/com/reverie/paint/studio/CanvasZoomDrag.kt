// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.CanvasFit
import com.reverie.paint.model.CanvasZoomGesture

/** Drop stale gestures after an independent transform, fit change or resize. */
internal class CanvasZoomDrag(
    private val viewport: StudioViewport,
    origin: Offset,
    time: Long,
    private val density: Float,
) {
    private val initial = viewport.view
    private var last = initial
    private val width = viewport.width
    private val height = viewport.height
    private var scale = viewport.scale
    private val mirror = viewport.mirrored
    private val flip = viewport.flippedY
    private val minimum = CanvasFit.minimumZoom(infinite = false, fitScale = scale / initial.zoom)
    private val gesture = CanvasZoomGesture().apply {
        begin(origin.x, origin.y, initial.zoom, initial.panX, initial.panY, time)
    }

    fun update(point: Offset, time: Long, released: Boolean): Boolean {
        if (viewport.locked || viewport.view !== last || width != viewport.width || height != viewport.height ||
            scale != viewport.scale || mirror != viewport.mirrored || flip != viewport.flippedY
        ) return false
        if (gesture.update(point.x, point.y, width, height, density, minimum, time, released)) {
            viewport.applyGesture(initial.copy(zoom = gesture.zoom, panX = gesture.panX, panY = gesture.panY))
            last = viewport.view
            scale = viewport.scale
        }
        return true
    }
}
