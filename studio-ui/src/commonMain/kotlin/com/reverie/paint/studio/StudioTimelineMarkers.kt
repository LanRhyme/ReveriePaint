// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

/** Android uses gold and violet to distinguish persistent layers from the three frame tag colors. */
internal enum class TimelineMarker(
    val badge: StringResource, val assign: StringResource, val clear: StringResource, val color: Color,
) {
    Background(
        Res.string.timeline_static_bg, Res.string.timeline_static_set_bg, Res.string.timeline_static_clear_bg,
        Color(0xFFB8860B),
    ),
    Foreground(
        Res.string.timeline_static_fg, Res.string.timeline_static_set_fg, Res.string.timeline_static_clear_fg,
        Color(0xFF7E5AA0),
    ),
}

internal fun RasterTimeline.markerAt(index: Int): TimelineMarker? = when {
    backgroundLayer == index -> TimelineMarker.Background
    foregroundLayer == index -> TimelineMarker.Foreground
    else -> null
}

/** Reordering a hidden layer or a host with alpha lock does not modify its pixels or visibility. */
internal fun TimelineTools.markerRestriction(index: Int): StringResource? {
    val layer = document.layers.getOrNull(index) ?: return Res.string.timeline_static_top
    return when {
        timeline?.protectsStoryboard(index) == true -> Res.string.storyboard_protected
        layer.isBackground -> Res.string.timeline_static_paper
        layer.node.group || layer.node.depth != 0 -> Res.string.timeline_static_top
        layer.node.maskSelected -> Res.string.timeline_static_mask
        layer.locked -> Res.string.timeline_static_locked
        timeline?.tracks?.any { it.layer == index && it.frames.size > 1 } == true -> Res.string.timeline_static_multi
        else -> null
    }
}

/** The snapshot uses logical indices. A move command always carries the target layer's stable ID. */
internal fun TimelineTools.toggleMarker(index: Int, role: TimelineMarker): TimelineEdit.StaticLayer? {
    val snapshot = timeline ?: return null
    val layer = document.layers.getOrNull(index) ?: return null
    val enable = snapshot.markerAt(index) != role
    // Clearing a role never moves the layer, even if it was locked after the marker was set.
    if (enable && markerRestriction(index) != null) return null
    return TimelineEdit.StaticLayer(layer.id, foreground = role == TimelineMarker.Foreground, enabled = enable)
}

internal fun TimelineTools.acceptsMarker(edit: TimelineEdit.StaticLayer): Boolean {
    val index = document.layers.indexOfFirst { it.id == edit.layerId }
    val role = if (edit.foreground) TimelineMarker.Foreground else TimelineMarker.Background
    return toggleMarker(index, role) == edit
}
