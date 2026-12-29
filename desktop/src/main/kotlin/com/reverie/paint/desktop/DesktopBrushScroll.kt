// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.studio.BrushListPosition
import com.reverie.paint.studio.StudioBrushScroll
import com.reverie.paint.studio.StudioTool
import java.util.Properties

private const val CATEGORIES = "brush_category_scroll"
private const val PRESETS = "brush_category_preset_scroll_map"
private const val PROPERTIES = "brush_prop_scroll_val"
// These optional records share the window settings budget with palettes and shortcuts.
private const val MAX_SAVED_LISTS = 256
private const val MAX_OFFSET = 65535

internal fun Properties.storeBrushScroll(value: StudioBrushScroll) {
    if (value.categories.isNotEmpty()) setProperty(
        CATEGORIES, value.categories.entries.joinToString("\n") { (tool, row) ->
            "${tool.bindingId}\t${row.index}\t${row.offset}"
        },
    )
    if (value.entries.isNotEmpty()) setProperty(
        PRESETS, value.entries.entries.toList().takeLast(MAX_SAVED_LISTS).joinToString("\n") { (key, row) ->
            "${key.first}\t${key.second.prefValue}\t${row.index}\t${row.offset}"
        },
    )
    if (value.propertyScroll > 0) setProperty(PROPERTIES, value.propertyScroll.toString())
}

internal fun Properties.readBrushScroll(): StudioBrushScroll {
    fun row(index: String, offset: String): BrushListPosition? {
        val i = index.toIntOrNull()?.takeIf { it in 0..MAX_OFFSET } ?: return null
        val pixels = offset.toIntOrNull()?.takeIf { it in 0..MAX_OFFSET } ?: return null
        return BrushListPosition(i, pixels)
    }
    val categories = mutableMapOf<StudioTool, BrushListPosition>()
    for (line in getProperty(CATEGORIES).orEmpty().lineSequence().take(3)) {
        val parts = line.split('\t', limit = 4)
        if (parts.size != 3) continue
        val tool = StudioTool.entries.firstOrNull { it.freehand && it.bindingId == parts[0] } ?: continue
        categories[tool] = row(parts[1], parts[2]) ?: continue
    }
    val entries = mutableMapOf<Pair<String, BrushPanelViewMode>, BrushListPosition>()
    for (line in getProperty(PRESETS).orEmpty().lineSequence().take(MAX_SAVED_LISTS)) {
        val parts = line.split('\t', limit = 5)
        if (parts.size != 4) continue
        val mode = BrushPanelViewMode.entries.firstOrNull { it.prefValue == parts[1] } ?: continue
        entries[parts[0] to mode] = row(parts[2], parts[3]) ?: continue
    }
    val propertyScroll = getProperty(PROPERTIES)?.toIntOrNull()?.takeIf { it in 0..MAX_OFFSET } ?: 0
    return StudioBrushScroll(categories, entries, propertyScroll)
}
