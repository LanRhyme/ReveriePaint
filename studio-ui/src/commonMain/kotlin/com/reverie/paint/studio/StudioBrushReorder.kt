// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.BrushReorderLogic

/** Only the visible order changes during a drag. Canceling leaves the saved library untouched. */
internal class StudioBrushReorder(
    private val original: List<String>,
    private val pinned: Int,
    private val list: LazyListState?,
    private val grid: LazyGridState?,
    private val save: State<(String, Int) -> Unit>,
) {
    var preview by mutableStateOf(original)
        private set
    var dragging by mutableStateOf<String?>(null)
        private set
    private var position by mutableStateOf(Offset.Zero)

    private fun center(id: String): Offset? {
        list?.layoutInfo?.visibleItemsInfo?.firstOrNull { it.key == id }?.let {
            return Offset(0f, it.offset + it.size * .5f)
        }
        return grid?.layoutInfo?.visibleItemsInfo?.firstOrNull { it.key == id }?.let {
            Offset(it.offset.x + it.size.width * .5f, it.offset.y + it.size.height * .5f)
        }
    }

    private fun move(delta: Offset) {
        val id = dragging ?: return
        position += if (grid != null) delta else Offset(0f, delta.y)
        val target = list?.layoutInfo?.visibleItemsInfo?.minByOrNull {
            kotlin.math.abs(it.offset + it.size * .5f - position.y)
        }?.index ?: grid?.layoutInfo?.visibleItemsInfo?.minByOrNull {
            val x = it.offset.x + it.size.width * .5f - position.x
            val y = it.offset.y + it.size.height * .5f - position.y
            x * x + y * y
        }?.index ?: return
        val to = target.coerceAtLeast(pinned)
        val reordered = BrushReorderLogic.moveItem(preview, preview.indexOf(id), to) ?: return
        // Moving the first visible key can otherwise make the lazy list follow it instead of the pointer.
        list?.run { requestScrollToItem(firstVisibleItemIndex, firstVisibleItemScrollOffset) }
        grid?.run { requestScrollToItem(firstVisibleItemIndex, firstVisibleItemScrollOffset) }
        preview = reordered
    }

    private fun finish(commit: Boolean) {
        val id = dragging
        if (commit && id != null && preview != original) save.value(id, preview.indexOf(id))
        preview = original
        dragging = null
    }

    fun gesture(id: String, tap: () -> Unit, menu: () -> Unit): Modifier? {
        if (original.indexOf(id) < pinned) return null
        return Modifier.semantics {
            onClick { tap(); true }
            onLongClick { menu(); true }
        }.reorderDragGesture(
            key = id, onTap = tap, onLongPressOnly = menu,
            onDragStart = {
                center(id)?.let {
                    position = it
                    dragging = id
                }
            },
            onDrag = { _, amount -> move(amount) },
            onDragCancel = { finish(false) },
            onDragEnd = { finish(true) },
        )
    }

    fun placement(id: String): Modifier {
        if (dragging != id) return Modifier
        return Modifier.zIndex(1f).graphicsLayer {
            val delta = position - (center(id) ?: position)
            translationX = delta.x
            translationY = delta.y
            alpha = .9f
        }
    }

    suspend fun autoScroll(edge: Float) {
        val scroll = list ?: grid ?: return
        while (dragging != null) {
            withFrameNanos { }
            val height = list?.layoutInfo?.viewportSize?.height ?: grid?.layoutInfo?.viewportSize?.height ?: return
            if (height <= 2 * edge) continue
            val distance = position.y - position.y.coerceIn(edge, height - edge)
            if (distance != 0f && scroll.scrollBy(distance.coerceIn(-edge, edge) * .25f) != 0f) move(Offset.Zero)
        }
    }
}

@Composable
internal fun rememberBrushReorder(
    entries: List<String>,
    enabled: Boolean,
    list: LazyListState? = null,
    grid: LazyGridState? = null,
    pinned: Int = 0,
    save: (String, Int) -> Unit,
): StudioBrushReorder? {
    if (!enabled || entries.size - pinned < 2) return null
    val callback = rememberUpdatedState(save)
    val drag = remember(entries, list, grid, pinned) { StudioBrushReorder(entries, pinned, list, grid, callback) }
    val edge = with(LocalDensity.current) { 32.dp.toPx() }
    LaunchedEffect(drag, drag.dragging) { drag.autoScroll(edge) }
    return drag
}
