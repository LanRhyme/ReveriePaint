// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

// The temporary Android background is a transport detail. Never attach its ID to an editable layer.
internal const val PAPER_UUID = "6cf2fefb-b438-524f-a94a-dbbb50472d71"

/** Android looks up the exact XML string. Canonicalize only for duplicate and reserved ID checks. */
internal fun canonicalLayerUuid(value: String): String? {
    if (value.length != 36 && value.length != 38) return null
    val id = value.removeSurrounding("{", "}")
    if (id.length != 36 || id == "00000000-0000-0000-0000-000000000000") return null
    for ((i, c) in id.withIndex()) {
        if (i == 8 || i == 13 || i == 18 || i == 23) {
            if (c != '-') return null
        } else if (c !in '0'..'9' && c !in 'a'..'f' && c !in 'A'..'F') return null
    }
    return id.lowercase()
}

internal fun RasterDocument.validateLayerIdentities() {
    valid(layers.count { it.isReference } <= 1 && layers.count { it.isBackground } <= 1)
    val used = mutableSetOf<String>()
    fun register(id: String): String {
        val key = canonicalLayerUuid(id) ?: fail(ProjectIssue.DAMAGED)
        valid(key != PAPER_UUID && used.add(key))
        return key
    }
    val selectionIds = selections.mapNotNullTo(mutableSetOf()) { canonicalLayerUuid(it.id) }
    for (layer in layers) {
        valid(!layer.isReference || !layer.isBackground)
        supported(layer.node.paint || (!layer.isReference && !layer.isBackground))
        layer.uuid?.let(::register)
        layer.node.maskUuid?.let {
            valid(layer.node.hasMask)
            valid(register(it) !in selectionIds)
        }
    }
}
