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
    fun acquire() {}
    fun release() {}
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
    var tilt = PenTilt.Upright
        private set
    val active get() = last > 0f

    fun isStylus(change: PointerInputChange) =
        active || change.type == PointerType.Stylus || change.type == PointerType.Eraser

    fun pressure(change: PointerInputChange, event: PointerEvent, enabled: Boolean = true): Float {
        if (!enabled || !change.previousPressed || change.type != PointerType.Mouse) {
            last = 0f
            tilt = PenTilt.Upright
        }
        if (enabled && source != null && change.type == PointerType.Mouse && change.pressed &&
            event.buttons.isPrimaryPressed && !event.buttons.isTertiaryPressed && !event.buttons.isSecondaryPressed
        ) {
            val value = source.pressure(event)
            if (value != null && value > 0f && value <= 1f) {
                last = value.coerceAtLeast(.01f)
                tilt = source.matchedTilt()
            }
        }
        return if (active) last else change.canvasPressure()
    }
}
