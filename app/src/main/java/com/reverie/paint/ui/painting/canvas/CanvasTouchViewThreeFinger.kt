/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import android.view.MotionEvent
import com.reverie.paint.core.brushSize
import com.reverie.paint.core.toolOpacity
import com.reverie.paint.core.updateBrushSize
import com.reverie.paint.core.updateToolOpacity
import com.reverie.paint.model.ThreeFingerSlide.Adjustment

/** Check before shortcut, picker and stylus dispatch: these can consume even UP and CANCEL. */
internal fun CanvasTouchView.canContinueThreeFingerSlide(event: MotionEvent): Boolean {
    val owner = vm ?: return false
    if (event.actionMasked != MotionEvent.ACTION_MOVE || event.pointerCount != 3 ||
        owner.isCanvasTouchDisabled || owner.isSpacePanning || owner.isRotateHolding ||
        !owner.brushSlideAdjustEnabled || owner.currentToolId != threeFingerSlideToolId ||
        !threeFingerSlide.ownsPreview(owner.canvasCirclePreviewRevision)
    ) return false
    for (pointerId in editMenuPointerIds) {
        val index = event.findPointerIndex(pointerId)
        if (index < 0) return false
        when (event.getToolType(index)) {
            MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER, MotionEvent.TOOL_TYPE_MOUSE -> return false
        }
    }
    return true
}

/** Consume the remaining fingers without rearming a slide, a tap or a long press. */
internal fun CanvasTouchView.finishThreeFingerSlide() {
    val adjustment = threeFingerSlide.adjustment ?: return
    editMenuPointersReleased = true
    editMenuSwipe.reject()
    removeCallbacks(threeFingerLongPressRunnable)
    removeCallbacks(continuousRedoRunnable)
    val owner = vm
    val release = threeFingerSlide.finish(owner?.canvasCirclePreviewRevision ?: -1L)
    if (owner == null || owner.canvasHost !== this) return
    if (release) owner.releaseCanvasCirclePreview()
    when (adjustment) {
        Adjustment.OPACITY -> owner.updateToolOpacity(owner.toolOpacity, commit = true, toolId = threeFingerSlideToolId)
        Adjustment.SIZE -> if (owner.currentToolId == threeFingerSlideToolId) owner.updateBrushSize(owner.brushSize)
        Adjustment.LIQUIFY_SIZE -> Unit // updateLiquifyBrushSize already persists each change.
    }
}
