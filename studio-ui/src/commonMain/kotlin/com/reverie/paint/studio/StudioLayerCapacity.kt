// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

/** Pasting on editable paint stages a transform. The other path needs a new sibling. */
val StudioDocument.canPasteInPlace: Boolean
    get() {
        val target = current ?: return false
        return editable && !target.alphaLocked && !target.node.maskSelected
    }

/** Stored selections (including independent local selections) have separate slots from layer masks. */
internal val StudioState.hasSelectionRoom: Boolean
    get() = rasterLimits?.fitsSelections(document.width, document.height, savedSelections.items.size + 1) != false

/** Duplicating a group also copies its descendants, masks, local selections and additional keys. */
internal fun StudioState.canDuplicateLayer(index: Int): Boolean {
    val doc = document
    if (index !in doc.layers.indices || !doc.unlocked(doc.parent(index)) || !hasLayerRoom) return false
    val branch = doc.firstChildOrSelf(index)..index
    if (branch.any { doc.layers[it].node.panelJson != null }) return false
    val limits = rasterLimits ?: return true
    var planes = doc.rasterPlanes
    for (i in branch) planes += if (doc.layers[i].node.hasMask) 2 else 1
    val selections = savedSelections.items
    val copies = selections.count { row ->
        val host = row.hostId
        host != null && branch.any { doc.layers[it].id == host }
    }
    val timeline = animation.timeline
    var extraKeys = 0L
    if (timeline != null) for (track in timeline.tracks) {
        if (track.layer in branch) extraKeys += track.frames.size - 1L
    }
    return limits.fitsDocument(doc.width, doc.height, planes, selections.size + copies, timeline, extraKeys)
}
