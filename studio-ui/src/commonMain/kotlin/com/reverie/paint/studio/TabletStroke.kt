// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.model.PenTilt

/** The host matches optional OS pen packets to primary mouse events on the same rendering surface. */
fun interface TabletPressureSource {
    fun pressure(event: PointerEvent): Float?
    /** Only read immediately after a successful pressure match for this event. */
    fun matchedTilt(): PenTilt = PenTilt.Upright
    fun matchedEraser(): Boolean = false
    /** Deliver intermediate positions once, synchronously, immediately after matching a drag. */
    fun replayMotion(sink: TabletMotionSink) {}
    fun acquire() {}
    fun release() {}
}

/** Offsets are in physical pixels relative to the matched endpoint, before the canvas transform. */
fun interface TabletMotionSink {
    /** Return true only if the canvas accepted the point. */
    fun sample(dx: Float, dy: Float, beforeMillis: Long, pressure: Float, tilt: PenTilt): Boolean
}

val LocalTabletPressureSource = staticCompositionLocalOf<TabletPressureSource?> { null }

/** A pad can be shown without an open painting or alongside another canvas. */
@Composable
fun rememberTabletPressureSource(): TabletPressureSource? {
    val source = LocalTabletPressureSource.current ?: return null
    DisposableEffect(source) {
        source.acquire()
        onDispose { source.release() }
    }
    return source
}

/** Keep the last matched pressure through a missing packet, never through a new press. */
class TabletStroke(private val source: TabletPressureSource?) {
    private var last = 0f
    private var eraser = false
    private var matchedDrag = false
    var tilt = PenTilt.Upright
        private set
    val active get() = last > 0f

    fun isStylus(change: PointerInputChange) =
        active || change.type == PointerType.Stylus || change.type == PointerType.Eraser

    fun isEraser(change: PointerInputChange) = change.type == PointerType.Eraser ||
        (change.type == PointerType.Mouse && change.pressed && eraser)

    fun pressure(
        change: PointerInputChange, event: PointerEvent, enabled: Boolean = true, pending: Boolean = false,
    ): Float {
        matchedDrag = false
        if (!enabled || !change.previousPressed || change.type != PointerType.Mouse) {
            last = 0f
            eraser = false
            tilt = PenTilt.Upright
        }
        if (enabled && source != null && change.type == PointerType.Mouse && change.pressed &&
            event.buttons.isPrimaryPressed && !event.buttons.isTertiaryPressed && !event.buttons.isSecondaryPressed
        ) {
            val value = source.pressure(event)
            if (value != null && value > 0f && value <= 1f) {
                matchedDrag = active && change.previousPressed
                last = value.coerceAtLeast(.01f)
                tilt = source.matchedTilt()
                // A delayed first packet may still select the tool until the first dab reaches the engine.
                if (!change.previousPressed || pending) eraser = source.matchedEraser()
            }
        }
        return if (active) last else change.canvasPressure()
    }

    internal fun replayMotion(sink: TabletMotionSink) {
        if (matchedDrag) source?.replayMotion(sink)
        matchedDrag = false
    }
}
