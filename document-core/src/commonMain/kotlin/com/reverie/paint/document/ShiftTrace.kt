// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.Point2D

/** Exact key times, never held exposures or snapshots of the composited canvas. */
data class ShiftTraceFrames(val previous: Int? = null, val next: Int? = null)

/** Editing neighbors follow the selected raster track, even outside a custom playback range. */
fun RasterTimeline.shiftTraceFrames(layer: Int): ShiftTraceFrames {
    val frames = tracks.firstOrNull { it.layer == layer }?.frames ?: return ShiftTraceFrames()
    val index = frames.binarySearchBy(current) { it.time }
    val right = if (index < 0) -index - 1 else index + 1
    val left = if (index < 0) right - 1 else index - 1
    return ShiftTraceFrames(frames.getOrNull(left)?.time, frames.getOrNull(right)?.time)
}

enum class ShiftTraceTarget { PREV, NEXT }

enum class ShiftTraceGestureMode { ALIGN_FRAME, MOVE_CANVAS }

/** Rotate and scale about canvas center, then translate in unscaled document pixels. */
data class ShiftTransform(
    val translation: Point2D = Point2D(0f, 0f),
    val rotation: Float = 0f,
    val scale: Float = 1f,
) {
    init {
        require(translation.x.isFinite() && translation.y.isFinite() && rotation.isFinite())
        require(scale in MIN_SCALE..MAX_SCALE)
    }

    companion object {
        const val MIN_SCALE = .05f
        const val MAX_SCALE = 20f
    }
}

/** Per-document view state. Never part of a raster snapshot, project resource or edit history. */
data class ShiftTraceState(
    val active: Boolean = false,
    val target: ShiftTraceTarget = ShiftTraceTarget.PREV,
    val gestureMode: ShiftTraceGestureMode = ShiftTraceGestureMode.ALIGN_FRAME,
    val previous: ShiftTransform = ShiftTransform(),
    val next: ShiftTransform = ShiftTransform(),
) {
    val selected: ShiftTransform get() = if (target == ShiftTraceTarget.PREV) previous else next

    /** Preserve both alignments across temporary exits. Re-enter in alignment mode. */
    fun toggle(): ShiftTraceState = if (active) copy(active = false)
        else copy(active = true, gestureMode = ShiftTraceGestureMode.ALIGN_FRAME)

    fun reset(target: ShiftTraceTarget? = null): ShiftTraceState = when (target) {
        ShiftTraceTarget.PREV -> copy(previous = ShiftTransform())
        ShiftTraceTarget.NEXT -> copy(next = ShiftTransform())
        null -> copy(previous = ShiftTransform(), next = ShiftTransform())
    }

    /** One alignment gesture sample, after applying the inverse canvas view to the pointer delta. */
    fun adjust(
        dx: Float = 0f, dy: Float = 0f, rotationDelta: Float = 0f, zoom: Float = 1f,
    ): ShiftTraceState {
        if (!active || gestureMode != ShiftTraceGestureMode.ALIGN_FRAME ||
            !rotationDelta.isFinite() || !zoom.isFinite() || zoom <= 0f
        ) return this
        val current = selected
        val x = current.translation.x + dx
        val y = current.translation.y + dy
        if (!x.isFinite() || !y.isFinite()) return this
        // Match the mobile gesture limits. Crossing the ±180° seam is a small rotation.
        val delta = degrees(rotationDelta).coerceIn(-15f, 15f)
        val scale = (current.scale * zoom.coerceIn(.7f, 1.4f))
            .coerceIn(ShiftTransform.MIN_SCALE, ShiftTransform.MAX_SCALE)
        val updated = ShiftTransform(Point2D(x, y), degrees(current.rotation + delta), scale)
        return if (target == ShiftTraceTarget.PREV) copy(previous = updated) else copy(next = updated)
    }

    private fun degrees(value: Float): Float {
        val angle = value % 360f
        return when {
            angle > 180f -> angle - 360f
            angle < -180f -> angle + 360f
            else -> angle
        }
    }
}
