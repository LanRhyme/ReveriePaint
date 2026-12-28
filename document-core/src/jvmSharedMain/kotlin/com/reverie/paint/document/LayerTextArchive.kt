// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal const val ACTIVE_TEXT_LAYERS = "activeTextLayers"
private val locationKeys = setOf("layerId", "layerIndex", "layerName")
private val stringKeys = setOf("id", "text", "fontFamilyName", "fontPath", "textColor")
private val flagKeys = setOf(
    "isBold", "isItalic", "isUnderline", "isAllCaps", "snapEnabled", "isVertical", "verticalRtl",
)
private val numberKeys = setOf(
    "fontSize", "letterSpacingSp", "lineHeightMultiplier", "posX", "posY", "boxWidth", "boxHeight", "rotationDeg",
)

/** The Android reader supplies defaults for missing keys. Reject mistyped or unknown fields before it can lose them. */
private fun JSONObject.checkTextItem(legacy: Boolean = false) {
    for (key in keys()) {
        val value = opt(key)
        when (key) {
            in stringKeys -> valid(value is String)
            in flagKeys -> valid(value is Boolean)
            in numberKeys -> valid(value is Number && value.toFloat().isFinite())
            "alignment" -> valid(value is Number && value.toDouble() == value.toInt().toDouble())
            else -> supported(legacy && key in locationKeys)
        }
    }
    valid(has("text"))
}

private fun JSONArray.checkTextArray() {
    if (length() > MAX_LAYER_TEXT_ITEMS) fail(ProjectIssue.LIMIT)
    valid(length() > 0)
    repeat(length()) { index ->
        val item = optJSONObject(index) ?: fail(ProjectIssue.DAMAGED)
        item.checkTextItem()
    }
}

/** Shared by the ORA layer extension and the UTF-16 native transfer boundary. */
fun encodeLayerText(items: List<TypographyConfig>): String {
    if (items.isEmpty()) return ""
    validateTextItems(items)
    val result = JSONArray().apply { items.forEach { put(it.toJsonObject()) } }.toString()
    if (result.length > MAX_LAYER_TEXT_LENGTH) fail(ProjectIssue.LIMIT)
    return result
}

fun decodeLayerText(raw: String): List<TypographyConfig> {
    if (raw.isEmpty()) return emptyList()
    if (raw.length > MAX_LAYER_TEXT_LENGTH) fail(ProjectIssue.LIMIT)
    try {
        // Reuse the project parser's nesting bound and strict end-of-input check.
        val obj = parseProjectJson("""{"items":$raw}""")
        valid(obj.length() == 1)
        val entries = obj.optJSONArray("items") ?: fail(ProjectIssue.DAMAGED)
        entries.checkTextArray()
        val items = List(entries.length()) { typographyConfigFromJson(entries.getJSONObject(it)) }
        validateTextItems(items)
        return items
    } catch (_: JSONException) {
        fail(ProjectIssue.DAMAGED)
    }
}

private fun JSONObject.layerPosition(layers: List<RasterLayer>): Int {
    val name = if (has("layerName")) opt("layerName") as? String ?: fail(ProjectIssue.DAMAGED) else null
    if (has("layerIndex")) {
        val index = (opt("layerIndex") as? Number)?.toString()?.toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
        valid(index in 1..layers.lastIndex && (name == null || layers[index].name == name))
        return index
    }
    // Native layerId is a process-local pointer. An older record without an index must have a unique target.
    return (1..layers.lastIndex).singleOrNull { name == null || layers[it].name == name }
        ?: fail(ProjectIssue.DAMAGED)
}

internal fun JSONObject.restoreLayerText(layers: MutableList<RasterLayer>) {
    if (!has(ACTIVE_TEXT_LAYERS)) return
    val records = optJSONArray(ACTIVE_TEXT_LAYERS) ?: fail(ProjectIssue.DAMAGED)
    valid(records.length() <= layers.lastIndex)
    val seen = mutableSetOf<Long>()
    repeat(records.length()) { i ->
        val record = records.optJSONObject(i) ?: fail(ProjectIssue.DAMAGED)
        val id = (record.opt("layerId") as? Number)?.toString()?.toLongOrNull() ?: fail(ProjectIssue.DAMAGED)
        valid(id != 0L && seen.add(id))
        val index = record.layerPosition(layers)
        val layer = layers[index]
        valid(!layer.node.hasText)
        if (record.has("items")) {
            supported(record.keys().asSequence().all { it in locationKeys || it == "items" })
            val entries = record.optJSONArray("items") ?: fail(ProjectIssue.DAMAGED)
            entries.checkTextArray()
        } else {
            record.checkTextItem(legacy = true)
        }
        val items = parseTextLayerJson(record)?.second ?: fail(ProjectIssue.DAMAGED)
        validateTextItems(items)
        layers[index] = layer.copy(node = layer.node.copy(textItems = items))
    }
}

internal fun JSONObject.putLayerText(layers: List<RasterLayer>) {
    // Use archive-local, nonzero IDs. Android resolves a reopened layer to its new native ID.
    val entries = layers.indices.filter { layers[it].node.hasText }.associate { index ->
        index.toLong() to layers[index].node.textItems
    }
    if (entries.isNotEmpty()) {
        put(ACTIVE_TEXT_LAYERS, textLayersJson(entries) { id -> id.toInt() to layers[id.toInt()].name })
    }
}
