// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushPanelViewMode

data class BrushListPosition(val index: Int = 0, val offset: Int = 0) {
    internal fun bounded(count: Int) =
        if (index in 0 until count) this else BrushListPosition((count - 1).coerceAtLeast(0))
}

data class StudioBrushScroll(
    val categories: Map<StudioTool, BrushListPosition> = emptyMap(),
    val entries: Map<Pair<String, BrushPanelViewMode>, BrushListPosition> = emptyMap(),
    val propertyScroll: Int = 0,
)

fun StudioPresets.brushScrollSnapshot(): StudioBrushScroll = positions.snapshot()

fun StudioPresets.restoreBrushScroll(value: StudioBrushScroll) {
    positions.restore(value.copy(entries = value.entries.filterKeys { (category, _) ->
        category in BrushGroupIds.PINNED || catalog.supportsGroup(category)
    }))
}

/** Match Android's per-category list memory. Filtering never replaces the unfiltered position. */
internal class StudioBrushPositions {
    private val saved = mutableMapOf<Pair<String, BrushPanelViewMode>, BrushListPosition>()
    private val categories = mutableMapOf<StudioTool, BrushListPosition>()
    var propertyScroll = 0

    fun snapshot() = StudioBrushScroll(categories.toMap(), saved.toMap(), propertyScroll)

    fun restore(value: StudioBrushScroll) {
        categories.clear()
        categories.putAll(value.categories)
        saved.clear()
        saved.putAll(value.entries)
        propertyScroll = value.propertyScroll
    }

    fun categoryStart(tool: StudioTool, count: Int) = categories[tool]?.bounded(count)

    var locateRequest by mutableIntStateOf(0)
        private set

    fun locate(category: String, mode: BrushPanelViewMode, index: Int) {
        if (index < 0) return
        locateRequest++
        saved[category to mode] = BrushListPosition(index)
    }

    fun restore(category: String, mode: BrushPanelViewMode, count: Int): BrushListPosition {
        return saved[category to mode]?.bounded(count) ?: BrushListPosition()
    }

    fun forget(category: String) {
        saved.keys.removeAll { it.first == category }
    }

    @Composable
    fun TrackCategory(tool: StudioTool, scrolling: () -> Boolean, read: () -> BrushListPosition) {
        TrackScroll(tool, scrolling, read) { categories[tool] = it }
    }

    @Composable
    fun Track(
        category: String, mode: BrushPanelViewMode, query: String,
        scrolling: () -> Boolean, read: () -> BrushListPosition,
    ) {
        if (query.isNotBlank()) return
        val request = locateRequest
        val key = category to mode
        TrackScroll(key, scrolling, read) {
            // An explicit locate can recreate the list before the old one has been disposed.
            if (request == locateRequest) saved[key] = it
        }
    }
}

/** Stop observing the offset during gestures. The application can close with a panel still open. */
@Composable
internal fun <T : Any> TrackScroll(owner: Any, scrolling: () -> Boolean, read: () -> T, save: (T) -> Unit) {
    LaunchedEffect(owner) {
        snapshotFlow { if (scrolling()) null else read() }.collect { if (it != null) save(it) }
    }
    DisposableEffect(owner) {
        onDispose { save(read()) }
    }
}
