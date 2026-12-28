// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig

// Match Android PluginHostText's bounded, externally supplied text. Native layer payloads use UTF-16.
const val MAX_LAYER_TEXT_LENGTH = 512 * 1024
const val MAX_LAYER_TEXT_ITEMS = 32
const val MAX_TEXT_ITEM_LENGTH = 4096

/** Legacy item IDs are opaque. UUID casing and optional braces do not create a separate item. */
fun TypographyConfig.textItemKey(): String = canonicalLayerUuid(id) ?: id

internal fun RasterDocument.validateTextLayers() {
    val ids = mutableSetOf<String>()
    for (layer in layers) {
        if (!layer.node.hasText) continue
        supported(layer.node.paint && !layer.isBackground)
        validateTextItems(layer.node.textItems, ids)
    }
}

private fun String.validText(): Boolean {
    var index = 0
    while (index < length) {
        val c = this[index++]
        when {
            c.isHighSurrogate() -> if (getOrNull(index++)?.isLowSurrogate() != true) return false
            c.isLowSurrogate() || c == '\ufffe' || c == '\uffff' -> return false
            c < ' ' && c != '\n' && c != '\r' && c != '\t' -> return false
        }
    }
    return isNotBlank()
}

internal fun validateTextItems(items: List<TypographyConfig>, ids: MutableSet<String> = mutableSetOf()) {
    if (items.size > MAX_LAYER_TEXT_ITEMS) fail(ProjectIssue.LIMIT)
    for (item in items) {
        // Older projects can have opaque (non-UUID) identifiers. Canonicalize UUIDs only for uniqueness.
        valid(isSelectionLabel(item.id, 128) && ids.add(item.textItemKey()))
        if (item.text.length > MAX_TEXT_ITEM_LENGTH) fail(ProjectIssue.LIMIT)
        valid(item.text.validText())
        valid(isSelectionLabel(item.fontFamilyName, 1024))
        item.fontPath?.let { valid(isSelectionLabel(it, 4096)) }
        valid(isSelectionLabel(item.textColor, 32))
        valid(item.alignment in 0..2)
        valid(item.fontSize in 8f..1024f && item.lineHeightMultiplier in 0.8f..3f)
        // The Android slider allows -4..32 even with the smallest font size.
        valid(item.letterSpacingSp in minOf(-4f, -0.2f * item.fontSize)..maxOf(32f, item.fontSize))
        valid(item.posX in -8192f..16384f && item.posY in -8192f..16384f)
        valid(item.boxWidth in 24f..8192f && item.boxHeight in 0f..8192f)
        valid(item.rotationDeg in -360f..360f)
    }
}
