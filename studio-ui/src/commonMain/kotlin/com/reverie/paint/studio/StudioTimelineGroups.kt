// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTrack

/**
 * Desktop stores children before their parent. Use the layer tree's visual order without sharing its
 * disclosure state. Empty folders have no exposure row unless the group itself carries motion.
 */
internal fun StudioDocument.timelineRows(collapsed: Set<Long>, moving: Set<Int>): List<Int> =
    visibleRows(collapsed).mapNotNull { row ->
        val i = row.index
        val layer = layers[i]
        when {
            layer.isBackground -> null
            !layer.node.group || i in moving -> i
            (firstChildOrSelf(i) until i).any { child ->
                child in moving || !layers[child].node.group && !layers[child].isBackground
            } -> i
            else -> null
        }
    }

internal fun StudioDocument.collapsedParent(index: Int, collapsed: Set<Long>): Int? {
    if (collapsed.isEmpty() || index !in layers.indices) return null
    return ancestors(index).lastOrNull { layers[it].id in collapsed }
}

/** Only the timeline and exposure sheet filter drawing rows. The filmstrip follows its active drawing. */
internal fun TimelineTools.toggleGroup(state: StudioState, index: Int): Boolean {
    if (timeline == null || document !== state.document || timeline !== state.animation.timeline ||
        !state.timelineReady()
    ) return false
    val group = document.layers.getOrNull(index) ?: return false
    val animation = state.animation
    val collapsed = animation.collapsedGroups
    if (!group.node.group || document.firstChildOrSelf(index) == index ||
        document.collapsedParent(index, collapsed) != null
    ) return false
    if (group.id in collapsed) {
        animation.collapsedGroups = collapsed - group.id
    } else {
        animation.collapsedGroups = collapsed + group.id
        if (document.active in document.firstChildOrSelf(index) until index) animation.selection.exit()
    }
    return true
}

/** A drawing can still be selected via the layers dock while its timeline ancestors are folded. */
internal fun TimelineTools.enterSelection(state: StudioState) {
    if (track == null || !editable || document !== state.document || timeline !== state.animation.timeline ||
        !state.timelineReady()
    ) return
    val animation = state.animation
    if (animation.collapsedGroups.isNotEmpty()) {
        val parents = document.ancestors(document.active).map { document.layers[it].id }.toSet()
        animation.collapsedGroups = animation.collapsedGroups - parents
    }
    animation.selection.enter(this)
}

/** The worker selects the last new child immediately below the new folder, even above clipped siblings. */
internal fun StudioState.collapseConvertedGroup(edit: TimelineEdit.FramesToLayers) {
    val doc = document
    val active = doc.active
    if (active !in doc.layers.indices || edit.times.isEmpty() || doc.current?.id == edit.layerId) return
    val parent = doc.parent(active)
    val folder = doc.layers.getOrNull(parent) ?: return
    if (!folder.node.group || parent != active + 1 || parent - doc.firstChildOrSelf(parent) != edit.times.size ||
        doc.layers.indexOfFirst { it.id == edit.layerId } !in 0 until (parent - edit.times.size)
    ) return
    animation.collapsedGroups = animation.collapsedGroups + folder.id
    animation.selection.exit()
}

/** These keys are display summaries only. No synthetic track enters the document or a worker command. */
internal class TimelineGroupSummary(
    val track: RasterTrack, val children: List<Child>,
) {
    class Child(val layer: StudioLayer, val track: RasterTrack)
}

internal fun StudioDocument.groupSummary(index: Int, tracks: Map<Int, RasterTrack>): TimelineGroupSummary? {
    if (layers.getOrNull(index)?.node?.group != true) return null
    val keys = mutableMapOf<Int, RasterKeyframe>()
    val children = mutableListOf<TimelineGroupSummary.Child>()
    var hold = 1
    for (i in firstChildOrSelf(index) until index) {
        val layer = layers[i]
        val track = tracks[i] ?: continue
        if (layer.node.group || layer.isBackground) continue
        hold = maxOf(hold, track.lastHold)
        // Android picks the first nonzero tag in bottom-to-top order at coincident keys.
        for (frame in track.frames) {
            val previous = keys[frame.time]
            if (previous == null || previous.tag == 0 && frame.tag != 0) keys[frame.time] = frame
        }
        if (layer.visible && layer.opacity > 0) children += TimelineGroupSummary.Child(layer, track)
    }
    if (keys.isEmpty()) return null
    return TimelineGroupSummary(RasterTrack(index, keys.values.sortedBy { it.time }, hold), children)
}
