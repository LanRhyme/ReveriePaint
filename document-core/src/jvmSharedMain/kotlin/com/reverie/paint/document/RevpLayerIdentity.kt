// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import org.json.JSONObject
import org.w3c.dom.Element

internal const val REFERENCE_LAYER = "reference_layer_uuid"
// Desktop can keep an actual background anywhere in the stack, independently of Android's required paper.
internal const val BACKGROUND_INDEX = "desktopBackgroundLayer"

/** Resolve before stripping a synthetic paper. Android uses the XML UUID verbatim, never a layer name or index. */
internal fun JSONObject.revpLayerIds(nodes: List<Element>?, hasComps: Boolean): List<String?> {
    val reference = if (has(REFERENCE_LAYER)) opt(REFERENCE_LAYER) as? String ?: fail(ProjectIssue.DAMAGED) else null
    if (nodes == null) {
        valid(reference == null && !hasComps)
        return emptyList()
    }
    val keys = mutableSetOf<String>()
    val masks = mutableSetOf<String>()
    val ids = nodes.mapIndexed { index, element ->
        val id = element.getAttributeNode("uuid")?.value ?: return@mapIndexed null
        if (index == 0 && id == PAPER_UUID) return@mapIndexed null
        val key = canonicalLayerUuid(id)
        // Permit arbitrary unreferenced legacy paint IDs, but never create an ambiguous mask binding.
        if (key == null || key == PAPER_UUID || !keys.add(key)) {
            valid(reference == null && !hasComps && element.tagName != MASK_TAG && key !in masks)
            null
        } else {
            if (element.tagName == MASK_TAG) masks.add(key)
            id
        }
    }
    if (reference != null) {
        valid(ids.indexOf(reference) > 0)
        val layers = getJSONArray("layers")
        for (i in ids.indices) {
            val layer = layers.getJSONObject(i)
            valid(!layer.has("uuid") || layer.opt("uuid") == ids[i])
            valid(!layer.has("isReference") || layer.opt("isReference") == (ids[i] == reference))
        }
    }
    return ids
}
