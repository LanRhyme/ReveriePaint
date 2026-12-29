// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CanvasScrollZoom
import com.reverie.paint.model.CanvasViewTransform
import com.reverie.paint.model.CanvasViewportTransform
import com.reverie.paint.model.QuickShapeViewportGesture
import com.reverie.paint.model.ReferenceViewport
import com.reverie.paint.model.computeEyedropperOffsetXDp
import com.reverie.paint.model.computeEyedropperOffsetYDp
import com.reverie.paint.model.rotateAround
import kotlin.math.abs
import kotlin.time.TimeSource

private fun StudioViewport.centerOn(frame: ReferenceViewport) {
    pan(frame.targetPanX - view.panX, frame.targetPanY - view.panY)
}

private class ReferenceGesture(
    val state: StudioState, val width: Int, val height: Int, val navigator: Boolean,
) {
    val reference = state.reference
    val viewport = state.viewport
    val frame = ReferenceViewport()
    val layout = if (navigator) null else reference.layout
    private var fit = 0f
    val pinch = QuickShapeViewportGesture()
    private val wheel = CanvasScrollZoom()
    private val transform = CanvasViewTransform()
    private val point = FloatArray(2)
    private var lastTap: Long? = null
    var preview: CanvasViewportTransform
        get() = if (navigator) reference.navigator else reference.picture
        set(value) {
            if (navigator) reference.navigator = value else reference.picture = value
        }

    fun cancelTap() { lastTap = null }

    fun tap(now: Long) {
        val previous = lastTap
        if (previous != null && now - previous in 0L..299L) {
            preview = referenceIdentity
            lastTap = null
        } else {
            reference.navigatorBarsCollapsed = !reference.navigatorBarsCollapsed
            lastTap = now
        }
    }

    fun scroll(delta: Float, at: Offset, center: Offset) {
        lastTap = null
        val sensitivity = state.appearance.gestures.wheelPercent
        if (!navigator) {
            wheel.step(preview, delta, sensitivity, at.x - center.x, at.y - center.y)?.let { preview = it }
            return
        }
        if (viewport.locked || !frame.mainPoint(at.x, at.y, point)) return
        if (point[0] >= 0f && point[0] < viewport.width && point[1] >= 0f && point[1] < viewport.height) {
            viewport.scroll(delta, sensitivity, point[0], point[1])
        } else if (frame.centerAt(at.x, at.y)) {
            viewport.centerOn(frame)
            viewport.scroll(delta, sensitivity)
        }
    }

    fun transform(event: PointerEvent, area: IntSize) {
        val first = event.changes.firstOrNull { it.pressed } ?: return
        val second = event.changes.firstOrNull { it !== first && it.pressed } ?: return pinch.reset()
        val view = preview
        if (!pinch.update(
                first.id.value, first.position.x, first.position.y,
                second.id.value, second.position.x, second.position.y,
                area.width, area.height, view.zoom, view.panX, view.panY, locked = false,
            )
        ) return
        // Rotation and clamped zoom must keep the same document point under the moving centroid.
        val x = (first.position.x + second.position.x - area.width) * .5f
        val y = (first.position.y + second.position.y - area.height) * .5f
        val zoom = pinch.zoom.coerceIn(view.zoom * .2f, view.zoom * 5f)
        val correction = zoom / pinch.zoom
        val moved = view.copy(
            zoom = zoom, panX = x + (pinch.panX - x) * correction, panY = y + (pinch.panY - y) * correction,
        )
        if (!moved.panX.isFinite() || !moved.panY.isFinite()) return
        val delta = if (state.referenceAllowRotation) event.calculateRotation().coerceIn(-25f, 25f) else 0f
        preview = if (abs(delta) > .01f) moved.rotateAround(view.rotation + delta, x, y) ?: return else moved
    }

    fun prepare(area: IntSize, center: Offset): Boolean {
        if (!navigator) return layout != null && layout === reference.layout
        fit = referenceFit(area.width, area.height, width, height, navigator = true) ?: return false
        return frame.update(viewport, width, height, center, fit, reference)
    }

    fun pick(at: Offset, area: IntSize) {
        reference.samplePoint = at
        val view = preview
        val color = if (layout != null) {
            if (layout !== reference.layout) return
            layout.sample(at, area.toSize(), view, reference.flipped, reference::imagePixel)
        } else {
            transform.update(
                area.width, area.height, view.panX, view.panY, view.zoom, fit, view.rotation,
                width, height, width, height, flipX = reference.flipped,
            )
            transform.screenToDoc(at.x, at.y, point)
            if (point[0] < 0f || point[0] >= width || point[1] < 0f || point[1] >= height) return
            state.referenceCanvasColorAt(point[0].toInt(), point[1].toInt())
        }
        if (color == null || color.alpha <= 0f) return
        reference.picked = if (reference.grayscale) {
            val gray = (.213f * color.red + .715f * color.green + .072f * color.blue).coerceIn(0f, 1f)
            color.copy(red = gray, green = gray, blue = gray)
        } else color
    }
}

@Composable
internal fun Modifier.referenceInput(
    state: StudioState, width: Int = 0, height: Int = 0, navigator: Boolean, enabled: Boolean,
): Modifier {
    val checkPen = enabled && state.penOnlyMode && !state.penModeStylusEyedropperEnabled &&
        state.sampling.longPressEnabled && (navigator || !state.reference.sample)
    val source = if (checkPen) rememberTabletPressureSource() else null
    return pointerInput(state, state.reference, width, height, navigator, enabled, checkPen, source) {
        if (!enabled) return@pointerInput
        val gesture = ReferenceGesture(state, width, height, navigator)
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Press && event.type != PointerEventType.Scroll) continue
                val down = event.changes.firstOrNull() ?: continue
                val at = down.position
                if (down.isConsumed || !at.isFinite) continue
                val area = size
                val center = Offset(area.width / 2f, area.height / 2f)
                // Keep this projection fixed while the separately drawn overlay follows the main canvas.
                if (!gesture.prepare(area, center)) continue
                if (event.type == PointerEventType.Scroll) {
                    val delta = down.scrollDelta.y
                    if (!delta.isFinite() || delta == 0f || (navigator && state.viewport.locked)) continue
                    gesture.scroll(delta, at, center)
                    down.consume()
                    continue
                }
                if (!down.changedToDown()) continue
                val pick = (!navigator && gesture.reference.sample) || event.keyboardModifiers.isAltPressed ||
                    event.buttons.isSecondaryPressed
                if (down.type == PointerType.Mouse && !pick && !event.buttons.isPrimaryPressed) continue
                down.consume()
                val tablet = if (checkPen && !pick) TabletStroke(source) else null
                tablet?.pressure(down, event)
                referenceDrag(gesture, down, area, pick, tablet)
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.referenceDrag(
    gesture: ReferenceGesture, down: PointerInputChange, area: IntSize, directPick: Boolean,
    tablet: TabletStroke?,
) {
    val state = gesture.state
    val reference = gesture.reference
    val viewport = gesture.viewport
    val origin = gesture.preview
    val at = down.position
    val grabbed = gesture.navigator && state.referenceShowViewport && gesture.frame.beginDrag(at.x, at.y)
    val original = viewport.view
    val mirrored = viewport.mirrored
    val flippedY = viewport.flippedY
    val main = IntSize(viewport.width, viewport.height)
    val locked = viewport.locked
    var last = original
    fun sameView() = locked == viewport.locked && last == viewport.view &&
        mirrored == viewport.mirrored && flippedY == viewport.flippedY &&
        main.width == viewport.width && main.height == viewport.height
    val slop = if (down.type == PointerType.Mouse) 2.dp.toPx() else viewConfiguration.touchSlop
    val start = TimeSource.Monotonic.markNow()
    val sampling = state.sampling
    var picking = directPick
    var blockHold = tablet?.isStylus(down) == true
    var offset = Offset.Zero
    var moved = false
    var transforming = false
    var released = false
    gesture.pinch.reset()
    try {
        if (picking) gesture.pick(at, area)
        while (size == area && (!grabbed || sameView())) {
            val hold = !blockHold && !picking && !moved && !transforming && sampling.longPressEnabled
            val next = if (hold) {
                withTimeoutOrNull(sampling.longPressDelayMs - start.elapsedNow().inWholeMilliseconds) {
                    awaitPointerEvent()
                }
            } else awaitPointerEvent()
            if (size != area || (grabbed && !sameView())) break
            if (next == null) {
                picking = true
                offset = Offset(
                    computeEyedropperOffsetXDp(sampling.offset, isReference = true) * density,
                    computeEyedropperOffsetYDp(sampling.offset, sampling.loupe, isReference = true) * density,
                )
                gesture.pick(at + offset, area)
                continue
            }
            if (next.changes.any { it.isConsumed || !it.position.isFinite }) break
            if (transforming || next.changes.count { it.pressed } >= 2) {
                // Once two fingers take over, the last remaining finger must never drag the frame or tap.
                transforming = true
                gesture.cancelTap()
                reference.picked = null
                gesture.transform(next, area)
                next.changes.forEach { it.consume() }
                if (next.changes.none { it.pressed }) {
                    released = true
                    break
                }
                continue
            }
            val point = next.changes.firstOrNull { it.id == down.id } ?: break
            // The first OS pen packet can arrive with a move after a mouse-like press.
            if (tablet != null && !blockHold && (hold || picking) && point.pressed) {
                tablet.pressure(point, next)
                if (tablet.isStylus(point)) {
                    blockHold = true
                    picking = false
                    reference.picked = null
                    reference.samplePoint = Offset.Unspecified
                }
            }
            point.consume()
            val p = point.position
            val delta = p - at
            if (delta.getDistance() > slop) moved = true
            if (picking) {
                gesture.pick(p + offset, area)
            } else if (moved) {
                if (!grabbed) gesture.preview = origin.copy(panX = origin.panX + delta.x, panY = origin.panY + delta.y)
                else if (!locked && gesture.frame.dragTo(p.x, p.y)) viewport.centerOn(gesture.frame)
                last = viewport.view
            }
            if (!point.pressed) {
                val now = point.uptimeMillis
                if (!moved && !picking && now - down.uptimeMillis in 0L..299L) gesture.tap(now)
                else gesture.cancelTap()
                reference.picked?.let {
                    state.selectColor(it)
                    if (!directPick) state.tool = StudioTool.Brush
                }
                released = true
                break
            }
        }
    } finally {
        reference.picked = null
        reference.samplePoint = Offset.Unspecified
        if (!released) {
            gesture.cancelTap()
            if (gesture.navigator || gesture.layout === reference.layout) gesture.preview = origin
            if (grabbed && sameView()) viewport.pan(original.panX - last.panX, original.panY - last.panY)
        }
    }
}
