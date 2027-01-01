// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.studio.resources.*
import kotlin.math.hypot

/** Uncommitted polygon vertices and hybrid strokes are input geometry, never document coverage. */
@Stable
class LassoDraft {
    private var subMode by mutableIntStateOf(LassoSubMode.FREEHAND)
    var mode: Int
        get() = subMode
        set(value) {
            if (value != subMode) clear()
            subMode = value.takeIf { it in LassoSubMode.FREEHAND..LassoSubMode.HYBRID } ?: LassoSubMode.FREEHAND
        }

    private var document: StudioDocument? = null
    private var points = FloatArray(128)
    private val segments = mutableListOf<Int>()
    private var used by mutableIntStateOf(0)
    private var committed = 0
    private var first = Offset.Zero
    private var last = Offset.Zero
    private var end by mutableStateOf(Offset.Zero)
    private var snap = 0f
    private var lastTap: Long? = null
    private var overflow = false

    var count by mutableIntStateOf(0)
        private set
    var drawing by mutableStateOf(false)
        private set
    val active get() = count > 0 || drawing
    val canFinish get() = used >= 6 && !overflow

    private fun closeToStart(point: Offset) =
        used >= 6 && hypot(point.x - points[0], point.y - points[1]) <= snap

    internal fun start(
        original: StudioDocument, point: Offset, time: Long, pixelsPerDp: Float,
        submit: (IntArray, StudioDocument) -> Unit,
    ) {
        if (document !== original) clear()
        if (!point.isFinite || !pixelsPerDp.isFinite() || pixelsPerDp <= 0f) return
        if (point.x < 0f || point.y < 0f || point.x >= original.width || point.y >= original.height) return
        document = original
        snap = 24f * pixelsPerDp
        val doubleTap = lastTap?.let { time - it in 0L until 350L && (point - first).getDistance() < snap } == true
        if (used >= 6 && (doubleTap || closeToStart(point))) {
            finish(original, submit)
            return
        }
        drawing = true
        lastTap = time
        first = point
        end = point
        if (mode == LassoSubMode.HYBRID) append(point)
    }

    /** Polygon selection takes vertices at pointer down. Only the Finish command closes it. */
    internal fun addVertex(original: StudioDocument, point: Offset): Boolean {
        if (document !== original) clear()
        if (drawing || !point.isFinite || used >= SelectionShape.MAX_POINTS * 2) return false
        if (point.x < 0f || point.y < 0f || point.x >= original.width || point.y >= original.height) return false
        document = original
        // Keep the exact pointer location for the polygon preview, especially at high zoom.
        append(point, polygon = true)
        commitSegment()
        return true
    }

    private fun append(point: Offset, polygon: Boolean = false) {
        val doc = document ?: return
        if (used >= SelectionShape.MAX_POINTS * 2) {
            overflow = true
            return
        }
        if (used == points.size) points = points.copyOf(used * 2)
        // Lasso snapping and segment previews still use the integer samples accepted by the engine.
        points[used] = if (polygon) point.x else point.x.toInt().coerceIn(0, doc.width).toFloat()
        points[used + 1] = if (polygon) point.y else point.y.toInt().coerceIn(0, doc.height).toFloat()
        used += 2
        last = point
    }

    internal fun move(point: Offset) {
        if (!drawing || !point.isFinite) return
        end = point
        if (mode == LassoSubMode.HYBRID && SelectionShape.shouldSample(point.x, point.y, last.x, last.y)) {
            append(point)
        }
    }

    internal fun release(current: StudioDocument, submit: (IntArray, StudioDocument) -> Unit) {
        if (!drawing) return
        if (document !== current) return clear()
        drawing = false
        if (overflow) return cancelStroke()
        // Android closes an existing polygon without appending the stroke that returned to its start.
        if (committed >= 6 && closeToStart(end)) return finish(current, submit)
        val tap = used - committed <= 6 && (end - first).getDistance() < snap / 3f
        if (mode == LassoSubMode.POLYLINE || tap) {
            used = committed
            append(end)
            if (overflow) return cancelStroke()
        }
        // A first loop or a third vertex only becomes a polygon after committing this segment.
        commitSegment()
        if (closeToStart(end)) finish(current, submit)
    }

    private fun commitSegment() {
        segments.add(committed)
        committed = used
        count = segments.size
    }

    fun finish(current: StudioDocument, submit: (IntArray, StudioDocument) -> Unit) {
        if (document !== current) return clear()
        if (!canFinish || drawing) return
        val result = IntArray(committed) { points[it].toInt() }
        clear()
        submit(result, current)
    }

    fun cancelStroke() {
        drawing = false
        used = committed
        lastTap = null
        overflow = false
    }

    fun undo() {
        if (drawing) return cancelStroke()
        if (segments.isEmpty()) return
        committed = segments.removeAt(segments.lastIndex)
        count = segments.size
        cancelStroke()
    }

    fun clear() {
        committed = 0
        count = 0
        document = null
        segments.clear()
        cancelStroke()
    }

    internal fun invalidateIfChanged(current: StudioDocument) {
        if (document !== current) clear()
    }

    /** A saved selection edit can change the mask and history without moving any input vertices. */
    fun afterSavedSelectionEdit(previous: StudioDocument, current: StudioDocument) {
        if (document !== previous || !active || drawing) return
        if (previous.width != current.width || previous.height != current.height) return
        document = current
    }

    internal fun draw(
        scope: DrawScope, path: Path, state: StudioState, mask: SelectionMask?, accent: Color, previous: Path?,
    ) {
        val scale = state.viewport.scale
        if (!active || document !== state.document || !scale.isFinite() || scale <= 0f) return
        fun vertex(i: Int) = Offset(points[i], points[i + 1])
        val origin = if (used > 0) vertex(0) else end
        val tip = if (drawing) end else vertex(used - 2)
        path.reset()
        path.fillType = PathFillType.EvenOdd
        path.moveTo(origin.x, origin.y)
        for (i in 2 until used step 2) path.lineTo(points[i], points[i + 1])
        if (drawing) path.lineTo(tip.x, tip.y)
        if (used >= 6 || (drawing && used >= 4)) {
            path.close()
            mask?.draw(scope, state, path, previous)
        } else if (previous != null) {
            mask?.draw(scope, state, previous, image = state.selectionMaskImage)
        }
        val phase = mask?.progress ?: 0f
        if (state.tool == StudioTool.SelectPolygon) {
            scope.drawPolygonBoundary(path, scale, phase, closed = used >= 6)
            for (i in 0 until used step 2) scope.drawPolygonVertex(vertex(i), scale, accent, first = i == 0)
            return
        }
        scope.drawLassoBoundary(path, scale, phase, multiPart = true)
        for (segment in 1 until count) {
            val joint = segments[segment] - 2
            if (joint > 0) scope.drawLassoJoint(vertex(joint), scale)
        }
        scope.drawLassoEndpoints(origin, tip, scale, state.selectionMode == 2, accent)
    }
}

/** A global undo reports the consumed step. The lasso's own undo control only changes its counter. */
fun StudioState.undoLassoPoint(fromHistory: Boolean = false) {
    if (!available(Command.UndoLassoPoint)) return
    lasso.invalidateIfChanged(document)
    if (lasso.drawing) return lasso.cancelStroke()
    if (lasso.count == 0) return
    lasso.undo()
    when {
        tool == StudioTool.SelectPolygon -> actions.show(Res.string.toast_undo_vertex, Res.drawable.ic_undo)
        fromHistory -> actions.show(Res.string.toast_undo_lasso_point, Res.drawable.ic_undo)
    }
}

/** Explicit Done ends a short draft too. Automatic closure still needs three sampled points. */
fun StudioState.finishLasso(submit: (IntArray, StudioDocument) -> Unit) {
    if (!available(Command.FinishLasso)) return
    lasso.invalidateIfChanged(document)
    if (lasso.canFinish) return lasso.finish(document, submit)
    if (lasso.count > 0 && tool == StudioTool.Lasso) {
        actions.show(Res.string.toast_selection_points_min, Res.drawable.ic_lasso)
    }
    lasso.clear()
}

/** The polygon tool always records single vertices, independently of the saved lasso mode. */
internal class LassoInput(
    private val state: StudioState,
    private val input: CanvasInput,
    private val submit: (IntArray, StudioDocument) -> Unit,
) : CanvasInput by input {
    private var captured = false
    private var pendingVertex = false

    override fun down(
        x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
        density: Float, isStylus: Boolean, tilt: PenTilt,
    ) {
        captured = tool == StudioTool.SelectPolygon ||
            (tool == StudioTool.Lasso && state.lasso.mode != LassoSubMode.FREEHAND)
        if (!captured) return input.down(x, y, pressure, tool, time, density, isStylus, tilt)
        if (state.busy) return
        if (tool == StudioTool.SelectPolygon) {
            pendingVertex = state.lasso.addVertex(state.document, Offset(x, y))
        } else {
            val pixelsPerDp = density / state.viewport.scale.coerceAtLeast(.01f)
            state.lasso.start(state.document, Offset(x, y), time, pixelsPerDp, submit)
        }
        // These tools own pointer down, bypassing the host's ordinary stroke-start dismissal.
        if (state.lasso.active) state.history.dismiss()
    }

    override fun move(
        x: Float, y: Float, pressure: Float, time: Long,
        isStylus: Boolean, tilt: PenTilt,
    ) {
        if (captured) state.lasso.move(Offset(x, y)) else input.move(x, y, pressure, time, isStylus, tilt)
    }

    override fun up() {
        if (captured) state.lasso.release(state.document, submit) else input.up()
        pendingVertex = false
        captured = false
    }

    override fun cancel() {
        when {
            pendingVertex -> state.lasso.undo()
            captured -> state.lasso.cancelStroke()
            else -> input.cancel()
        }
        pendingVertex = false
        captured = false
    }
}
