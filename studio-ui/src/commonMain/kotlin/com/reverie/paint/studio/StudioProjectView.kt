// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterView
import com.reverie.paint.model.CanvasOrientation

/** Capture UI state before queuing a save. Resolve IDs after pending layer edits have finished. */
class StudioProjectView(state: StudioState) {
    private val orientation = CanvasOrientation.fromAngleDegrees(state.viewport.view.rotation)
    private val collapsed = state.collapsedGroupIds

    fun forDocument(document: StudioDocument): RasterView {
        if (collapsed.isEmpty()) return RasterView(orientation)
        val groups = buildSet {
            for ((index, layer) in document.layers.withIndex()) {
                if (layer.node.group && layer.id in collapsed) add(index)
            }
        }
        return RasterView(orientation, groups)
    }
}

/** Apply exactly once after replacing the document, even when a selected child is inside a folded group. */
fun StudioState.restoreProjectView(view: RasterView) {
    viewport.reset(orientation = view.canvasOrientation)
    collapsedGroupIds = buildSet {
        for (index in view.collapsedGroups) {
            val layer = document.layers.getOrNull(index) ?: continue
            if (layer.node.group) add(layer.id)
        }
    }
}

fun StudioState.toggleGroupCollapsed(id: Long) {
    if (document.layers.none { it.id == id && it.node.group }) return
    collapsedGroupIds = if (id in collapsedGroupIds) collapsedGroupIds - id else collapsedGroupIds + id
}

/** A selection change can reveal its ancestors. Mounting a different layer panel must keep the same folds. */
internal fun StudioState.revealSelectedLayer(next: StudioDocument) {
    if (collapsedGroupIds.isEmpty() || next.current == null) return
    val parents = next.ancestors(next.active).map { next.layers[it].id }.filter { it in collapsedGroupIds }.toSet()
    if (parents.isEmpty()) return
    // Undo may restore a folded branch together with its active child. Keep the restored folds.
    if (parents.any { id -> document.layers.none { it.id == id && it.node.group } }) return
    collapsedGroupIds = collapsedGroupIds - parents
}
