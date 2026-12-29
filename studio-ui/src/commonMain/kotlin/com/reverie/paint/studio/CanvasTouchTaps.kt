// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import com.reverie.paint.model.workspace.DockItem

/** A host may run the action only after removing the first tap's ink, if any. */
fun interface CanvasTap {
    fun consume(action: () -> Unit)
}

internal expect val PointerEvent.canvasClickCount: Int

/** Match CanvasTouchView's down-to-up and up-to-down windows. A pen always draws. */
internal class CanvasTouchTaps {
    private var generation = 0L
    private var start = Offset.Zero
    private var down = 0L
    private var lifted = 0L
    private var action = CanvasDoubleTap.None
    private var type = PointerType.Unknown
    private var tool = StudioTool.Brush
    private var first: CanvasTap? = null

    fun cancel() {
        generation++
        action = CanvasDoubleTap.None
        first = null
    }

    fun press(
        state: StudioState, input: CanvasInput, change: PointerInputChange, event: PointerEvent, density: Float,
    ): Boolean {
        val next = state.sampling.doubleTapAction
        val point = change.position
        val count = if (change.type == PointerType.Mouse) event.canvasClickCount else 0
        val tap = first
        val matches = tap != null && type == change.type && tool == state.tool && action == next &&
            (type == PointerType.Touch || count == 2) && change.uptimeMillis - lifted in 40L..350L &&
            (point - start).getDistance() < 36f * density
        cancel()
        if (next == CanvasDoubleTap.None || !state.available(Command.PickLayer)) return false
        if (matches) {
            val request = generation
            val anchor = state.layerHit.origin + point
            val doc = FloatArray(2)
            state.viewport.screenToDoc(point.x, point.y, doc)
            tap.consume {
                if (request != generation || state.busy || state.sampling.doubleTapAction != next ||
                    !state.available(Command.PickLayer)
                ) return@consume
                when (next) {
                    CanvasDoubleTap.SelectLayer -> input.selectLayerAtPoint(anchor, doc[0], doc[1])
                    // Android dispatchGestureAction(EYEDROPPER) opens the color panel.
                    CanvasDoubleTap.Eyedropper -> state.showPanel(DockItem.COLOR)
                    CanvasDoubleTap.FitCanvas -> state.viewport.fitCanvas()
                    CanvasDoubleTap.ResetRotation -> state.viewport.resetRotation()
                    CanvasDoubleTap.None -> Unit
                }
            }
            return true
        }
        // Require a native click sequence for mice, so nearby independent dabs stay independent.
        if (change.type == PointerType.Touch || count == 1) {
            start = point
            down = change.uptimeMillis
            action = next
            tool = state.tool
            type = change.type
        }
        return false
    }

    /** A pen-only finger tap has no stroke to finish or remove before executing a double tap. */
    fun release(state: StudioState, input: CanvasInput?, change: PointerInputChange, density: Float) {
        if (action != CanvasDoubleTap.None && action == state.sampling.doubleTapAction &&
            type == change.type && tool == state.tool && !state.quickShape.active &&
            change.uptimeMillis - down in 0L..<320L && (change.position - start).getDistance() < 16f * density
        ) {
            lifted = change.uptimeMillis
            first = if (input == null) CanvasTap { it() } else input.upForDoubleTap()
        } else {
            cancel()
            input?.up()
        }
    }
}
