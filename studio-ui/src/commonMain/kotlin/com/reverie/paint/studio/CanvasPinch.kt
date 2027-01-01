// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.model.QuickShapeViewportGesture
import com.reverie.paint.model.RotationSnapGesture
import com.reverie.paint.model.rotateAround
import kotlin.math.PI
import kotlin.math.atan2

/** Shared by the painting surface and full-canvas filter preview. */
internal class CanvasPinch(private val alignment: ShiftTraceDrag? = null) {
    private val pinch = QuickShapeViewportGesture()
    private val snap = RotationSnapGesture()
    private var time = 0L
    private var trackingPair = false
    private var pending: Origin? = null

    // Do not retain pointer events. Their order can change before the pair crosses the tap threshold.
    private class Origin(first: PointerInputChange, second: PointerInputChange) {
        private val firstId = first.id
        private val secondId = second.id
        private val a = first.position
        private val b = second.position

        fun point(change: PointerInputChange): Offset = when (change.id) {
            firstId -> a
            secondId -> b
            else -> change.previousPosition
        }

        fun rotation(first: PointerInputChange, second: PointerInputChange): Float {
            val from = point(second) - point(first)
            val to = second.position - first.position
            val cross = from.x * to.y - from.y * to.x
            val dot = from.x * to.x + from.y * to.y
            return (atan2(cross.toDouble(), dot.toDouble()) * (180.0 / PI)).toFloat()
        }
    }

    fun move(
        event: PointerEvent, viewport: StudioViewport, options: CanvasGestureOptions, density: Float,
        awaitingPairMotion: Boolean = false,
    ) {
        val first = event.changes.firstOrNull { it.pressed && it.type == PointerType.Touch } ?: return
        val second = event.changes.firstOrNull { it !== first && it.pressed && it.type == PointerType.Touch }
        if (second == null || event.changes.size != 2) {
            pinch.reset()
            // Android compensates for short gaps in the two touch streams. Compose preserves
            // the remaining pointer's identity, so no nearest-neighbour lookup is needed.
            if (second != null || !first.previousPressed || first.uptimeMillis - time !in 0L..<150L) {
                trackingPair = false
                pending = null
            }
            if (trackingPair) {
                time = first.uptimeMillis
                if (awaitingPairMotion) return
                val delta = first.position - (pending?.point(first) ?: first.previousPosition)
                pending = null
                if (delta.getDistance() < 60f * density) {
                    if (alignment == null) viewport.panGesture(delta.x, delta.y)
                    else alignment.move(first.previousPosition, first.position)
                }
            }
            return
        }
        trackingPair = true
        val center = (first.position + second.position) * .5f
        val previous = (first.previousPosition + second.previousPosition) * .5f
        if (first.uptimeMillis - time >= 150L || (center - previous).getDistance() > 80f * density) {
            pinch.reset()
            pending = null
        }
        time = first.uptimeMillis
        val origin = pending
        if (awaitingPairMotion && origin != null) return
        pending = null
        val view = viewport.view
        if (!pinch.update(
                first.id.value, first.position.x, first.position.y,
                second.id.value, second.position.x, second.position.y,
                viewport.width, viewport.height, view.zoom, view.panX, view.panY, viewport.locked,
            )
        ) {
            if (awaitingPairMotion) pending = Origin(first, second)
            snap.begin(view.rotation)
            return
        }
        if (alignment != null) {
            alignment.move(previous, center, event.calculateRotation(), event.calculateZoom())
            return
        }
        // As on Android, a locked two-finger gesture may pan but cannot rotate or zoom.
        if (viewport.locked) {
            viewport.applyShapeGesture(pinch)
            snap.begin(view.rotation)
            return
        }
        // Limit per-event jumps like CanvasTouchView. Both scale correction and rotation pivot at the new centroid.
        val x = center.x - viewport.width * .5f
        val y = center.y - viewport.height * .5f
        val zoom = pinch.zoom.coerceIn(view.zoom * .7f, view.zoom * 1.4f)
        val correction = zoom / pinch.zoom
        val moved = view.copy(
            zoom = zoom, panX = x + (pinch.panX - x) * correction, panY = y + (pinch.panY - y) * correction,
        )
        if (!moved.panX.isFinite() || !moved.panY.isFinite()) return
        val angle = if (options.rotation) {
            val rotation = origin?.rotation(first, second) ?: event.calculateRotation()
            snap.update(rotation.coerceIn(-15f, 15f), options.snapDegrees)
        } else view.rotation
        viewport.applyGesture(moved.rotateAround(angle, x, y) ?: return)
    }
}
