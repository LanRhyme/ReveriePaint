// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.TimelineViewMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Drawing tracks are ordered like the layer panel. Static roles keep their underlying keys private. */
internal fun TimelineTools.drawingTracks(): List<RasterTrack> = drawingTracks(emptySet())

internal fun TimelineTools.drawingTracks(collapsed: Set<Long>): List<RasterTrack> {
    val snapshot = timeline ?: return emptyList()
    val tracks = snapshot.tracks.associateBy(RasterTrack::layer)
    return document.timelineRows(collapsed, snapshot.motion.keys).mapNotNull { index ->
        val layer = document.layers[index]
        if (layer.supportsPaint && snapshot.markerAt(index) == null) tracks[index] else null
    }
}

/** The last key's declared hold ends here even when the canvas continues exposing that drawing. */
internal fun RasterTrack.endExclusive(): Int =
    (frames.last().time.toLong() + lastHold).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

internal fun RasterTrack.durationAt(index: Int): Int {
    val start = frames[index].time
    return frames.getOrNull(index + 1)?.let { it.time - start } ?: lastHold
}

internal fun RasterTrack.sheetKey(time: Int): RasterKeyframe? = if (time < endExclusive()) frameAt(time) else null

internal fun RasterTrack.cardAt(time: Int): Int {
    if (time >= endExclusive()) return -1
    val index = frames.binarySearchBy(time) { it.time }
    return if (index >= 0) index else -index - 2
}

internal fun RasterTimeline.sheetRows(): Int {
    val rasterEnd = tracks.maxOfOrNull { it.endExclusive() } ?: 0
    val motionEnd = motion.values.maxOfOrNull {
        (it.lastOrNull()?.frame ?: -1).coerceAtMost(MAX_TIMELINE_TIME) + 1
    } ?: 0
    val playbackEnd = maxOf(current, last).coerceAtMost(MAX_TIMELINE_TIME) + 1
    return maxOf(playbackEnd, rasterEnd, motionEnd).coerceIn(1, MAX_TIMELINE_TIME + 1)
}

/** Tail actions never copy the playhead's drawing by mistake. Both native actions seek on success. */
internal fun TimelineTools.appendFrame(copy: Boolean): TimelineEdit.Key? {
    val drawing = track ?: return null
    val end = drawing.endExclusive()
    if (end !in 0..MAX_TIMELINE_TIME || end.toLong() + drawing.lastHold - 1 > MAX_TIMELINE_TIME) return null
    return if (copy) TimelineTools(document, timeline, drawing.frames.last().time).transfer(end, copy = true)
        else TimelineTools(document, timeline, end).blank()
}

internal fun TimelineTools.visitCell(state: StudioState, index: Int, time: Int): Boolean {
    if (timeline == null || time !in 0..MAX_TIMELINE_TIME || !state.timelineReady() ||
        state.document !== document || state.animation.timeline !== timeline
    ) return false
    val target = document.layers.getOrNull(index) ?: return false
    if (!target.supportsPaint || timeline.markerAt(index) != null || timeline.tracks.none { it.layer == index }) {
        return false
    }
    if (state.animation.viewMode == TimelineViewMode.XSHEET &&
        document.collapsedParent(index, state.animation.collapsedGroups) != null
    ) return false
    val active = index == document.active
    val choosing = active && state.animation.selection.forTrack(this) != null
    val key = if (choosing) track?.sheetKey(time) else null
    if (choosing && key != null) state.animation.selection.toggle(this, key.time)
    val destination = key?.time ?: time
    return if (active && destination == timeline.current) true
        else dispatch(state, TimelineEdit.Seek(destination, target.id.takeUnless { active }))
}

/** BAR is an Android-only compact transport. A restored legacy value uses the full timeline here. */
private val views = listOf(TimelineViewMode.TIMELINE, TimelineViewMode.FLIPBOOK, TimelineViewMode.XSHEET)

@Composable
internal fun TimelineViews(state: StudioState) {
    val animation = state.animation
    val colors = RevoTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        RevoSegmentedBar(
            count = views.size, selectedIndex = views.indexOf(animation.viewMode).coerceAtLeast(0),
            onSelect = { index -> if (!state.busy) animation.viewMode = views[index] },
            modifier = Modifier.width(114.dp).height(30.dp),
        ) { index, selected ->
            val (icon, label) = when (views[index]) {
                TimelineViewMode.FLIPBOOK -> Icons.Rounded.ViewCarousel to Res.string.anim_view_flipbook
                TimelineViewMode.XSHEET -> Icons.AutoMirrored.Rounded.ViewList to Res.string.anim_view_xsheet
                else -> Icons.Rounded.ViewWeek to Res.string.anim_view_timeline
            }
            val title = stringResource(label)
            RevoTooltip(title) {
                Icon(icon, title, Modifier.size(18.dp), if (selected) colors.onAccent else colors.subText)
            }
        }
        if (animation.onThumbnail != null) {
            ActionIcon(
                Icons.Rounded.Image, stringResource(Res.string.anim_settings_thumbnails),
                selected = animation.showThumbnails,
            ) { animation.showThumbnails = !animation.showThumbnails }
        }
    }
}

@Composable
internal fun TimelineSurface(
    state: StudioState, timeline: RasterTimeline, tools: TimelineTools,
    onLayer: (LayerEdit) -> Unit, modifier: Modifier,
) {
    val previews = rememberTimelineThumbnails(state.animation)
    when (state.animation.viewMode) {
        TimelineViewMode.FLIPBOOK -> TimelineFlipbookBar(state, tools, previews, modifier)
        TimelineViewMode.XSHEET -> TimelineXSheet(state, tools, timeline, previews, modifier)
        else -> TimelineGrid(state, timeline, tools, onLayer, modifier, previews)
    }
}
