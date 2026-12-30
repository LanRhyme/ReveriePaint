// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun TimelineXSheet(
    state: StudioState, tools: TimelineTools, timeline: RasterTimeline,
    previews: TimelineThumbnailCache?, modifier: Modifier,
) {
    val collapsed = state.animation.collapsedGroups
    val tracks = remember(tools, collapsed) { tools.drawingTracks(collapsed) }
    val hidden = remember(tools, collapsed) { collapsed.isNotEmpty() && tracks.size < tools.drawingTracks().size }
    val colors = RevoTheme.colors
    val document = tools.document
    val ready = state.timelineReady()
    fun expand() {
        if (state.timelineReady() && document === state.document && timeline === state.animation.timeline) {
            state.animation.collapsedGroups = emptySet()
        }
    }
    if (tracks.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (hidden) {
                RevoTextButton(::expand, enabled = ready) { Text(stringResource(Res.string.timeline_expand_groups)) }
            } else {
                Text(stringResource(Res.string.anim_xsheet_empty_tracks), color = colors.subText, fontSize = 12.sp)
            }
        }
        return
    }
    val selection = state.animation.selection.forTrack(tools)
    val rowCount = remember(timeline) { timeline.sheetRows() }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = timeline.current)
    BoxWithConstraints(modifier) {
        val header = if (hidden && tracks.size > 1) minOf(108.dp, maxWidth * .48f) else minOf(82.dp, maxWidth * .4f)
        val count = ((maxWidth - header) / 80.dp).toInt().coerceIn(1, tracks.size)
        val width = with(LocalDensity.current) { (maxWidth - header).toPx() / count }
        val columns = remember(tracks.size, count) { TimelineWindow(count, 0, tracks.size) }
        val pan = rememberScrollableState { columns.drag(it, width) }
        val focused = tracks.indexOfFirst { it.layer == document.active }
        LaunchedEffect(columns, focused) { if (focused >= 0) columns.reveal(focused) }
        LaunchedEffect(timeline.current, rowCount, maxHeight) {
            val visible = scroll.layoutInfo.visibleItemsInfo
            if (visible.none { it.index == timeline.current }) {
                scroll.requestScrollToItem((timeline.current - visible.size / 2).coerceAtLeast(0))
            }
        }
        val paused = !ready || scroll.isScrollInProgress || pan.isScrollInProgress
        Column(Modifier.fillMaxSize().scrollable(pan, Orientation.Horizontal)) {
            Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.width(header), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    if (hidden) {
                        ActionIcon(
                            Icons.Rounded.UnfoldMore, stringResource(Res.string.timeline_expand_groups), ready,
                        ) { expand() }
                    }
                    if (count < tracks.size) {
                        ActionIcon(
                            Icons.Rounded.ChevronLeft, stringResource(Res.string.timeline_tracks_previous),
                            columns.hasPrevious,
                        ) { columns.page(forward = false) }
                        ActionIcon(
                            Icons.Rounded.ChevronRight, stringResource(Res.string.timeline_tracks_next),
                            columns.hasNext,
                        ) { columns.page(forward = true) }
                    } else if (!hidden) {
                        Text(
                            stringResource(Res.string.anim_xsheet_frame_column),
                            color = colors.subText, fontSize = 12.sp,
                        )
                    }
                }
                for (column in columns.range) {
                    val index = tracks[column].layer
                    TimelineTrackHeader(state, tools, index, true, Modifier.weight(1f)) {
                        tools.visitCell(state, index, timeline.current)
                    }
                }
            }
            // Duration can exceed one million rows. Only the visible strip is laid out or queried.
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll) {
                items(rowCount) { time ->
                    val current = time == timeline.current
                    val inside = time in timeline.first..timeline.last
                    val position = stringResource(Res.string.timeline_time, time + 1)
                    val tint = if (current) colors.accent.copy(.20f) else Color.Transparent
                    Row(Modifier.fillMaxWidth().height(34.dp).background(tint)) {
                        Box(
                            Modifier.width(header).fillMaxHeight().semantics {
                                contentDescription = position
                                selected = current
                            }.clickable(enabled = ready && !current) { tools.dispatch(state, TimelineEdit.Seek(time)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                (time + 1).toString(), fontSize = 12.sp,
                                color = if (current) colors.accent else if (inside) colors.text else colors.subText,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                        for (column in columns.range) {
                            val track = tracks[column]
                            val index = track.layer
                            val active = document.active == index
                            val motion = timeline.motion[index]?.binarySearchBy(time) { it.frame }
                            SheetCell(
                                track, document.layers[index], time, ready, current && active,
                                if (active) selection?.selected else null, previews, paused,
                                Modifier.weight(1f).motionMarker(motion != null && motion >= 0, time),
                            ) { tools.visitCell(state, index, time) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetCell(
    track: RasterTrack, layer: StudioLayer, time: Int, ready: Boolean, active: Boolean, selection: Set<Int>?,
    previews: TimelineThumbnailCache?, paused: Boolean, modifier: Modifier, visit: () -> Unit,
) {
    val colors = RevoTheme.colors
    val owner = track.sheetKey(time)
    val key = owner?.time == time
    val choosing = owner != null && selection?.contains(owner.time) == true
    val tint = timelineTagColor(owner?.tag ?: 0, colors.accent)
    val label = when {
        owner == null -> stringResource(Res.string.timeline_time, time + 1)
        key -> stringResource(Res.string.timeline_key, time + 1)
        else -> stringResource(Res.string.timeline_held, time + 1, owner.time + 1)
    }
    val background = when {
        choosing -> colors.accent.copy(.36f)
        owner == null -> colors.panelHi.copy(.38f)
        key -> tint.copy(.18f)
        else -> tint.copy(.08f)
    }
    Box(
        modifier.fillMaxHeight().padding(1.dp).background(background)
            .then(if (active) Modifier.border(1.dp, colors.accent) else Modifier)
            .semantics {
                contentDescription = layer.name + " · " + label
                selected = if (selection == null) active else choosing
            }.clickable(ready, onClick = visit),
        contentAlignment = Alignment.Center,
    ) {
        if (key) {
            TimelineDrawing(frameThumbnail(previews, layer.id, time, paused), tint, Modifier.size(38.dp, 28.dp))
        } else if (owner != null) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(tint.copy(.65f)))
        }
    }
}
