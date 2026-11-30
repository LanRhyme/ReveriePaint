/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.MotionEvent
import com.reverie.paint.core.brushstore.BrushApply
import com.reverie.paint.model.BarrelRollState
import kotlin.math.abs

/** 推给 UI (光标朝向) 的最小角度步进: 传感器可达数百 Hz, 逐样本推会造成失效风暴 (issue #262) */
private const val CURSOR_ROLL_UI_STEP = 2.0

/** 加载笔刷预设或调整 Pro 笔尖角度时，在渲染线程调用。 */
internal fun PaintViewModel.tipAngleForBase(base: Double, sensor: String = brushRotationSensor): Double {
    renderBrushBaseAngle = base
    renderUsesRotationSensor = sensor == "rotation"
    return if (renderUsesRotationSensor) base else base + renderBarrelRoll
}

internal fun PaintViewModel.applyBarrelRoll(degrees: Double) {
    runCore(render = false) {
        // 由笔身旋转驱动的预设已经通过动态曲线处理每次落印的角度。
        if (!renderUsesRotationSensor) BrushApply.engine.setBrushAngle(renderBrushBaseAngle + degrees)
        renderBarrelRoll = degrees
        // 引擎角度逐样本更新 (笔迹精度优先); 只有变化超过阈值才推给 UI 驱动光标朝向,
        // 2° 的量化在 10dp 级光标刻度上完全不可见, 但能把高频失效压到最低。
        if (degrees == 0.0 || abs(degrees - cursorPostedRoll) >= CURSOR_ROLL_UI_STEP) {
            cursorPostedRoll = degrees
            mainHandler.post { appliedBarrelRoll = degrees }
        }
    }
}

internal fun PaintViewModel.clearBarrelRoll() {
    val roll = barrelRoll ?: return
    barrelRoll = null
    if (roll.appliedDegrees != 0.0) applyBarrelRoll(0.0)
}

internal fun BarrelRollState.penPostureDegrees(event: MotionEvent, index: Int, history: Int): Double {
    if (event.getToolType(index) != MotionEvent.TOOL_TYPE_STYLUS) return Double.NaN
    val time = if (history < 0) event.eventTime else event.getHistoricalEventTime(history)
    return sampleAt(event.deviceId, time)
}
