// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

const val MAX_STORED_SELECTIONS = 64

/** Selection masks follow the Android static canvas convention in both archives. */
data class RasterSelection(val id: String, val name: String)

fun selectionPath(index: Int): String = "selections/selection_" + index.toString().padStart(3, '0') + ".png"

/** Android discards temporary transform masks with this prefix during project cleanup. */
fun isSavedSelectionName(name: String, maxLength: Int = 1024) =
    !name.startsWith("__transient_transform_stash_") && isSelectionLabel(name, maxLength)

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
internal fun RasterLimits.validateSelections(document: RasterDocument) {
    val selections = document.selections
    if (selections.size > MAX_STORED_SELECTIONS ||
        document.width.toLong() * document.height * selections.size > maxTotalPixels
    ) fail(ProjectIssue.LIMIT)
    val ids = mutableSetOf<String>()
    for ((id, name) in selections) {
        if (id.length > maxNameLength || name.length > maxNameLength) fail(ProjectIssue.LIMIT)
        valid(isSelectionLabel(id, maxNameLength) && isSavedSelectionName(name, maxNameLength) && ids.add(id))
    }
}
