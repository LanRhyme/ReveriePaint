// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.*
import top.reverienook.revo.ui.RevoTheme

private data class Preview(
    val layout: Workspace?,
    val rect: DockRect,
    val item: DockItem?,
    val target: DockTarget? = null,
)

internal class StudioDrag(
    val frame: StudioFrame,
    private val host: StudioHost,
    private val commit: (Workspace) -> Unit,
) {
    private var preview by mutableStateOf<Preview?>(null)
    private val g = frame.geometry

    private fun Modifier.handle(
        key: Any,
        update: (dx: Float, dy: Float, x: Float, y: Float) -> Preview,
    ): Modifier = if (frame.layout.locked) this else composed {
        val location = remember { mutableStateOf(Offset.Zero) }
        Modifier.onGloballyPositioned { location.value = it.positionInRoot() }
            .pointerInput(this@StudioDrag, key) {
                var distance = Offset.Zero
                var active = false
                fun end(apply: Boolean) {
                    if (!active) return
                    val result = preview
                    active = false
                    preview = null
                    val moving = frame.moving
                    frame.moving = null
                    host.dragging = false
                    if (apply && result != null) {
                        val next = result.layout ?: moving?.let { frame.layout.move(it, null, frame.travel) }
                        if (next != null) commit(next)
                    }
                }
                try {
                    detectDragGestures(
                        onDragStart = {
                            if (!host.dragging) {
                                distance = Offset.Zero
                                active = true
                                host.dragging = true
                            }
                        },
                        onDragEnd = { end(true) },
                        onDragCancel = { end(false) },
                    ) { change, amount ->
                        if (active) {
                            change.consume()
                            distance += amount / frame.scale
                            val local = (location.value + change.position - frame.root - frame.inset) / frame.scale
                            preview = update(distance.x, distance.y, local.x, local.y)
                        }
                    }
                } finally {
                    end(false)
                }
            }
    }

    fun Modifier.move(node: DockNode, bounds: DockRect): Modifier = handle(node) { dx, dy, x, y ->
        val target = g.target(node, x, y)?.takeUnless { it.node == node }
        val editor = node is Tabs && DockItem.CANVAS !in node.items
        val w = bounds.w.coerceAtMost(if (editor) 355f else g.width * .8f)
        val h = bounds.h.coerceAtMost(if (editor) 490f else g.height * .85f)
        val floating = g.floating.firstOrNull { it.node == node }
        val box = if (floating != null) {
            bounds.copy(x = bounds.x + dx, y = bounds.y + dy)
        } else {
            val grabX = ((x - dx - bounds.x) / bounds.w.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val grabY = ((y - dy - bounds.y) / bounds.h.coerceAtLeast(1f)).coerceIn(0f, 1f)
            DockRect(x - w * grabX, y - h * grabY, w, h)
        }.fit(node, g.floatingArea)
        if (frame.moving == null) {
            frame.source = bounds
            frame.moving = node
        }
        frame.travel = box
        // A free move only updates the draw transform. Solve the tree once per distinct snap target.
        val old = preview
        if (old != null && old.target == target) return@handle old
        val item = (node as? Tabs)?.active ?: node.items.first()
        if (target == null) return@handle Preview(null, box, item)
        val next = frame.layout.move(node, target, box)
        val cells = g.preview(next).cells.filter { cell -> cell.node.items.any { it in node.items } }
        val left = cells.minOf { it.bounds.x }
        val top = cells.minOf { it.bounds.y }
        val rect = DockRect(
            left, top, cells.maxOf { it.bounds.x + it.bounds.w } - left,
            cells.maxOf { it.bounds.y + it.bounds.h } - top,
        )
        Preview(next, rect, item, target)
    }

    fun Modifier.split(divider: Divider): Modifier = handle(divider) { _, _, x, y ->
        val ratio = divider.ratio(x, y)
        val next = frame.layout.divide(divider.split, ratio)
        val grip = g.preview(next).dividers.first {
            it.split.items == divider.split.items && it.area == divider.area
        }.grip
        Preview(next, grip, null)
    }

    fun Modifier.resize(window: DockWindow, bounds: DockRect): Modifier = handle(window) { dx, dy, _, _ ->
        val next = bounds.copy(
            w = (bounds.w + dx).coerceIn(0f, (g.floatingArea.x + g.floatingArea.w - bounds.x).coerceAtLeast(0f)),
            h = (bounds.h + dy).coerceIn(0f, (g.floatingArea.h - bounds.y).coerceAtLeast(0f)),
        ).fit(window.root, g.floatingArea)
        Preview(frame.layout.resize(window, next), next, null)
    }

    @Composable
    fun Overlay() {
        val state = preview ?: return
        val colors = RevoTheme.colors
        val rect = if (state.layout == null) {
            // Only a single detached tab has no independent display list to translate.
            if (g.cells.any { it.node == frame.moving } || g.floating.any { it.node == frame.moving }) return
            frame.travel
        } else state.rect
        val alpha = when {
            state.item != null -> .23f
            rect.w <= GUTTER || rect.h <= GUTTER -> .85f
            else -> .18f
        }
        Box(
            Modifier.studioAt(frame, rect, 90f).background(colors.accent.copy(alpha = alpha)),
            contentAlignment = Alignment.Center,
        ) {
            if (state.item != null && rect.w > 95f && rect.h > 30f) {
                Text(
                    studioTitle(state.item),
                    Modifier.background(colors.accent, RevoTheme.current.cardShape).padding(10.dp, 5.dp),
                    color = colors.onAccent,
                    fontSize = 12.sp,
                )
            }
        }
    }
}
