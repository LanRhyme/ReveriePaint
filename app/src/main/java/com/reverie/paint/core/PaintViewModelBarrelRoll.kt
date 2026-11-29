/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.MotionEvent
import com.reverie.paint.core.brushstore.BrushApply

/** Preset loads and Pro angle edits use this on the render thread. */
internal fun PaintViewModel.tipAngleForBase(base: Double, sensor: String = brushRotationSensor): Double {
    renderBrushBaseAngle = base
    renderUsesRotationSensor = sensor == "rotation"
    return if (renderUsesRotationSensor) base else base + appliedBarrelRoll
}

internal fun PaintViewModel.applyBarrelRoll(degrees: Double) {
    runCore(render = false) {
        // A preset already driven by Rotation consumes roll through its per-dab sensor curve.
        if (!renderUsesRotationSensor) BrushApply.engine.setBrushAngle(renderBrushBaseAngle + degrees)
        appliedBarrelRoll = degrees
    }
}

internal fun PaintViewModel.clearBarrelRoll() {
    val roll = barrelRoll ?: return
    barrelRoll = null
    if (roll.appliedDegrees != 0.0) applyBarrelRoll(0.0)
}

internal fun PaintViewModel.penPostureDegrees(event: MotionEvent, index: Int, history: Int): Double {
    val roll = barrelRoll ?: return Double.NaN
    if (event.getToolType(index) != MotionEvent.TOOL_TYPE_STYLUS) return Double.NaN
    val time = if (history < 0) event.eventTime else event.getHistoricalEventTime(history)
    return roll.sampleAt(event.deviceId, time)
}
