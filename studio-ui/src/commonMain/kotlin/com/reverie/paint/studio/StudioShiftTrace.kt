// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.document.*
import com.reverie.paint.model.DragAction
import kotlin.math.pow

/** One transparent projection of a real key, independent of camera, onion skin and the playhead. */
typealias ShiftFrameRequest = (layerId: Long, time: Int, deliver: (ImageBitmap?) -> Unit) -> Unit

internal val StudioAnimationState.shiftAvailable get() = onShiftTrace != null && onShiftFrame != null

internal fun StudioState.shiftFrames(): ShiftTraceFrames {
    val timeline = animation.timeline ?: return ShiftTraceFrames()
    val layer = document.current ?: return ShiftTraceFrames()
    if (!layer.supportsPaint || layer.node.hasText || layer.node.maskSelected ||
        timeline.markerAt(document.active) != null
    ) return ShiftTraceFrames()
    return timeline.shiftTraceFrames(document.active)
}

internal fun ShiftTraceFrames.time(target: ShiftTraceTarget) =
    if (target == ShiftTraceTarget.PREV) previous else next

internal val ShiftTraceFrames.empty get() = previous == null && next == null

/** Keep both transforms when stepping through the first or last key. Prefer the side with an actual drawing. */
internal fun ShiftTraceState.availableSide(frames: ShiftTraceFrames) = when {
    frames.empty || frames.time(target) != null -> this
    frames.previous != null -> copy(target = ShiftTraceTarget.PREV)
    else -> copy(target = ShiftTraceTarget.NEXT)
}

internal fun StudioState.toggleShiftTrace(): Boolean {
    val old = animation.shiftTrace
    if (busy || keyboard.contact) return false
    val frames = shiftFrames()
    if (!old.active && (!animation.shiftAvailable || !timelineReady() || frames.empty)) return false
    val updated = if (old.active) old.toggle() else old.toggle().availableSide(frames)
    animation.shiftTrace = updated
    animation.onShiftTrace?.invoke(updated.active)
    return true
}

internal fun ShiftTraceState.replaceSelected(transform: ShiftTransform): ShiftTraceState =
    if (target == ShiftTraceTarget.PREV) copy(previous = transform) else copy(next = transform)

/** Capture the drawing and gesture target once. A stale sample cannot move a different layer or frame. */
internal class ShiftTraceDrag(
    private val state: StudioState, private val layerId: Long, private val time: Int,
    private val target: ShiftTraceTarget,
) {
    private val point = FloatArray(2)

    fun move(from: Offset, to: Offset, rotation: Float = 0f, zoom: Float = 1f) {
        val animation = state.animation
        val shift = animation.shiftTrace
        if (!shift.active || shift.target != target || shift.gestureMode != ShiftTraceGestureMode.ALIGN_FRAME ||
            state.document.current?.id != layerId || animation.timeline?.current != time ||
            !from.isFinite || !to.isFinite || !state.timelineReady()
        ) return
        val viewport = state.viewport
        // Both points use the same current viewport. Panning the canvas between samples adds no offset.
        viewport.screenToDoc(from.x, from.y, point)
        val x = point[0]
        val y = point[1]
        viewport.screenToDoc(to.x, to.y, point)
        val angle = if (viewport.mirrored != viewport.flippedY) -rotation else rotation
        animation.shiftTrace = shift.adjust(point[0] - x, point[1] - y, angle, zoom)
    }

    fun wheel(delta: Float, rotate: Boolean) {
        if (!delta.isFinite() || delta == 0f) return
        val ticks = -delta.toDouble() * state.appearance.gestures.wheelPercent / 100.0
        val angle = if (rotate) (ticks * 5.0).coerceIn(-15.0, 15.0).toFloat() else 0f
        val zoom = if (rotate) 1f else 1.2.pow(ticks).coerceIn(.7, 1.4).toFloat()
        move(Offset.Zero, Offset.Zero, angle, zoom)
    }
}

internal fun StudioState.shiftGesture(): ShiftTraceDrag? {
    val shift = animation.shiftTrace
    if (!shift.active || shift.gestureMode != ShiftTraceGestureMode.ALIGN_FRAME || !animation.shiftAvailable ||
        !timelineReady() || keyboard.holding || keyboard.drag.action != DragAction.OFF || layerHit.waiting
    ) return null
    val frames = shiftFrames()
    if (frames.empty) return null
    val side = shift.availableSide(frames)
    animation.shiftTrace = side
    val id = document.current?.id ?: return null
    val time = animation.timeline?.current ?: return null
    return ShiftTraceDrag(this, id, time, side.target)
}
