// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.*
import top.reverienook.revo.ui.RevoTopRightScrollIndicator

private data class DropRow(override val index: Int, val layer: StudioLayer) : LayerDropRow {
    override val depth get() = layer.node.depth
    override val isGroup get() = layer.node.group
    override val locked get() = layer.locked
}

/** Keep the original list until release, even when a whole expanded subtree is dragged. */
internal class StudioLayerDrag(
    private val doc: StudioDocument, rows: List<LayerTreeRow>, private val source: Int, private val start: Offset,
    private val sources: Set<Int> = setOf(source),
) {
    private val layers = doc.layers.mapIndexed(::DropRow)
    private val branch = doc.selectedBranches(sources)
    fun contains(index: Int) = index in branch
    private val display = rows.map { layers[it.index] }
    private val remaining = display.filterNot { it.index in branch }
    private val slots = display.mapIndexed { slot, row -> row.index to slot }.toMap()
    private var bounds = emptyMap<Int, Pair<Float, Float>>()
    private var boundsTop = Float.NaN
    private var boundsHeight = Float.NaN
    private val maxDepth = LayerNode.MAX_DEPTH - sources.maxOf { doc.branchHeight(it) }
    private val unlocked = sources.all(doc::unlocked)

    var pointer by mutableStateOf(start)
    var target by mutableStateOf<LayerDragTarget?>(null)
        private set
    val slot get() = target?.takeUnless { it.placement == LayerDropPlacement.INSIDE }
        ?.let { resolveDisplayDropSlot(it, display) } ?: -1

    fun update(width: Float, height: Float, rowHeight: Float, top: Float, indent: Float) {
        target = null
        if (width <= 0f || rowHeight <= 0f || pointer.x !in 0f..width ||
            pointer.y !in 0f..height || !unlocked
        ) return
        // The list has fixed-height rows. Include offscreen rows at their scrolled positions,
        // otherwise a drop at the top of the viewport can accidentally move to the top of the tree.
        if (top != boundsTop || boundsHeight != rowHeight) {
            bounds = remaining.associate { row ->
                val y = top + slots.getValue(row.index) * rowHeight
                row.index to (y to y + rowHeight)
            }
            boundsHeight = rowHeight
            boundsTop = top
        }
        val hover = display.getOrNull(((pointer.y - top) / rowHeight).toInt())
        if (hover != null && hover.index in branch) return
        val result = resolveLayerDropTarget(
            pointer.x, pointer.y, start.x, 0f, top, width, rowHeight, remaining, bounds, layers,
            horizontalThresholdPx = indent,
        ) ?: return
        if (result.visualDepth > maxDepth || !doc.unlocked(result.parentGroupIndex ?: -1)) return
        val anchor = result.anchorIndex
        val before = when (result.placement) {
            LayerDropPlacement.INSIDE -> anchor
            LayerDropPlacement.ABOVE -> anchor + 1
            LayerDropPlacement.BELOW -> doc.firstChildOrSelf(anchor)
        }
        if (sources.size == 1 && result.visualDepth == layers[source].depth &&
            before in doc.firstChildOrSelf(source)..source + 1
        ) return
        target = result
    }

    fun operation(): LayerEdit? {
        val drop = target ?: return null
        val action = when (drop.placement) {
            LayerDropPlacement.ABOVE -> NodeAction.MoveAbove
            LayerDropPlacement.BELOW -> NodeAction.MoveBelow
            LayerDropPlacement.INSIDE -> NodeAction.MoveInto
        }
        return if (sources.size == 1) LayerEdit.Node(source, action, drop.anchorIndex)
        else LayerEdit.Branches(drop.anchorIndex, sources.sorted(), action)
    }
}

@Composable
internal fun StudioLayerList(
    doc: StudioDocument, rows: List<LayerTreeRow>, enabled: Boolean, list: LazyListState,
    edit: (LayerEdit) -> Unit, modifier: Modifier, batch: Set<Int>, toggle: (Int) -> Unit,
    clearBatch: () -> Unit,
    content: @Composable BoxScope.(StudioLayerDrag?, LayerSwipe) -> Unit,
) {
    val density = LocalDensity.current
    val indent = with(density) { LAYER_TREE_INDENT_DP.dp.toPx() }
    val edge = with(density) { 28.dp.toPx() }
    val swipe = remember(doc.layers, rows, enabled) { LayerSwipe() }
    var drag by remember(doc.layers, rows, enabled) { mutableStateOf<StudioLayerDrag?>(null) }
    val currentEdit by rememberUpdatedState(edit)
    val currentBatch by rememberUpdatedState(batch)
    val currentToggle by rememberUpdatedState(toggle)
    val currentClearBatch by rememberUpdatedState(clearBatch)
    fun update(item: StudioLayerDrag) {
        val layout = list.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull() ?: return
        item.update(
            layout.viewportSize.width.toFloat(), layout.viewportSize.height.toFloat(), first.size.toFloat(),
            (first.offset - first.size * first.index).toFloat(), indent,
        )
    }
    LaunchedEffect(drag) {
        val item = drag ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val y = item.pointer.y
            val size = list.layoutInfo.viewportSize
            if (item.pointer.x !in 0f..size.width.toFloat() || y !in 0f..size.height.toFloat()) continue
            val delta = when {
                y < edge -> y - edge
                y > size.height - edge -> y - size.height + edge
                else -> continue
            }
            if (list.scrollBy(delta * .25f) != 0f) update(item)
        }
    }
    Box(modifier.pointerInput(doc.layers, rows, enabled, density) {
        if (!enabled || rows.isEmpty()) return@pointerInput
        val drawerPx = layerDrawerWidth.roundToPx()
        val selectPx = layerSelectThreshold.roundToPx()
        val followPx = layerSelectMax.roundToPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val mouse = down.type == PointerType.Mouse
            if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull {
                down.position.y >= it.offset && down.position.y < it.offset + it.size
            } ?: return@awaitEachGesture
            val source = rows.getOrNull(row.index)?.index ?: return@awaitEachGesture
            val id = doc.layers[source].id
            if (row.key != id) return@awaitEachGesture
            if (swipe.revealed != id) swipe.revealed = null
            val open = swipe.revealed == id
            if (open && down.position.x >= size.width - drawerPx) return@awaitEachGesture
            if (!open && down.position.x < 32.dp.toPx()) return@awaitEachGesture
            val start = if (open) -drawerPx.toFloat() else 0f
            val sources = if (source in currentBatch) currentBatch else setOf(source)
            val unlocked = doc.unlocked(source)
            var selecting = false
            var velocity = 0f
            var lastX = down.position.x
            var lastTime = down.uptimeMillis
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val point = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                    // A horizontal drag on the opacity chip belongs exclusively to its scrubber.
                    if (point.isConsumed) break
                    val delta = point.position - down.position
                    if (swipe.moving == null && drag == null && point.pressed &&
                        delta.getDistance() >= viewConfiguration.touchSlop
                    ) {
                        if (kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)) {
                            selecting = !open && delta.x > 0
                            if (selecting && !unlocked) break
                            swipe.moving = id
                        } else if (!mouse || !unlocked || open) break
                    }
                    if (swipe.moving == id) {
                        point.consume()
                        swipe.offset = if (selecting) layerSelectionOffset(delta.x, followPx)
                            else layerDrawerOffset(start, delta.x, drawerPx)
                        if (!point.pressed) {
                            if (point.position.x in 0f..size.width.toFloat() &&
                                point.position.y in 0f..size.height.toFloat()
                            ) {
                                if (selecting) {
                                    if (delta.x >= selectPx) currentToggle(source)
                                } else {
                                    if (point.uptimeMillis - lastTime > 80L) velocity = 0f
                                    val reveal = shouldRevealLayerActions(swipe.offset, drawerPx, velocity)
                                    swipe.revealed = if (reveal) id else null
                                }
                            }
                            break
                        }
                        velocity = (point.position.x - lastX) * 1000f / (point.uptimeMillis - lastTime).coerceAtLeast(1)
                        lastX = point.position.x
                        lastTime = point.uptimeMillis
                        continue
                    }
                    if (!point.pressed) {
                        drag?.let {
                            it.pointer = point.position
                            update(it)
                            it.operation()?.let(currentEdit)
                            point.consume()
                        }
                        break
                    }
                    if (drag == null && delta.getDistance() < viewConfiguration.touchSlop) continue
                    point.consume()
                    val item = drag ?: StudioLayerDrag(doc, rows, source, down.position, sources).also {
                        if (sources.size == 1) currentClearBatch()
                        drag = it
                    }
                    item.pointer = point.position
                    update(item)
                }
            } finally {
                swipe.moving = null
                drag = null
            }
        }
    }) {
        content(drag, swipe)
        PaintingLayerInsertion(list, drag?.slot ?: -1, drag?.target?.visualDepth ?: 0)
        RevoTopRightScrollIndicator(
            listState = list, topPadding = 6.dp, endPadding = 4.dp, minOverflowRatio = .75f, minOverflowDp = 180.dp,
        )
    }
}
