// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

const val MAX_STORED_SELECTIONS = 64

const val TRANSIENT_TRANSFORM_SELECTION_PREFIX = "__transient_transform_stash_"
const val TRANSIENT_TRANSFORM_SELECTION_PRE_TAG = "${TRANSIENT_TRANSFORM_SELECTION_PREFIX}pre__"
const val TRANSIENT_TRANSFORM_SELECTION_POST_TAG = "${TRANSIENT_TRANSFORM_SELECTION_PREFIX}post__"

internal fun isTransformStash(name: String): Boolean =
    name == TRANSIENT_TRANSFORM_SELECTION_PRE_TAG || name == TRANSIENT_TRANSFORM_SELECTION_POST_TAG

/** A null host is document-wide. ORA local masks refer to a bottom-first layer position during transfer. */
data class RasterSelection(val id: String, val name: String, val hostIndex: Int? = null)

fun selectionPath(index: Int): String = "selections/selection_" + index.toString().padStart(3, '0') + ".png"

/** Android discards temporary transform masks with this prefix during project cleanup. */
fun isSavedSelectionName(name: String, maxLength: Int = 1024) =
    !name.startsWith(TRANSIENT_TRANSFORM_SELECTION_PREFIX) && isSelectionLabel(name, maxLength)

fun isSelectionLabel(value: String, maxLength: Int): Boolean {
    if (value.length !in 1..maxLength || value.isBlank()) return false
    var index = 0
    while (index < value.length) {
        val c = value[index++]
        when {
            c.isHighSurrogate() -> if (value.getOrNull(index++)?.isLowSurrogate() != true) return false
            c.isLowSurrogate() || c.isISOControl() || c == '\ufffe' || c == '\uffff' -> return false
        }
    }
    return true
}

/** Byte masks have a separate pixel budget from ARGB layers. Validate before decoding any image. */
internal fun RasterLimits.validateSelections(document: RasterDocument, androidImport: Boolean = false) {
    val selections = document.selections
    if (selections.size > MAX_STORED_SELECTIONS ||
        document.width.toLong() * document.height * selections.size > maxTotalPixels
    ) fail(ProjectIssue.LIMIT)
    val ids = mutableSetOf<String>()
    for ((id, name, hostIndex) in selections) {
        if (hostIndex != null) {
            val host = document.layers.getOrNull(hostIndex) ?: fail(ProjectIssue.DAMAGED)
            valid(!host.isBackground && !host.node.group)
        }
        if (id.length > maxNameLength || name.length > maxNameLength) fail(ProjectIssue.LIMIT)
        val allowed = isSavedSelectionName(name, maxNameLength) || androidImport && isTransformStash(name)
        valid(isSelectionLabel(id, maxNameLength) && allowed && ids.add(id))
    }
}
