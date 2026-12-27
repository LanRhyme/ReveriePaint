// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.*

/** Supply platform resize cursors where available. */
data class DockCursors(
    val move: PointerIcon = PointerIcon.Hand,
    val horizontal: PointerIcon = PointerIcon.Hand,
    val vertical: PointerIcon = PointerIcon.Hand,
    val resize: PointerIcon = PointerIcon.Hand,
    val hidden: PointerIcon = PointerIcon.Default,
)

internal data class DockHighlight(
    val bounds: DockRect,
    val moving: DockNode?,
    val target: DockTarget?,
    val tabMarker: DockRect?,
)

/** Exactly one transaction per pointer sequence, tied to one layout and window focus snapshot. */
internal class DockInteraction(
    val geometry: DockGeometry,
    private val focused: Boolean,
    private val cursors: DockCursors,
    private val onChange: (Workspace) -> Unit,
) {
    val workspace get() = geometry.workspace
    val focus = FocusRequester()
    var origin = Offset.Zero
    var highlight by mutableStateOf<DockHighlight?>(null)
        private set
    private var active: DockDrag? = null
    private var position = Offset.Zero
    private var shiftLeft = false
    private var shiftRight = false
    private var revision = 0
    private var disposed = false

    fun dispose() {
        disposed = true
        cancel()
    }

    fun cancel(): Boolean {
        if (active == null) return false
        active = null
        highlight = null
        return true
    }

    fun edit(next: Workspace) {
        if (disposed) return
        cancel()
        if (next != workspace) {
            revision++
            onChange(next)
        }
    }

    fun begin(drag: DockDrag): Boolean {
        if (active != null || disposed || !focused || workspace.locked) return false
        revision++
        active = drag
        return true
    }

    fun move(drag: DockDrag, point: Offset, shift: Boolean) {
        if (drag !== active) return
        if (!point.isFinite) {
            cancel()
            return
        }
        position = point
        val preview = drag.update(point.x, point.y, shift || shiftLeft || shiftRight)
        val moving = drag as? DockDrag.Move
        val bounds = preview?.bounds ?: moving?.travel ?: return
        highlight = DockHighlight(bounds, moving?.source, preview?.target, preview?.tabMarker)
    }

    fun release(drag: DockDrag, point: Offset, shift: Boolean) {
        if (drag !== active) return
        cancel()
        if (point.isFinite) edit(drag.drop(point.x, point.y, shift || shiftLeft || shiftRight))
    }

    fun onKey(event: KeyEvent): Boolean = onKey(event.key, event.type == KeyEventType.KeyDown)

    internal fun onKey(key: Key, down: Boolean): Boolean {
        when (key) {
            Key.Escape -> return down && cancel()
            Key.ShiftLeft -> shiftLeft = down
            Key.ShiftRight -> shiftRight = down
            else -> return false
        }
        // Show the new snap state even if the mouse is stationary.
        active?.let { move(it, position, shift = false) }
        return false
    }

    // Claim blank areas so clicks on a window cannot paint on the canvas beneath it.
    // Raising on DOWN would replace the gesture snapshot before a drag can begin.
    fun Modifier.panel(window: DockWindow?) = pointerInput(this@DockInteraction, window) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (window == null || window == workspace.windows.lastOrNull()) return@awaitEachGesture
            val before = revision
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            } while (change.pressed)
            if (revision == before && active == null) edit(workspace.raise(window.root.items.first()))
        }
    }

    fun Modifier.movable(node: DockNode, bounds: DockRect) = handle(node, cursors.move) { x, y, pointer ->
        DockDrag.Move(geometry, node, bounds, x, y, pointer)
    }

    fun Modifier.dividable(divider: Divider): Modifier {
        val cursor = if (divider.split.across) cursors.horizontal else cursors.vertical
        return handle(divider, cursor) { x, y, _ -> DockDrag.Divide(geometry, divider, x, y) }
    }

    fun Modifier.resizable(window: DockWindow, bounds: DockRect) =
        handle(window, cursors.resize) { x, y, _ -> DockDrag.Resize(geometry, window, bounds, x, y) }

    private fun Modifier.handle(
        key: Any,
        cursor: PointerIcon,
        create: (Float, Float, DockPointer) -> DockDrag,
    ): Modifier = if (workspace.locked) this else composed {
        val location = remember { mutableStateOf(Offset.Zero) }
        Modifier.pointerHoverIcon(cursor).onGloballyPositioned { location.value = it.positionInRoot() }
            .pointerInput(this@DockInteraction, key) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (active != null || !down.position.isFinite) return@awaitEachGesture
                    val pointer = when (down.type) {
                        PointerType.Mouse -> DockPointer.MOUSE
                        PointerType.Stylus, PointerType.Eraser -> DockPointer.PEN
                        else -> DockPointer.TOUCH
                    }
                    if (pointer == DockPointer.MOUSE && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    val slop = when (pointer) {
                        DockPointer.MOUSE -> 1.dp.toPx()
                        DockPointer.PEN -> 3.dp.toPx()
                        DockPointer.TOUCH -> viewConfiguration.touchSlop
                    }
                    val offset = location.value - origin
                    val start = (offset + down.position) / density
                    if (!start.isFinite) return@awaitEachGesture
                    var drag: DockDrag? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed || !change.position.isFinite) break
                            if (drag == null) {
                                if (!change.pressed) break
                                if ((change.position - down.position).getDistanceSquared() < slop * slop) continue
                                drag = create(start.x, start.y, pointer)
                                if (!begin(drag)) break
                                focus.requestFocus()
                            }
                            change.consume()
                            val point = (offset + change.position) / density
                            val shift = event.keyboardModifiers.isShiftPressed
                            if (!change.pressed) {
                                release(drag, point, shift)
                                break
                            }
                            move(drag, point, shift)
                        }
                    } finally {
                        if (drag != null && drag === active) cancel()
                    }
                }
            }
    }
}
