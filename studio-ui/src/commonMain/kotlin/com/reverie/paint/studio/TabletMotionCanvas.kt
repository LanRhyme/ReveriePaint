// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.pointer.PointerInputChange
import com.reverie.paint.model.PenTilt

/** Reuse one receiver per canvas. The normal pointer path still owns the endpoint and the lift. */
internal class TabletMotionCanvas(private val state: StudioState, private val input: CanvasInput) : TabletMotionSink {
    private val doc = FloatArray(2)
    private var end = Offset.Zero
    private var previous = Offset.Zero
    private var endTime = 0L
    private var previousTime = 0L

    fun replay(tablet: TabletStroke, change: PointerInputChange, last: Offset): Offset {
        previous = last
        previousTime = change.previousUptimeMillis
        end = change.position
        endTime = change.uptimeMillis
        tablet.replayMotion(this)
        return previous
    }

    override fun sample(dx: Float, dy: Float, beforeMillis: Long, pressure: Float, tilt: PenTilt): Boolean {
        val point = end + Offset(dx, dy)
        if (!point.isFinite || point == previous || beforeMillis <= 0L || beforeMillis > endTime ||
            !pressure.isFinite() || pressure <= 0f || pressure > 1f
        ) return false
        val time = endTime - beforeMillis
        if (time <= previousTime) return false
        val keyboard = state.keyboard
        if (keyboard.pendingPress?.moved(point) == true) keyboard.pendingPress = null
        state.viewport.screenToDoc(point.x, point.y, doc)
        input.move(doc[0], doc[1], pressure.coerceAtLeast(.01f), time, true, tilt)
        previous = point
        previousTime = time
        return true
    }
}
