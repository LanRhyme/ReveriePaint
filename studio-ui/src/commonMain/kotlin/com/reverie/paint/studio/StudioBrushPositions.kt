// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.BrushPanelViewMode

internal data class BrushListPosition(val index: Int = 0, val offset: Int = 0)

/** Match Android's per-category list memory. Filtering never replaces the unfiltered position. */
internal class StudioBrushPositions {
    private val saved = mutableMapOf<Pair<String, BrushPanelViewMode>, BrushListPosition>()
    var propertyScroll = 0
    var locateRequest by mutableIntStateOf(0)
        private set

    fun locate(category: String, mode: BrushPanelViewMode, index: Int) {
        if (index < 0) return
        locateRequest++
        saved[category to mode] = BrushListPosition(index)
    }

    fun restore(category: String, mode: BrushPanelViewMode, count: Int): BrushListPosition {
        val position = saved[category to mode] ?: return BrushListPosition()
        if (position.index < count) return position
        return BrushListPosition((count - 1).coerceAtLeast(0))
    }

    fun forget(category: String) {
        saved.keys.removeAll { it.first == category }
    }

    @Composable
    fun Track(category: String, mode: BrushPanelViewMode, query: String, read: () -> BrushListPosition) {
        if (query.isNotBlank()) return
        val request = locateRequest
        DisposableEffect(category, mode, request) {
            onDispose {
                // An explicit locate can recreate the list before the old one has been disposed.
                if (request == locateRequest) saved[category to mode] = read()
            }
        }
    }
}
