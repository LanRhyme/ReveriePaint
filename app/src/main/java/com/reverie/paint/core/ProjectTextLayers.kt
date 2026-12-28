/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.document.isLegacyTextLayerName
import com.reverie.paint.document.parseTextLayerJson
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.TypographyConfig
import org.json.JSONArray

internal data class SavedTextLayer(
    val oldId: Long,
    val index: Int,
    val name: String,
    val items: List<TypographyConfig>,
)

internal fun readTextLayers(records: JSONArray?): List<SavedTextLayer> = buildList {
    if (records == null) return@buildList
    for (i in 0 until records.length()) {
        val obj = records.optJSONObject(i) ?: continue
        val (id, items) = parseTextLayerJson(obj) ?: continue
        if (items.isNotEmpty()) {
            add(SavedTextLayer(id, obj.optInt("layerIndex", -1), obj.optString("layerName", ""), items))
        }
    }
}

/** Saved indices include the paper layer. Native ids can change, and desktop ids are archive-local. */
internal fun restoreTextLayers(
    records: List<SavedTextLayer>,
    layers: List<PaintViewModel.LayerUiState>,
    reserved: Set<Long> = emptySet(),
): Map<Long, List<TypographyConfig>> {
    if (records.isEmpty()) return emptyMap()
    val free = layers.filter { layer ->
        layer.id != 0L && layer.id !in reserved && !layer.isBackground &&
            !layer.isGroup && layer.nodeType == LayerNodeType.PAINT
    }.associateBy { it.id }.toMutableMap()
    val result = mutableMapOf<Long, List<TypographyConfig>>()
    fun bind(record: SavedTextLayer, layer: PaintViewModel.LayerUiState?) {
        if (layer != null && free.remove(layer.id) != null) result[layer.id] = record.items
    }
    // Reserve precise locations before older records can claim a layer with the same name.
    val unmatched = records.filter { record ->
        val layer = layers.getOrNull(record.index)
        if (layer == null || layer.name != record.name) return@filter true
        bind(record, layer)
        false
    }
    for (record in unmatched.sortedBy { it.index < 0 }) {
        val named = free.values.filter { record.name.isNotBlank() && it.name == record.name }
        val target = if (record.index >= 0) {
            // A stale id or a generic prefix cannot safely resolve a changed stack.
            named.singleOrNull()
        } else {
            named.firstOrNull { it.id == record.oldId } ?: named.firstOrNull() ?: free[record.oldId]
                ?: free.values.firstOrNull { isLegacyTextLayerName(it.name) }
        }
        bind(record, target)
    }
    return result
}
