// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import com.reverie.paint.model.ShortcutRepeat
import com.reverie.paint.model.releaseTemporaryTool
import com.reverie.paint.model.shortcutBrushSize
import kotlin.time.TimeSource

/** Per-window input captures. Match releases by physical key even if a modifier was released first. */
internal class StudioKeyboard(private val state: StudioState) {
    val drag = StudioDragInput(state)
    private val clock = TimeSource.Monotonic.markNow()
    // The shared zoom model reserves time zero for a live hover.
    private val now get() = clock.elapsedNow().inWholeMilliseconds + 1L
    private var repeating = false
    private var last: Key? = null
    private var lastAction: StudioAction? = null
    private var lastTime = 0L
    private var hold: Hold? = null
    private var contactTool: StudioTool? = null
    val taps = CanvasTouchTaps()
    val multiTap = CanvasTapSequence(state)
    var pendingPress: PendingCanvasPress? = null
    private class SizeDrag(val x: Float, val density: Float, val initial: Double, val requested: Float)
    private var sizeDrag: SizeDrag? = null
    val resizing get() = sizeDrag != null
    val contact get() = contactTool != null || resizing
    val zooming get() = contactTool == StudioTool.Zoom
    val holding get() = hold != null

    private class Hold(
        val key: Key, val base: StudioTool, val tool: StudioTool, val gradientKind: Int,
        val start: Long, val nativeStart: Long?,
    ) {
        var used = false
        var released = false
        var nativeElapsed: Long? = null
    }

    // The linear shortcut explicitly selects linear, even when another ramp shares its toolbar entry.
    private fun selected(tool: StudioTool) =
        state.tool == tool && (tool != StudioTool.LinearGradient || state.gradient.kind == 0)

    fun accept(key: Key, action: StudioAction, time: Long = now, nativeTime: Long? = null): Boolean {
        if (resizing && action != Command.Close) return false
        if (contact && (action == InkAction.ToggleEraser || action == InkAction.EraserMode ||
                action == InkAction.ToggleLastTool || action == InkAction.PreviousPreset || action == InkAction.NextPreset)
        ) return false
        when (action) {
            Command.ZoomIn, Command.ZoomOut, Command.RotateLeft, Command.RotateRight ->
                if (contact || state.viewport.locked) return false
            else -> Unit
        }
        if (key == last) {
            if (action != lastAction) return false
            val repeat = when (action) {
                Command.Undo, Command.Redo, Command.PreviousLayer, Command.NextLayer,
                InkAction.PreviousPreset, InkAction.NextPreset -> ShortcutRepeat.SLOW
                Command.ZoomIn, Command.ZoomOut, Command.RotateLeft, Command.RotateRight,
                Command.PreviousFrame, Command.NextFrame,
                Command.ExpandSelection, Command.ContractSelection,
                Command.IncreaseLayerOpacity, Command.DecreaseLayerOpacity,
                InkAction.RotateTipLeft, InkAction.RotateTipRight,
                InkAction.IncreaseFlow, InkAction.DecreaseFlow,
                InkAction.IncreaseOpacity, InkAction.DecreaseOpacity, InkAction.Larger, InkAction.Smaller ->
                    ShortcutRepeat.FAST
                else -> ShortcutRepeat.NONE
            }
            if (!state.shortcutBehavior.autoRepeat || repeat == ShortcutRepeat.NONE ||
                time - lastTime < repeat.intervalMs
            ) return false
        } else if (action is StudioTool) {
            if (contact) return false
            hold = if (state.shortcutBehavior.holdTemporary && !selected(action) &&
                action != StudioTool.Move && action != StudioTool.Liquify
            ) {
                Hold(key, state.tool, action, state.gradient.kind, time, nativeTime)
            } else null
        }
        repeating = key == last
        last = key
        lastAction = action
        lastTime = time
        return true
    }

    fun zoomPoint(x: Float, y: Float, lifted: Boolean = false) {
        val view = state.viewport
        view.shortcutZoom.point(x, y, view.width, view.height, if (lifted) now else 0L)
    }

    fun hasCanvasPoint(): Boolean {
        val view = state.viewport
        return view.shortcutZoom.hasPoint(view.width, view.height, now)
    }

    fun zoom(increase: Boolean) {
        val command = if (increase) Command.ZoomIn else Command.ZoomOut
        if (contact || last == null || lastAction != command) return
        val view = state.viewport
        view.stepZoom(view.shortcutZoom, increase, lastTime, repeating)
    }

    fun release(key: Key, time: Long = now, nativeTime: Long? = null): Boolean {
        if (last == key) last = null
        val current = hold ?: return false
        if (current.key != key) return false
        // A queued key-up can arrive late. Use a complete native pair or stay on the monotonic clock.
        val start = current.nativeStart
        if (start != null && start > 0L && nativeTime != null && nativeTime >= start) {
            current.nativeElapsed = nativeTime - start
        }
        if (contact) current.released = true else finish(time)
        return true
    }

    fun beginSizeDrag(x: Float, density: Float) {
        drag.contact(true)
        state.viewport.shortcutZoom.reset()
        state.toolPreview.clear()
        sizeDrag = SizeDrag(x, density, state.diameter.toDouble(), state.requestedDiameter)
    }

    fun dragSize(x: Float) {
        val drag = sizeDrag ?: return
        val value = shortcutBrushSize(drag.initial, x - drag.x, drag.density)
        state.diameter = value.coerceAtMost(MAX_PRESET_DIAMETER).toFloat()
        state.toolPreview.showBrushSize()
    }

    fun down(tool: StudioTool) {
        drag.contact(true)
        state.viewport.shortcutZoom.reset()
        state.toolPreview.clear()
        contactTool = tool
        val current = hold ?: return
        if (current.tool == tool) current.used = true
    }

    fun up() {
        sizeDrag = null
        pendingPress = null
        contactTool = null
        if (hold?.released == true) finish(now)
        drag.contact(false)
    }

    /** Focus loss, cancellation and canvas disposal must leave no captures behind. */
    fun cancel(keepMultiTap: Boolean = false) {
        state.canvasMenu.cancelSlide()
        if (!keepMultiTap) multiTap.cancel()
        taps.cancel()
        state.layerHit.cancelRequest()
        sizeDrag?.let { state.restoreActiveDiameter(it.requested) }
        sizeDrag = null
        state.viewport.shortcutZoom.reset()
        state.toolPreview.clear()
        last = null
        pendingPress = null
        contactTool = null
        drag.reset()
        if (hold != null) finish(now, force = true)
    }

    private fun finish(time: Long, force: Boolean = false) {
        val current = hold ?: return
        hold = null
        if (!selected(current.tool)) return
        val elapsed = current.nativeElapsed ?: (time - current.start)
        if (releaseTemporaryTool(elapsed, state.shortcutBehavior.threshold, current.used, force)) {
            // Leaving the gradient tool commits its draft using the currently displayed shape.
            state.restoreTool(current.base)
            if (current.tool.gradient) state.gradient = state.gradient.copy(kind = current.gradientKind)
        }
    }
}
