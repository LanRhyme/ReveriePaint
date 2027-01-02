// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.canvas

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.StrokeContact
import com.reverie.paint.model.StrokeLift

/** 仅接收这支笔的真实 UP。历史 MOVE 已在 handleToolMove 中按同一 pointerIndex 消费。 */
internal fun CanvasTouchView.readStrokeLift(
    event: MotionEvent,
    stylus: Boolean,
    last: StrokeContact,
    project: Boolean = false,
): StrokeLift? {
    if (event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_POINTER_UP) return null
    val index = event.actionIndex
    if (index !in 0 until event.pointerCount || event.getPointerId(index) != strokeOwnerId) return null
    val screen = Offset(event.getX(index), event.getY(index))
    if (!screen.x.isFinite() || !screen.y.isFinite()) return null
    val doc = screenToDoc(screen)
    if (!doc.x.isFinite() || !doc.y.isFinite()) return null
    val pos = if (project) projectAssistPointIfLocked(firstDocPos, doc) else doc
    val scale = canvasZoom * canvasFitScale / density.coerceAtLeast(.5f)
    val pressure = if (stylus) event.getPressure(index) else 1f
    val tilt = event.getAxisValue(MotionEvent.AXIS_TILT, index)
    val orientation = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, index)
    val rotation = event.getAxisValue(MotionEvent.AXIS_RZ, index)
    updateStylusSensors(event, index, stylus)
    val validTilt = !stylus || (tilt.isFinite() && tilt >= 0f && orientation.isFinite())
    if (validTilt) resolveStrokeTilt(touchTiltX, touchTiltY, pos.x, pos.y)
    val lift = StrokeLift(
        pos.x, pos.y, pressure,
        if (validTilt && strokeTiltX.isFinite()) strokeTiltX else last.tiltX,
        if (validTilt && strokeTiltY.isFinite()) strokeTiltY else last.tiltY,
        if (rotation.isFinite() && touchRotation.isFinite()) touchRotation else last.rotation,
        event.eventTime,
    )
    return lift.takeIf { it.validAfter(last.x, last.y, last.time, scale) }
}
