// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.DockGeometry

/** All sources and occluders use window pixels. Only the dock geometry uses scaled dp. */
internal val LocalColorDrop = staticCompositionLocalOf<StudioColorDrop?> { null }

internal class StudioColorDrop(private val state: StudioState, private val input: CanvasInput) {
    class Area {
        var coordinates: LayoutCoordinates? = null
        fun contains(point: Offset) = coordinates?.let { it.isAttached && it.boundsInWindow().contains(point) } == true
    }

    val barriers = mutableSetOf<Area>()
    var canvas: ((Offset) -> Offset?)? = null
    var position by mutableStateOf(Offset.Unspecified)
    var ink = Color.Unspecified

    private fun ready() = !state.busy && !state.keyboard.contact && !state.onboarding.active &&
        !state.typography.active && !state.quickShape.active && !state.shape.active && !state.gradientDraft.active

    fun start(): Boolean {
        if (position.isSpecified || !ready() || canvas == null) return false
        ink = state.color
        return true
    }

    fun release(point: Offset, target: StudioDocument) {
        if (!ready() || !point.isFinite || ink != state.color || state.document !== target) return
        if (barriers.any { it.contains(point) }) return
        val local = canvas?.invoke(point) ?: return
        val view = state.viewport
        if (view.docWidth != target.width || view.docHeight != target.height) return
        val pixel = FloatArray(2)
        view.screenToDoc(local.x, local.y, pixel)
        val x = pixel[0]
        val y = pixel[1]
        if (x >= 0f && x < target.width && y >= 0f && y < target.height) input.dropColor(x.toInt(), y.toInt())
    }
}

/** The canvas stays composed behind inactive tabs. Never hit a hidden or obscured surface. */
@Composable
internal fun Modifier.colorDropCanvas(geometry: DockGeometry, canvasOnly: Boolean, visible: Boolean): Modifier {
    val drop = LocalColorDrop.current ?: return this
    if (!visible) return this
    val scale = LocalDensity.current.density
    val area = remember(drop) { StudioColorDrop.Area() }
    DisposableEffect(drop, geometry, scale, canvasOnly) {
        val viewport = geometry.viewport
        val front = geometry.windowsInFrontOf(viewport.window)
        val bounds = viewport.tabBody
        drop.canvas = hit@{ point ->
            if (!area.contains(point)) return@hit null
            val local = area.coordinates?.windowToLocal(point) ?: return@hit null
            val x = bounds.x + local.x / scale
            val y = bounds.y + local.y / scale
            if (!canvasOnly && front.any { it.bounds.contains(x, y) }) {
                return@hit null
            }
            local
        }
        onDispose { drop.canvas = null }
    }
    return onGloballyPositioned { area.coordinates = it }
}

@Composable
internal fun Modifier.colorDropBarrier(): Modifier {
    val drop = LocalColorDrop.current ?: return this
    val area = remember(drop) { StudioColorDrop.Area() }
    DisposableEffect(drop) {
        drop.barriers.add(area)
        onDispose { drop.barriers.remove(area) }
    }
    return onGloballyPositioned { area.coordinates = it }
}

/** Leave taps, keyboard activation and accessibility to the original clickable. Capture only a real drag. */
@Composable
internal fun Modifier.colorDropSource(state: StudioState): Modifier {
    val drop = LocalColorDrop.current ?: return this
    val source = remember { StudioColorDrop.Area() }
    val focused = LocalWindowInfo.current.isWindowFocused
    return onGloballyPositioned { source.coordinates = it }.pointerInput(drop, state, focused) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val target = state.document
            val slop = viewConfiguration.touchSlop
            var dragging = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed || !change.position.isFinite) break
                    if (!dragging) {
                        if (!change.pressed) break
                        if ((change.position - down.position).getDistanceSquared() <= slop * slop) continue
                        if (!drop.start()) break
                        dragging = true
                    }
                    change.consume()
                    val layout = source.coordinates?.takeIf { it.isAttached } ?: break
                    val point = layout.localToWindow(change.position)
                    if (!change.pressed) {
                        if (event.type == PointerEventType.Release) drop.release(point, target)
                        break
                    }
                    drop.position = point
                }
            } finally {
                if (dragging) drop.position = Offset.Unspecified
            }
        }
    }
}

@Composable
internal fun ColorDropPreview() {
    val drop = LocalColorDrop.current ?: return
    val host = remember { StudioColorDrop.Area() }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { host.coordinates = it }) {
        val point = drop.position
        if (!point.isSpecified) return@Canvas
        val at = host.coordinates?.takeIf { it.isAttached }?.windowToLocal(point) ?: return@Canvas
        drawCircle(drop.ink, 19.dp.toPx(), at)
        drawCircle(Color.White, 18.75.dp.toPx(), at, style = Stroke(2.5.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = .25f), 16.5.dp.toPx(), at, style = Stroke(1.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = .6f), 2.dp.toPx(), at)
        drawCircle(Color.White, 1.dp.toPx(), at)
    }
}
