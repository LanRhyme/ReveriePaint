// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.fromJson
import org.json.JSONObject
import org.w3c.dom.Element

internal const val REVP_COMPS = "layer_comps"
internal const val ORA_COMPS = "reverie:layer-comps"
internal val RasterMetadata.hasLayerComps get() = layerComps.includeNew || layerComps.items.isNotEmpty()

internal fun Element.readLayerComps(): LayerComps {
    val local = ORA_COMPS.substringAfter(':')
    if (!hasAttributeNS(EXTENSION, local)) {
        supported(!hasAttribute(ORA_COMPS))
        return LayerComps()
    }
    return parseProjectJson(getAttributeNS(EXTENSION, local)).archiveComps()
}

internal fun JSONObject.readLayerComps(): LayerComps {
    if (!has(REVP_COMPS)) return LayerComps()
    return (optJSONObject(REVP_COMPS) ?: fail(ProjectIssue.DAMAGED)).archiveComps()
}

/** Android skips broken snapshots and repairs duplicate IDs. Never overwrite a file after either loss. */
private fun JSONObject.archiveComps(): LayerComps {
    supported(keys().asSequence().all { it == "include_new" || it == "items" })
    valid(!has("include_new") || opt("include_new") is Boolean)
    val entries = optJSONArray("items") ?: fail(ProjectIssue.DAMAGED)
    val comps = LayerComps.fromJson(this)
    valid(entries.length() == comps.items.size)
    for ((index, comp) in comps.items.withIndex()) {
        val row = entries.getJSONObject(index)
        // Old snapshots without IDs get a new persistent identity, as on Android.
        valid(!row.has("id") || row.opt("id") == comp.id)
        valid(row.opt("name") == comp.name)
        supported(row.length() == if (row.has("id")) 3 else 2)
    }
    return comps
}

/** IDs are compared verbatim in Krita. Unmatched IDs may refer to deleted layers retained for undo. */
internal fun RasterLimits.validateComps(document: RasterDocument, comps: LayerComps) {
    if (comps.items.isEmpty()) return
    val masks = document.layers.mapNotNullTo(mutableSetOf()) { it.node.maskUuid }
    val identities = (document.layers.mapNotNull { it.uuid } + masks).associateBy { canonicalLayerUuid(it) }.toMutableMap()
    // Stored selection coverage is not a compositing node. Never interpret its state as a deleted layer.
    val selections = document.selections.mapNotNullTo(mutableSetOf()) { canonicalLayerUuid(it.id) }
    val ids = mutableSetOf<String>()
    var minimumBytes = 0L
    for (comp in comps.items) {
        // Every state needs at least a 36-character UUID. Bound the JSON allocation before encoding.
        minimumBytes += comp.layers.size * 36L + comp.id.length + comp.name.length
        if (minimumBytes > MAX_MANIFEST_BYTES) fail(ProjectIssue.LIMIT)
        valid(isSelectionLabel(comp.id, MAX_MANIFEST_BYTES) && ids.add(comp.id))
        valid(isSelectionLabel(comp.name, MAX_MANIFEST_BYTES) && comp.name.trim() == comp.name)
        valid(comp.layers.isNotEmpty())
        for ((uuid, state) in comp.layers) {
            val key = canonicalLayerUuid(uuid) ?: fail(ProjectIssue.DAMAGED)
            supported(key != PAPER_UUID && key !in selections)
            valid(identities.getOrPut(key) { uuid } == uuid)
            valid((state.style != null) == comp.recordsStyle)
            state.style?.let {
                valid(it.opacity in 0..255)
                supported(blendMode(it.blend) in blendModes)
                supported(uuid !in masks || it.blend == "normal")
            }
        }
    }
}
