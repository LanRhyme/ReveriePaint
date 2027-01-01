// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import android.os.Build
import android.view.PointerIcon as SystemPointer
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.R
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.dockHighlight
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTheme

internal class StudioDrag(
    val frame: StudioFrame,
    private val host: StudioHost,
    private val commit: (Workspace) -> Unit,
) {
    private enum class Cursor { GRAB, HORIZONTAL, VERTICAL, RESIZE }

    private var preview by mutableStateOf<DockPreview?>(null)
    private val g = frame.geometry

    private fun Modifier.handle(
        key: Any,
        cursor: Cursor,
        begin: (x: Float, y: Float, pointer: DockPointer) -> DockDrag,
    ): Modifier = if (frame.layout.locked) this else composed {
        val location = remember { mutableStateOf(Offset.Zero) }
        val context = LocalContext.current
        val icon = remember(context, cursor) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val type = when (cursor) {
                    Cursor.GRAB -> SystemPointer.TYPE_GRAB
                    Cursor.HORIZONTAL -> SystemPointer.TYPE_HORIZONTAL_DOUBLE_ARROW
                    Cursor.VERTICAL -> SystemPointer.TYPE_VERTICAL_DOUBLE_ARROW
                    Cursor.RESIZE -> SystemPointer.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
                }
                PointerIcon(SystemPointer.getSystemIcon(context, type))
            } else PointerIcon.Default
        }
        Modifier.pointerHoverIcon(icon).onGloballyPositioned { location.value = it.positionInRoot() }
            .pointerInput(this@StudioDrag, key) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (host.dragging) return@awaitEachGesture
                    val pointer = when (down.type) {
                        PointerType.Mouse -> DockPointer.MOUSE
                        PointerType.Stylus, PointerType.Eraser -> DockPointer.PEN
                        else -> DockPointer.TOUCH
                    }
                    if (pointer == DockPointer.MOUSE && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    val slop = when (pointer) {
                        DockPointer.TOUCH -> viewConfiguration.touchSlop
                        DockPointer.PEN -> 3.dp.toPx()
                        DockPointer.MOUSE -> 1.dp.toPx()
                    }
                    // The handle stays in place during the drag. Use the actual press and release
                    // positions instead of summing deltas after touch slop or handing off to a second finger.
                    val origin = location.value - frame.root - frame.inset
                    val start = (origin + down.position) / frame.scale
                    var drag: DockDrag? = null
                    var pos = start
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed || !change.position.x.isFinite() || !change.position.y.isFinite()) {
                                break
                            }
                            if (drag == null) {
                                if (!change.pressed || host.dragging) break
                                if ((change.position - down.position).getDistanceSquared() < slop * slop) continue
                                drag = begin(start.x, start.y, pointer)
                                host.dragging = true
                                if (drag is DockDrag.Move) {
                                    frame.source = drag.original
                                    frame.moving = drag.source
                                    val move = drag
                                    host.onShiftChanged = { held -> preview = move.update(pos.x, pos.y, held) }
                                }
                            }
                            change.consume()
                            pos = (origin + change.position) / frame.scale
                            val floatOnly = host.shiftHeld || event.keyboardModifiers.isShiftPressed
                            if (!change.pressed) {
                                commit(drag.drop(pos.x, pos.y, floatOnly))
                                break
                            }
                            preview = drag.update(pos.x, pos.y, floatOnly)
                            if (drag is DockDrag.Move) frame.travel = drag.travel
                        }
                    } finally {
                        if (drag != null) {
                            host.onShiftChanged = null
                            preview = null
                            frame.moving = null
                            host.dragging = false
                        }
                    }
                }
            }
    }

    fun Modifier.move(node: DockNode, bounds: DockRect) = handle(node, Cursor.GRAB) { x, y, pointer ->
        DockDrag.Move(g, node, bounds, x, y, pointer)
    }

    fun Modifier.split(divider: Divider): Modifier {
        val icon = if (divider.split.across) Cursor.HORIZONTAL else Cursor.VERTICAL
        return handle(divider, icon) { x, y, _ -> DockDrag.Divide(g, divider, x, y) }
    }

    fun Modifier.resize(window: DockWindow, bounds: DockRect) =
        handle(window, Cursor.RESIZE) { x, y, _ ->
            DockDrag.Resize(g, window, bounds, x, y)
        }

    @Composable
    fun Overlay() {
        val state = preview
        val moving = frame.moving
        if (state == null && moving == null) return
        val colors = RevoTheme.colors
        val rect: DockRect
        val modifier: Modifier
        val target = state?.target
        val fill = colors.accent.copy(alpha = .19f)
        if (state == null) {
            // A detached tab has no independent display list. Read its moving origin only in placement.
            if (g.cells.any { it.node == moving } || g.floating.any { it.node == moving }) return
            rect = remember(moving) { frame.travel }
            modifier = Modifier.absoluteOffset { frame.origin(frame.travel) }.size(rect.w.dp, rect.h.dp).zIndex(90f)
                .clipToBounds().background(fill)
        } else {
            rect = state.bounds
            val tint = if (rect.w <= GUTTER || rect.h <= GUTTER) colors.accent.copy(alpha = .86f) else fill
            modifier = if (target != null) {
                Modifier.dockHighlight(rect, 90f, tint, frame.origin(rect), frame.scale)
            } else {
                Modifier.studioAt(frame, rect, 90f).clipToBounds().background(tint)
            }
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            val edge = when (target?.side) {
                Side.LEFT -> Modifier.align(Alignment.CenterStart).width(3.dp).fillMaxHeight()
                Side.RIGHT -> Modifier.align(Alignment.CenterEnd).width(3.dp).fillMaxHeight()
                Side.ABOVE -> Modifier.align(Alignment.TopCenter).height(3.dp).fillMaxWidth()
                Side.BELOW -> Modifier.align(Alignment.BottomCenter).height(3.dp).fillMaxWidth()
                else -> null
            }
            if (edge != null) Box(edge.background(colors.accent))
            if (moving != null && rect.w > 90f && rect.h > 30f) {
                val label = when {
                    state?.tabMarker != null && target?.node?.items?.containsAll(moving.items) == true ->
                        stringResource(R.string.studio_reorder)
                    state?.tabMarker != null -> stringResource(R.string.studio_join_tabs)
                    target == null -> stringResource(R.string.studio_float)
                    target.node == EmptyDock -> stringResource(R.string.studio_dock_here)
                    moving.items.size > 1 -> stringResource(R.string.studio_move)
                    else -> studioTitle(moving.items.first())
                }
                RevoSwap(
                    label,
                    Modifier.background(colors.accent, PaintCornerShape(RevoTheme.corners.card))
                        .padding(12.dp, 5.dp),
                    distance = 5.dp,
                ) { hint ->
                    Text(
                        hint, color = colors.onAccent, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        state?.tabMarker?.let { marker ->
            val tint = colors.accent.copy(alpha = .30f)
            Box(Modifier.dockHighlight(marker, 91f, tint, frame.origin(marker), frame.scale)) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(colors.accent))
            }
        }
    }
}
