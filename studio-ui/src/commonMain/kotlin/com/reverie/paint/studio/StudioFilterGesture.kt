// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.pointer.*
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** The radius is checked on every move. Returning to it leaves the last accepted position unchanged. */
object FilterCanvasGesture {
    const val COMPARE_DELAY_MS = 300L

    fun outsideTapRadius(dx: Float, dy: Float, density: Float) = hypot(dx, dy) > 8f * density

    fun slideRatio(dx: Float, width: Int) = dx / width.coerceAtLeast(200)
}

/** CanvasTouchViewTouchDispatch uses the whole preview for both comparison and parameter drags. */
internal fun Modifier.filterPreviewGesture(
    initial: PixelFilterPlan, selected: Int, focused: Boolean, range: IntRange,
    viewport: StudioViewport? = null, gestures: CanvasGestureOptions = CanvasGestureOptions(),
    value: () -> Int?, compare: (Boolean) -> Unit, update: (Int) -> Unit,
): Modifier = pointerInput(initial, selected, focused, viewport, gestures) {
    if (!focused) return@pointerInput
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
                    else withTimeoutOrNull(FilterCanvasGesture.COMPARE_DELAY_MS - start.elapsedNow().inWholeMilliseconds) {
                        awaitPointerEvent()
                    }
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
                    val distance = change.position - down.position
                    if (!FilterCanvasGesture.outsideTapRadius(distance.x, distance.y, density)) continue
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
                    val delta = FilterCanvasGesture.slideRatio(change.position.x - lastX, size.width)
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
