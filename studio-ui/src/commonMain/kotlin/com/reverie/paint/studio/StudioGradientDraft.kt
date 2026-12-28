// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientHandleId

/** Document-space geometry shared by the Android and desktop canvas gestures. */
object GradientHandleGeometry {
    fun hit(
        start: Offset, end: Offset, point: Offset, density: Float, scale: Float,
        stops: List<GradientColorStop>, reverse: Boolean,
    ): Int {
        val radius = 28f * density / maxOf(.01f, scale)
        val axis = end - start
        val longAxis = axis.getDistance() > 10f
        if (longAxis) {
            for (display in 1 until stops.lastIndex) {
                val index = if (reverse) stops.lastIndex - display else display
                val position = stops[index].position
                val center = start + axis * (if (reverse) 1f - position else position)
                if ((point - center).getDistance() < radius) return GradientHandleId.STOP_BASE + display
            }
        }
        if ((point - start).getDistance() < radius) return GradientHandleId.START
        if ((point - end).getDistance() < radius) return GradientHandleId.END
        val t = if (longAxis) projection(axis, point - start).coerceIn(0f, 1f) else .5f
        if ((point - (start + axis * t)).getDistance() < radius) return GradientHandleId.MID_BODY
        return GradientHandleId.NONE
    }

    private fun projection(axis: Offset, delta: Offset) =
        (delta.x * axis.x + delta.y * axis.y) / axis.getDistanceSquared()

    fun stopPosition(start: Offset, end: Offset, point: Offset, reverse: Boolean): Float? {
        val axis = end - start
        if (axis.getDistanceSquared() <= 1f) return null
        val t = projection(axis, point - start)
        if (!t.isFinite()) return null
        return (if (reverse) 1f - t else t).coerceIn(.01f, .99f)
    }

    fun endAfterCreation(start: Offset, end: Offset, scale: Float): Offset {
        if ((end - start).getDistance() >= 4f) return end
        val span = 150f / maxOf(.1f, scale)
        return start + Offset(span, span)
    }
}

/** An editable, uncommitted gradient. The host owns committing to a document layer. */
@Stable
class StudioGradientDraft(private val state: StudioState) {
    var active by mutableStateOf(false)
        private set
    var start by mutableStateOf(Offset.Zero)
        private set
    var end by mutableStateOf(Offset.Zero)
        private set
    var handle by mutableIntStateOf(GradientHandleId.NONE)
        private set
    val dragging get() = handle != GradientHandleId.NONE

    private var creating = false
    private var down = Offset.Zero
    private var originalStart = Offset.Zero
    private var originalEnd = Offset.Zero
    private var track: GradientTrack? = null
    private var expectedStops = emptyList<GradientColorStop>()

    fun hit(point: Offset, density: Float): Int {
        if (!active || !point.isFinite) return GradientHandleId.NONE
        val gradient = state.gradient
        return GradientHandleGeometry.hit(
            start, end, point, density, state.viewport.scale,
            gradient.stops.takeIf { StudioGradient.validStops(it) }.orEmpty(), gradient.reverse,
        )
    }

    fun begin(point: Offset, handle: Int) {
        if (!point.isFinite || dragging) return
        if (handle == GradientHandleId.NONE) {
            active = true
            creating = true
            start = point
            end = point
        } else {
            if (!active) return
            if (handle !in GradientHandleId.START..GradientHandleId.MID_BODY) {
                val gradient = state.gradient
                if (!StudioGradient.validStops(gradient.stops)) return
                if (GradientHandleId.stopIndex(handle, gradient.stops.size, gradient.reverse) < 0) return
                track = GradientTrack(gradient.stops)
                expectedStops = gradient.stops
            }
        }
        down = point
        originalStart = start
        originalEnd = end
        this.handle = if (creating) GradientHandleId.END else handle
    }

    fun move(point: Offset) {
        if (!dragging || !point.isFinite) return
        when (handle) {
            GradientHandleId.START -> start = point
            GradientHandleId.END -> end = point
            GradientHandleId.MID_BODY -> {
                val delta = point - down
                start = originalStart + delta
                end = originalEnd + delta
            }
            else -> {
                val original = track ?: return
                val gradient = state.gradient
                if (gradient.stops !== expectedStops) return
                val position = GradientHandleGeometry.stopPosition(start, end, point, gradient.reverse) ?: return
                val index = GradientHandleId.stopIndex(handle, original.stops.size, gradient.reverse)
                val next = original.move(index, position)
                if (next == gradient.stops) return
                expectedStops = next
                state.gradient = gradient.copy(stops = next)
            }
        }
    }

    fun release(cancel: Boolean) {
        if (!dragging) return
        if (cancel) {
            if (creating) return clear()
            start = originalStart
            end = originalEnd
            val original = track
            if (original != null && state.gradient.stops === expectedStops) {
                state.gradient = state.gradient.copy(stops = original.stops)
            }
        } else if (creating) {
            end = GradientHandleGeometry.endAfterCreation(start, end, state.viewport.scale)
        }
        finishDrag()
    }

    private fun finishDrag() {
        handle = GradientHandleId.NONE
        creating = false
        track = null
        expectedStops = emptyList()
    }

    fun clear() {
        finishDrag()
        active = false
        start = Offset.Zero
        end = Offset.Zero
    }
}
