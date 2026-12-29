// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** CanvasTouchViewTouchDispatch uses the whole preview for both comparison and parameter drags. */
internal fun Modifier.filterPreviewGesture(
    initial: PixelFilterPlan, selected: Int, focused: Boolean, range: IntRange,
    viewport: StudioViewport? = null, gestures: CanvasGestureOptions = CanvasGestureOptions(),
    value: () -> Int?, compare: (Boolean) -> Unit, update: (Int) -> Unit,
): Modifier = pointerInput(initial, selected, focused, viewport, gestures) {
    if (!focused) return@pointerInput
    val slop = 8.dp.toPx()
    awaitPointerEventScope {
        while (true) {
            val first = awaitPointerEvent()
            if (first.type != PointerEventType.Press && first.type != PointerEventType.Scroll) continue
            if (first.navigates()) {
                if (viewport != null) navigateFilter(first, viewport, gestures)
                continue
            }
            val down = first.changes.singleOrNull() ?: continue
            if (!down.changedToDown() || !down.position.isFinite) continue
            val mouse = down.type == PointerType.Mouse
            if (mouse && !first.buttons.isPrimaryPressed) continue
            down.consume()
            val start = TimeSource.Monotonic.markNow()
            var comparing = false
            var dragging = false
            var lastX = down.position.x
            var amount: Float? = null
            try {
                while (true) {
                    val event = if (dragging || comparing) awaitPointerEvent()
                    else withTimeoutOrNull(300L - start.elapsedNow().inWholeMilliseconds) { awaitPointerEvent() }
                    if (event == null) {
                        comparing = true
                        compare(true)
                        continue
                    }
                    if (event.navigates()) {
                        if (comparing) {
                            comparing = false
                            compare(false)
                        }
                        if (viewport != null) navigateFilter(event, viewport, gestures)
                        break
                    }
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed || !change.pressed) break
                    if (!change.position.isFinite) break
                    if (mouse && !event.buttons.isPrimaryPressed) break
                    if (!dragging && (change.position - down.position).getDistanceSquared() <= slop * slop) continue
                    dragging = true
                    if (comparing) {
                        comparing = false
                        compare(false)
                    }
                    // Curves, gradient maps and toggle-only effects can compare but have no slider.
                    change.consume()
                    // A shortcut can reset the draft without lifting the pointer. Preserve
                    // sub-step motion only while the displayed parameter still matches it.
                    val displayed = value() ?: continue
                    val current = amount?.takeIf { it.roundToInt() == displayed } ?: displayed.toFloat()
                    val delta = (change.position.x - lastX) / size.width.coerceAtLeast(200)
                    lastX = change.position.x
                    // Keep fractional movement, clamping each step so reversing at an endpoint works immediately.
                    amount = (current + delta * (range.last - range.first))
                        .coerceIn(range.first.toFloat(), range.last.toFloat())
                    update(amount.roundToInt())
                }
            } finally {
                if (comparing) compare(false)
            }
        }
    }
}

private fun PointerEvent.navigates() =
    type == PointerEventType.Scroll || buttons.isTertiaryPressed || changes.size > 1

/** Once navigation wins, a remaining finger or held primary button cannot start a fresh parameter drag. */
private suspend fun AwaitPointerEventScope.navigateFilter(
    first: PointerEvent, viewport: StudioViewport, options: CanvasGestureOptions,
) {
    var event = first
    val origin = first.changes.firstOrNull()?.position ?: return
    var last = origin
    val rotate = if (first.buttons.isTertiaryPressed && first.keyboardModifiers.isShiftPressed && options.rotation) {
        CanvasRotationDrag(viewport, origin, density)
    } else null
    val touch = if (first.changes.size > 1) CanvasPinch() else null
    while (true) {
        if (event.changes.any { it.isConsumed || !it.position.isFinite }) return
        val change = event.changes.firstOrNull() ?: return
        val point = change.position
        when {
            event.type == PointerEventType.Scroll ->
                viewport.scroll(change.scrollDelta.y, options.wheelPercent, point.x, point.y)
            event.buttons.isTertiaryPressed && point != last -> {
                // Compose may synthesize an Enter at the first movement's position.
                if (rotate != null) rotate.move(point.x - last.x, options.snapDegrees)
                else viewport.pan(point.x - last.x, point.y - last.y)
                last = point
            }
            touch != null -> touch.move(event, viewport, options, density)
        }
        event.changes.forEach { it.consume() }
        if (event.changes.none { it.pressed }) return
        event = awaitPointerEvent()
    }
}
