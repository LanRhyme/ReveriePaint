/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.Tool
import com.reverie.paint.model.shortcutBrushSize

internal fun ShortcutInput.contactTool(): Tool? = when (action) {
    DragAction.ZOOM -> Tool.ZOOM
    DragAction.ERASE -> Tool.ERASER
    DragAction.PICK -> Tool.PICKER
    else -> null
}

internal fun CanvasTouchView.pickShortcutLayer() {
    val owner = vm ?: return
    if (isInteracting || isTransformActive || filterSessionActive) return
    val point = owner.lastPointerScreenPosition
    if (point != null && owner.documentTasks.shortcutZoom.hasPoint(viewW, viewH, SystemClock.uptimeMillis())) {
        owner.triggerSelectLayerAtPoint(point, screenToDoc(point))
    } else {
        owner.shortcutInput.pickLayer = true
        owner.showActionToast(R.string.shortcut_pick_hint, R.drawable.ic_layers)
    }
}

internal fun CanvasTouchView.handleShortcutTouch(event: MotionEvent): Boolean {
    val owner = vm ?: return false
    val input = owner.shortcutInput
    if (event.actionMasked == MotionEvent.ACTION_DOWN && !filterSessionActive) {
        if (input.pickLayer) {
            input.pickLayer = false
            input.consumingPick = true
            val point = Offset(event.x, event.y)
            owner.triggerSelectLayerAtPoint(point, screenToDoc(point))
        } else if (input.action == DragAction.SIZE) {
            input.resizing = true
            input.sizeBefore = owner.brushSize
            input.sizeX = event.x
        }
    }
    if (input.consumingPick) return true
    if (!input.resizing) return false
    when (event.actionMasked) {
        MotionEvent.ACTION_MOVE -> {
            val size = shortcutBrushSize(input.sizeBefore, event.x - input.sizeX, density)
            owner.updateBrushSize(size, commit = false)
            owner.triggerCanvasCirclePreview(PaintViewModel.CanvasCirclePreviewKind.BRUSH_SIZE)
        }
        MotionEvent.ACTION_UP -> owner.updateBrushSize(owner.brushSize)
        MotionEvent.ACTION_CANCEL -> owner.updateBrushSize(input.sizeBefore)
    }
    return true
}

internal fun PaintViewModel.finishShortcutContact(cancel: Boolean) {
    val input = shortcutInput
    input.down = false
    input.consumingPick = false
    input.resizing = false
    // ACTION_CANCEL ends this pointer stream, not the physical keys held for the next one.
    syncShortcutDrag()
    if (cancel || input.toolHold?.press?.released == true) endTemporaryToolHold(force = cancel)
}
