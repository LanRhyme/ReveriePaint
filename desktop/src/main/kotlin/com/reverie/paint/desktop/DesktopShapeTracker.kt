// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeStrokeCapture
import com.reverie.paint.studio.QuickShapeOptions
import javax.swing.Timer

/** EDT only. One buffer per session. Revisit a deadline only after a movement outside the dead zone. */
internal class DesktopShapeTracker {
    private val capture = QuickShapeStrokeCapture()
    private val timer = Timer(0) { checkHold() }.apply { isRepeats = false }
    private var action: ((QuickShapeResult, Point2D, FloatArray) -> Unit)? = null
    private var scale = 1f
    private var density = 1f
    private var lastX = 0f
    private var lastY = 0f
    private var options = QuickShapeOptions()

    private fun now() = System.nanoTime() / 1_000_000L

    fun begin(
        x: Float, y: Float, pressure: Float, scale: Float, density: Float, options: QuickShapeOptions,
        tilt: PenTilt = PenTilt.Upright,
        onHold: (QuickShapeResult, Point2D, FloatArray) -> Unit,
    ) {
        cancel()
        this.options = options
        this.scale = scale
        this.density = density
        action = onHold
        capture.begin(x * scale, y * scale, now())
        capture.append(x, y, pressure, tilt.x, tilt.y, tilt.rotation)
    }

    fun record(x: Float, y: Float, pressure: Float, tilt: PenTilt = PenTilt.Upright) {
        if (action != null) capture.append(x, y, pressure, tilt.x, tilt.y, tilt.rotation)
    }

    fun move(x: Float, y: Float) {
        if (action == null) return
        lastX = x
        lastY = y
        if (capture.movedOnScreen(x * scale, y * scale, now(), density) && !timer.isRunning) {
            timer.initialDelay = QuickShapeStrokeCapture.holdDelayMs(options.delayMs)
            timer.start()
        }
    }

    private fun checkHold() {
        val recognize = action ?: return
        val time = now()
        val remaining = QuickShapeStrokeCapture.holdDelayMs(options.delayMs) - (time - capture.lastMovementMs)
        if (remaining > 0) {
            timer.initialDelay = remaining.toInt()
            timer.start()
            return
        }
        if (!capture.ready(time, density, options.delayMs)) return
        val result = with(options) { capture.recognize(arcs, relaxed, quadrilaterals, curves) } ?: return
        cancel()
        recognize(result, Point2D(lastX, lastY), capture.snapshot())
    }

    fun cancel() {
        if (action == null) return
        timer.stop()
        action = null
    }
}
