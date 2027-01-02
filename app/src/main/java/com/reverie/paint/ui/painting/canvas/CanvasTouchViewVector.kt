// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.withTranslation
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.VectorInkPreview.Companion.STRIDE
import com.reverie.paint.model.InfiniteTileWindow
import com.reverie.paint.model.StrokeFilters
import com.reverie.paint.model.StrokeFinishPath
import com.reverie.paint.model.StrokeLift
import com.reverie.paint.model.Tool
import com.reverie.paint.model.VectorInkMode
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Only the in-flight gesture lives here. The native document owns all committed lines. */
internal class VectorInkGesture {
    private var live: VectorInkPreview? = null
    private val samples = FloatArray(STRIDE * 16384)
    val finishPath = StrokeFinishPath()
    private var startTimeMs = 0L
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var length = 0
    private var overflow = false
    private var layer = 0L
    private var mode = VectorInkMode.DRAW
    private var width = 1f
    private var color = 0
    private var radius = 1f
    private var scale = 1f
    private var docToDpScale = 1f
    private var docW = 1
    private var docH = 1
    private var infinite = false
    val active get() = length > 0

    val showsEditCursor get() = active && mode != VectorInkMode.DRAW

    fun startPreview(vm: PaintViewModel) {
        if (active && (mode == VectorInkMode.DRAW || mode == VectorInkMode.TRIM || mode == VectorInkMode.ERASE)) {
            live = VectorInkPreview(vm, layer, samples, width, color, mode, radius)
        }
    }

    fun publish() {
        live?.publish(length)
    }

    fun cancel() {
        live?.close(cancel = true)
        live = null
        length = 0
        overflow = false
        path.rewind()
    }

    fun begin(
        vm: PaintViewModel,
        current: PaintViewModel.LayerUiState,
        erasing: Boolean,
        size: Double,
        rgb: Int,
        zoom: Float,
        density: Float,
    ) {
        cancel()
        layer = current.id
        mode = if (erasing) VectorInkMode.ERASE else vm.vectorInkMode
        if (mode == VectorInkMode.DRAW) vm.activeSmoothing = vm.effectiveSmoothing
        docW = vm.docWidth.coerceAtLeast(1)
        docH = vm.docHeight.coerceAtLeast(1)
        infinite = vm.isInfiniteCanvas
        val renderW = vm.displayTiles.drawable()?.grid?.width ?: vm.displayBitmap?.width ?: docW
        scale = (zoom * renderW / docW).coerceAtLeast(.001f)
        docToDpScale = scale / density.coerceAtLeast(.5f)
        width = size.toFloat().coerceIn(.1f, 2048f)
        radius = if (mode == VectorInkMode.TRIM) (10f * density / scale).coerceIn(.1f, 10000f) else width * .5f
        val alpha = (vm.brushOpacity * 255).roundToInt().coerceIn(0, 255)
        color = (rgb and 0xFFFFFF) or (alpha shl 24)
    }

    fun sample(
        vm: PaintViewModel, pos: Offset, pressure: Float,
        tiltX: Double, tiltY: Double, rotation: Double, timeMs: Long,
    ) {
        if (!pos.x.isFinite() || !pos.y.isFinite() || !pressure.isFinite()) return
        val type = mode.vectorSmoothingType(vm.activeSmoothingType)
        val target = strokeTarget(type, pos)
        if (!active) {
            val p = vm.computeEffectivePressure(pressure.toDouble())
            finishPath.begin(target.x, target.y, p, tiltX, tiltY, rotation, timeMs)
            if (type != PaintViewModel.SMOOTHING_OFF) {
                vm.beginStrokeSmoothing(target.x, target.y, p, tiltX, tiltY, rotation, timeMs)
            }
            append(target, p.toFloat(), tiltX, tiltY, rotation, timeMs)
            return
        }

        // Record real history even when the filter or the vector preview drops a sample.
        val smooth = type != PaintViewModel.SMOOTHING_OFF
        val dt = if (smooth) vm.strokeSampleInterval(timeMs) else 0L
        val p = when {
            pressure <= 0f -> finishPath.last.pressure
            smooth -> vm.smoothMappedPressure(pressure.toDouble(), dt)
            else -> vm.computeEffectivePressure(pressure.toDouble())
        }
        finishPath.record(target.x, target.y, p, tiltX, tiltY, rotation, timeMs)
        if (!smooth) {
            append(target, p.toFloat(), tiltX, tiltY, rotation, timeMs)
            return
        }
        if (vm.smoothStrokeSample(target.x, target.y, p, tiltX, tiltY, rotation, timeMs, dt, docToDpScale)) {
            append(
                Offset(vm.smoothedStrokeX, vm.smoothedStrokeY), vm.smoothedStrokePressure.toFloat(),
                vm.emittedTiltX, vm.emittedTiltY, vm.emittedRotation, timeMs,
            )
        }
    }

    private fun strokeTarget(type: Int, pos: Offset): Offset =
        if (type == PaintViewModel.SMOOTHING_PIXEL) {
            Offset(StrokeFilters.center(pos.x), StrokeFilters.center(pos.y))
        } else {
            pos
        }

    private fun append(
        pos: Offset, pressure: Float, tiltX: Double, tiltY: Double, rotation: Double, timeMs: Long,
        terminal: Boolean = false,
    ) {
        if (!pos.x.isFinite() || !pos.y.isFinite() || !pressure.isFinite()) return
        if (infinite && (pos.x < -InfiniteTileWindow.LIMIT || pos.x >= InfiniteTileWindow.LIMIT ||
                pos.y < -InfiniteTileWindow.LIMIT || pos.y >= InfiniteTileWindow.LIMIT)
        ) return
        if (mode == VectorInkMode.JOIN && active) {
            length = STRIDE
            path.rewind()
        }
        val p = pressure.coerceIn(0f, 1f)
        if (active) {
            val x = samples[length - STRIDE]
            val y = samples[length - STRIDE + 1]
            val dx = pos.x - x
            val dy = pos.y - y
            val d = hypot(dx, dy)
            if (d == 0f && terminal) {
                // Only the private commit buffer may be overwritten. Preview readers have stopped.
                length -= STRIDE
            } else if (d * scale < .5f && !terminal) return
            when (mode) {
                VectorInkMode.DRAW, VectorInkMode.TRIM, VectorInkMode.ERASE -> Unit
                VectorInkMode.JOIN -> {
                    path.moveTo(x, y)
                    path.lineTo(pos.x, pos.y)
                }
                else -> path.lineTo(pos.x, pos.y)
            }
        } else {
            path.moveTo(pos.x, pos.y)
        }
        if (length >= samples.size) {
            overflow = true
            return
        }
        if (!active && !terminal) startTimeMs = timeMs
        finishPath.sent.set(pos.x, pos.y, p.toDouble(), tiltX, tiltY, rotation, timeMs)
        samples[length++] = pos.x
        samples[length++] = pos.y
        samples[length++] = p
        samples[length++] = tiltX.toFloat()
        samples[length++] = tiltY.toFloat()
        samples[length++] = rotation.toFloat()
        samples[length++] = (timeMs - startTimeMs).coerceAtLeast(0L).toFloat()
    }

    fun finish(vm: PaintViewModel, lift: StrokeLift?, cancelled: Boolean) {
        if (active && !cancelled) {
            live?.close(cancel = false)
            val type = mode.vectorSmoothingType(vm.activeSmoothingType)
            if (mode.appendVectorEndpoint(type, vm.activeSmoothing.options.finishCurve)) {
                if (lift != null) {
                    val target = strokeTarget(type, Offset(lift.x, lift.y))
                    val input = lift.pressure.coerceAtMost(1f).toDouble()
                    val p = when {
                        !lift.hasPressure -> finishPath.last.pressure
                        type == PaintViewModel.SMOOTHING_OFF -> vm.computeEffectivePressure(input)
                        else -> vm.smoothMappedPressure(input, vm.strokeSampleInterval(lift.time))
                    }
                    finishPath.record(target.x, target.y, p, lift.tiltX, lift.tiltY, lift.rotation, lift.time)
                }
                finishPath.finish(
                    type != PaintViewModel.SMOOTHING_OFF && vm.shouldFinishStroke,
                    type == PaintViewModel.SMOOTHING_PIXEL, 0f,
                )
                for (i in 0 until finishPath.count) {
                    val pt = finishPath.points[i]
                    append(
                        Offset(pt.x, pt.y), pt.pressure.toFloat(), pt.tiltX, pt.tiltY, pt.rotation, pt.time,
                        terminal = i == finishPath.count - 1,
                    )
                }
            }
            if (overflow) {
                vm.showActionToast(R.string.vector_ink_failed, R.drawable.ic_shape_bezier)
            } else {
                vm.commitVectorInk(layer, live, mode, samples.copyOf(length), width, color, radius)
                live = null
            }
        }
        cancel()
    }

    fun draw(canvas: Canvas, imgW: Float, imgH: Float) {
        if (!showsEditCursor) return
        canvas.withTranslation(-imgW * .5f, -imgH * .5f) {
            if (!infinite) canvas.clipRect(0f, 0f, imgW, imgH)
            canvas.scale(imgW / docW, imgH / docH)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = Morandi.accent.toArgb()
            val widthTool = mode == VectorInkMode.WIDEN || mode == VectorInkMode.NARROW
            paint.strokeWidth = if (widthTool) radius * 2 else 2f / scale
            if (widthTool) paint.alpha = 70
            if (widthTool || mode == VectorInkMode.JOIN) canvas.drawPath(path, paint)
            paint.alpha = 255
            paint.strokeWidth = 2f / scale
            canvas.drawCircle(samples[length - STRIDE], samples[length - STRIDE + 1], radius, paint)
            if (mode == VectorInkMode.JOIN) canvas.drawCircle(samples[0], samples[1], radius, paint)
        }
    }
}

internal fun CanvasTouchView.abortVectorInk(): Boolean {
    val gesture = vectorInk ?: return false
    if (!gesture.active) return false
    gesture.cancel()
    // Consume the remaining MOVE/UP events without starting a new stroke.
    toolBlockedUntilUp = true
    removeCallbacks(longPressRunnable)
    isPendingLongPress = false
    longPressToken++
    vm?.let { clearAllEvasionState(it) }
    invalidate()
    return true
}

internal fun CanvasTouchView.beginVectorInk(
    v: PaintViewModel,
    layer: PaintViewModel.LayerUiState,
    pos: Offset,
    pressure: Float,
    tool: Tool,
    tiltX: Double,
    tiltY: Double,
    rotation: Double,
    timeMs: Long,
) {
    val erasing = tool == Tool.ERASER || v.isEraserMode
    when {
        v.collab.isActive -> v.showActionToast(R.string.collab_layer_type_unsupported, R.drawable.ic_lock)
        tool != Tool.BRUSH && tool != Tool.ERASER ->
            v.showActionToast(R.string.vector_ink_rasterize, R.drawable.ic_rasterize)
        v.hasSelection && !erasing && v.vectorInkMode != VectorInkMode.DRAW ->
            v.showActionToast(R.string.vector_ink_selection, R.drawable.ic_select)
        else -> {
            v.discardTransientTransformSelection()
            val gesture = vectorInk ?: VectorInkGesture().also { vectorInk = it }
            gesture.begin(
                v, layer, erasing,
                if (tool == Tool.ERASER && this.tool != Tool.ERASER) v.getToolEffectiveSize("eraser") else v.brushSize,
                resolveBrushColorCached(v.brushColor),
                canvasFitScale * canvasZoom, density,
            )
            beginStrokeTilt(tiltX, tiltY, pos.x, pos.y)
            gesture.sample(
                v, pos, pressure,
                strokeTiltX, strokeTiltY, rotation, timeMs,
            )
            gesture.startPreview(v)
            invalidate()
        }
    }
}

internal fun CanvasTouchView.moveVectorInk(
    gesture: VectorInkGesture,
    v: PaintViewModel,
    event: MotionEvent,
    pointerIndex: Int,
    pos: Offset,
    pressure: Float,
    stylus: Boolean,
) {
    for (i in 0 until event.historySize) {
        val p = if (stylus) event.getHistoricalPressure(pointerIndex, i) else 1f
        val screen = Offset(event.getHistoricalX(pointerIndex, i), event.getHistoricalY(pointerIndex, i))
        val doc = screenToDoc(screen)
        updateStylusSensors(event, pointerIndex, stylus, historyPos = i)
        resolveStrokeTilt(touchTiltX, touchTiltY, doc.x, doc.y)
        gesture.sample(
            v, doc, p,
            strokeTiltX, strokeTiltY, touchRotation, event.getHistoricalEventTime(i),
        )
    }
    updateStylusSensors(event, pointerIndex, stylus)
    resolveStrokeTilt(touchTiltX, touchTiltY, pos.x, pos.y)
    gesture.sample(
        v, pos, pressure,
        strokeTiltX, strokeTiltY, touchRotation, event.eventTime,
    )
    gesture.publish()
    invalidate()
}
