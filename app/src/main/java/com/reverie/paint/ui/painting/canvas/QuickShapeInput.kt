/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.core.*
import com.reverie.paint.model.*

/** Take ownership of the open brush stroke once, before the pen leaves the screen. */
internal fun CanvasTouchView.recognizeHeldShape() {
    val v = vm ?: return
    val capture = v.quickShapeCapture ?: return
    if (!strokeStarted || !v.quickShapeEnabled || effTool() != Tool.BRUSH || v.isQuickShapeEditing ||
        capture.travelled < 48f * density || !QuickShapeAssistPolicy.isQuickShapeAllowed(v.drawingGuide) ||
        SystemClock.uptimeMillis() - capture.lastMovementMs < v.quickShapeHoldDelayMs.coerceIn(150, 1200)
    ) return
    val result = capture.recognize(
        v.quickShapeArcEnabled, v.quickShapeRelaxedEnabled, v.quickShapeQuadrilateralEnabled, v.quickShapeCurveEnabled,
    ) ?: return
    val shape = if (result.type == QuickShapeType.LINE && result.points.size == 2) {
        val a = snapPointToPanelBorders(result.points[0])
        val b = snapPointToPanelBorders(result.points[1])
        result.copy(points = listOf(a, b), center = (a + b) / 2f)
    } else result
    val symmetry = v.drawingGuide.takeIf { it.mode == GuideMode.SYMMETRY && it.assistedDrawing }
    realInk.releaseAndCatchUp()
    if (!v.beginQuickShape(shape, capture.snapshot(), symmetry)) return
    shapeHoldInput.begin(v.activeQuickShape ?: shape)
    removeCallbacks(longPressRunnable)
    isPendingLongPress = false
    longPressToken++
    cachedDriver?.feedbackManager?.setWritingHapticsEnabled(false)
    cachedDriver?.feedbackManager?.stopStrokeSound()
    clearAllEvasionState(v)
    resetMirrorBranches()
    safeEndSymmetryUndoMacro()
    strokeStarted = false
    strokeAbortedUntilUp = false
    resetAssistState()
    clearPredictionState(triggerInvalidate = true)
    clearTouchCursor(triggerInvalidate = true)
    currentStrokeDocPos = Offset.Zero
    firstDocPos = Offset.Zero
    shapeEndDocPos = Offset.Zero
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

internal class QuickShapeInput {
    var pointerId = -1
    var position = Offset.Zero
    private var base: QuickShapeResult? = null
    private var start = Point2D(0f, 0f)
    private var constrained = false
    private var last = Offset.Zero
    private var down: MotionEvent? = null
    private var pending: MutableList<MotionEvent>? = null
    val waiting get() = pending != null

    fun begin(shape: QuickShapeResult) {
        base = shape
        start = Point2D(position.x, position.y)
        last = position
        constrained = false
    }

    fun reset() {
        base = null
        down?.recycle()
        down = null
        pending?.forEach { it.recycle() }
        pending = null
    }

    fun dispatch(view: CanvasTouchView, event: MotionEvent): Boolean {
        val v = view.vm ?: return true
        pending?.let { queue ->
            // Bound a slow render handoff. Keep pointer transitions and the most recent move.
            if (queue.size >= 128 && event.actionMasked == MotionEvent.ACTION_MOVE &&
                queue.last().actionMasked == MotionEvent.ACTION_MOVE
            ) {
                queue.removeAt(queue.lastIndex).recycle()
            }
            queue.add(MotionEvent.obtain(event))
            return true
        }
        val draft = v.quickShapeDraft ?: return true
        if (v.quickShapeCommitting) return true
        when (draft.stage) {
            QuickShapeStage.HOLDING -> {
                val index = event.findPointerIndex(pointerId)
                val lift = event.actionMasked == MotionEvent.ACTION_UP ||
                    (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == index)
                if (event.actionMasked == MotionEvent.ACTION_CANCEL || index < 0 ||
                    (lift && isPointerCanceledEvent(event))) {
                    finish(view)
                    v.cancelQuickShape()
                } else if (lift) {
                    finish(view)
                    v.finishQuickShapeDrag()
                    v.onStylusStrokeEnded()
                    draft.stage = QuickShapeStage.READY
                } else {
                    val point = view.screenToDoc(Offset(event.getX(index), event.getY(index)))
                    val modifier = (0 until event.pointerCount).any { i ->
                        i != index && event.getToolType(i) == MotionEvent.TOOL_TYPE_FINGER &&
                            !(event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == i)
                    }
                    // Keep a perfect form when the modifier lifts first. Resume free rotation from here.
                    if (constrained && !modifier) {
                        position = point
                        begin(v.activeQuickShape ?: return true)
                        return true
                    }
                    val scale = (view.canvasFitScale * view.canvasZoom).coerceAtLeast(0.0001f)
                    if (modifier == constrained && (point - last).getDistance() * scale < view.density * 0.8f) {
                        return true
                    }
                    val wasConstrained = constrained
                    constrained = modifier
                    last = point
                    val updated = QuickShapeHold.transform(
                        base ?: return true, start, Point2D(point.x, point.y), modifier, v.quickShapeAngleSnapEnabled,
                    )
                    if (updated != v.activeQuickShape) {
                        v.activeQuickShape = updated
                        val animate = modifier && !wasConstrained
                        v.requestQuickShapePreview(updated, animate = animate, dragging = !animate)
                    }
                }
            }
            QuickShapeStage.READY -> continueDrawing(view, v, event)
            QuickShapeStage.EDITING -> Unit
        }
        return true
    }

    private fun finish(view: CanvasTouchView) {
        base = null
        view.isInteracting = false
        view.maxTouchPointers = 0
        view.lastSingleFingerTapTimeMs = 0L
        view.clearTouchCursor(triggerInvalidate = true)
    }

    // A tap accepts without leaving a dot. Preserve the next stroke's down, history and pressure
    // across the asynchronous commit so it never races the open native brush transaction.
    private fun continueDrawing(view: CanvasTouchView, v: PaintViewModel, event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down?.recycle()
                down = MotionEvent.obtain(event)
            }
            MotionEvent.ACTION_CANCEL -> reset()
            MotionEvent.ACTION_UP -> {
                if (down == null) return
                reset()
                v.commitQuickShape()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                val first = down ?: return
                if (event.pointerCount == 1 &&
                    kotlin.math.hypot(event.x - first.x, event.y - first.y) < 2f * view.density) return
                down = null
                val events = mutableListOf(first, MotionEvent.obtain(event))
                pending = events
                v.commitQuickShape { success ->
                    if (pending !== events) return@commitQuickShape
                    pending = null
                    try {
                        if (success && view.vm === v && v.canvasHost === view && view.isAttachedToWindow) {
                            for (e in events) view.onTouchEvent(e)
                        }
                    } finally {
                        events.forEach { it.recycle() }
                    }
                }
            }
        }
    }
}
