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
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Only lay out the visible cells. Never size a Compose row to the entire million-frame time axis. */
@Stable
internal class TimelineWindow(val count: Int, current: Int, total: Int = MAX_TIMELINE_TIME + 1) {
    init {
        require(total in 1..MAX_TIMELINE_TIME + 1 && count in 1..total)
    }

    private val limit = total - count
    var first by mutableIntStateOf((current - count / 2).coerceIn(0, limit))
        private set
    val last get() = first + count - 1
    val range get() = first..last
    val hasPrevious get() = first > 0
    val hasNext get() = first < limit
    private var remainder = 0f

    fun reveal(time: Int) {
        if (time !in first..last) {
            first = (time - count / 2).coerceIn(0, limit)
            remainder = 0f
        }
    }

    fun page(forward: Boolean) {
        first = (first + if (forward) count else -count).coerceIn(0, limit)
        remainder = 0f
    }

    fun drag(delta: Float, width: Float): Float {
        if (width <= 0f || !width.isFinite() || !delta.isFinite() ||
            (!hasPrevious && delta > 0f) || (!hasNext && delta < 0f)
        ) {
            return 0f
        }
        val frames = remainder - delta / width
        val steps = frames.toInt()
        first += steps.coerceIn(-first, limit - first)
        remainder = frames - steps
        return delta
    }
}

internal fun timelineTagTitle(tag: Int) = when (tag) {
    1 -> Res.string.timeline_tag_key
    2 -> Res.string.timeline_tag_breakdown
    3 -> Res.string.timeline_tag_guide
    else -> Res.string.timeline_tag_none
}

/** Preserve Android's key, breakdown and guide swatches across light and dark themes. */
internal fun timelineTagColor(tag: Int, fallback: Color) = when (tag) {
    1 -> Color(0xFFE55D42)
    2 -> Color(0xFF3F77B0)
    3 -> Color(0xFF4FA06B)
    else -> fallback
}

private val cameraMarker = GenericShape { size, _ ->
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width / 2, size.height)
    close()
}

@Composable
internal fun TimelineGrid(
    state: StudioState,
    timeline: RasterTimeline,
    tools: TimelineTools,
    onLayer: (LayerEdit) -> Unit,
    modifier: Modifier,
    previews: TimelineThumbnailCache? = null,
) {
    val document = state.document
    val ready = state.timelineReady()
    val selection = state.animation.selection.forTrack(tools)
    val audio = remember(tools) { TimelineAudioTracks(tools) }
    var editingAudio by remember(tools) { mutableStateOf<String?>(null) }
    val tracks = remember(timeline.tracks) { timeline.tracks.associateBy { it.layer } }
    val collapsed = state.animation.collapsedGroups
    val rows = remember(document.layers, collapsed, timeline.motion.keys) {
        document.timelineRows(collapsed, timeline.motion.keys)
    }
    val focus = remember(document.layers, document.active, collapsed) {
        document.collapsedParent(document.active, collapsed) ?: document.active
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(focus, rows) {
        val index = rows.indexOf(focus)
        if (index >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            scroll.requestScrollToItem(index)
        }
    }
    fun select(index: Int) {
        if (document === state.document && state.timelineReady()) onLayer(LayerEdit.Select(index))
    }
    val colors = RevoTheme.colors
    BoxWithConstraints(modifier) {
        val pins = state.animation.onOnionChange != null
        val header = when {
            !pins -> if (maxWidth >= 390.dp) 116.dp else minOf(84.dp, maxWidth * .42f)
            maxWidth >= 420.dp -> 148.dp
            else -> minOf(114.dp, maxWidth * .46f)
        }
        val count = ((maxWidth - header) / 46.dp).toInt().coerceIn(1, 64)
        val cellWidth = with(LocalDensity.current) { (maxWidth - header).toPx() / count }
        val window = remember(count) { TimelineWindow(count, timeline.current) }
        LaunchedEffect(window, timeline.current) { window.reveal(timeline.current) }
        val pan = rememberScrollableState { window.drag(it, cellWidth) }
        Column(Modifier.fillMaxSize().scrollable(pan, Orientation.Horizontal)) {
            Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(header), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ActionIcon(
                        Icons.Rounded.ChevronLeft, stringResource(Res.string.timeline_earlier), window.hasPrevious,
                    ) { window.page(false) }
                    if (header >= 100.dp) {
                        ActionIcon(Icons.Rounded.MyLocation, stringResource(Res.string.timeline_locate)) {
                            window.reveal(timeline.current)
                        }
                    }
                    ActionIcon(
                        Icons.Rounded.ChevronRight, stringResource(Res.string.timeline_later),
                        window.hasNext,
                    ) { window.page(true) }
                }
                for (time in window.range) {
                    val active = time == timeline.current
                    val within = time in timeline.first..timeline.last
                    val cycle = timeline.cycleAt(time)
                    val cycleTitle = cycle?.let { cycleLabel(it) }
                    val marker = if (timeline.hasCameraKey(time)) {
                        stringResource(Res.string.timeline_camera_key, time + 1)
                    } else null
                    val label = if (marker != null && cycleTitle != null) {
                        "$marker · $cycleTitle"
                    } else marker ?: cycleTitle
                    val tint = if (active) colors.accent else if (within) colors.text else colors.subText
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(
                            if (active) colors.accent.copy(.19f) else if (within) colors.panelHi else Color.Transparent,
                        ).semantics {
                            if (label != null) stateDescription = label
                        }.clickable(enabled = ready && !active) {
                            tools.dispatch(state, TimelineEdit.Seek(time))
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (time + 1).toString(), color = tint, fontSize = 11.sp, maxLines = 1,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (marker != null) {
                            val alpha = if (state.animation.cameraEnabled) .95f else .45f
                            Box(
                                Modifier.align(Alignment.TopCenter).size(9.dp, 6.dp)
                                    .background(colors.accent.copy(alpha), cameraMarker),
                            )
                        }
                        if (cycle != null) {
                            Box(
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                                    .padding(
                                        start = if (time == cycle.startFrame) 3.dp else 0.dp,
                                        end = if (time == cycle.endFrame) 3.dp else 0.dp,
                                    ).background(colors.accent.copy(if (within) .85f else .34f)),
                            )
                        }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll) {
                items(rows.size, key = { document.layers[rows[it]].id }) { row ->
                    val index = rows[row]
                    val layer = document.layers[index]
                    val track = tracks[index]
                    val summary = if (layer.node.group) remember(index, document.layers, tracks) {
                        document.groupSummary(index, tracks)
                    } else null
                    val selected = document.active == index
                    val marker = timeline.markerAt(index)
                    val background = when {
                        marker != null -> marker.color.copy(if (selected) .25f else .12f)
                        selected || index == focus -> colors.accent.copy(.1f)
                        else -> colors.panelHi.copy(.45f)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 1.dp).height(31.dp).background(background),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.width(header).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val animated = track != null || index in timeline.motion
                            TimelineTrackHeader(state, tools, index, animated, Modifier.weight(1f)) {
                                select(index)
                            }
                            if (pins && track != null && marker == null) {
                                val edit = tools.toggleOnion(index)
                                val label = if (track.onion) Res.string.timeline_unpin else Res.string.timeline_pin
                                ActionIcon(
                                    Icons.Rounded.PushPin, stringResource(label, layer.name),
                                    enabled = ready && edit != null, selected = track.onion,
                                ) { tools.dispatch(state, edit) }
                            }
                        }
                        val choosing = selection?.selected?.takeIf { selected }
                        val motion = timeline.motion[index].orEmpty()
                        for (time in window.range) {
                            val keyed = motion.binarySearchBy(time) { it.frame } >= 0
                            ExposureCell(
                                summary?.track ?: track, time, timeline.current == time, layer, ready, choosing,
                                previews, scroll.isScrollInProgress || pan.isScrollInProgress,
                                Modifier.weight(1f).motionMarker(keyed, time), marker, time == window.first,
                                summary, window.count,
                            ) {
                                if (document.collapsedParent(index, state.animation.collapsedGroups) != null) {
                                    return@ExposureCell
                                }
                                if (choosing != null) {
                                    state.animation.selection.toggle(tools, time)
                                } else if (time == timeline.current) {
                                    if (!selected) select(index)
                                } else {
                                    tools.dispatch(state, TimelineEdit.Seek(time, layer.id.takeUnless { selected }))
                                }
                            }
                        }
                    }
                }
                items(audio.clips.size, key = { audio.clips[it].name }) { index ->
                    TimelineAudioRow(state, audio, audio.clips[index], header, window) { editingAudio = it }
                }
            }
        }
    }
    editingAudio?.let { name ->
        TimelineAudioDialog(state, audio, name) { editingAudio = null }
    }
}

@Composable
private fun ExposureCell(
    track: RasterTrack?, time: Int, current: Boolean, layer: StudioLayer, enabled: Boolean,
    selection: Set<Int>?, previews: TimelineThumbnailCache?, paused: Boolean,
    modifier: Modifier, marker: TimelineMarker?, first: Boolean, summary: TimelineGroupSummary?,
    columns: Int, seek: () -> Unit,
) {
    if (marker != null) {
        TimelineMarkerCell(marker, layer.name, time, current, first, enabled, modifier, seek)
        return
    }
    val colors = RevoTheme.colors
    val key = track?.frameAt(time)
    val starts = key?.time == time
    val swatch = timelineTagColor(key?.tag ?: 0, colors.accent)
    val description = when {
        key == null -> stringResource(Res.string.timeline_time, time + 1)
        starts -> stringResource(Res.string.timeline_key, time + 1)
        else -> stringResource(Res.string.timeline_held, time + 1, key.time + 1)
    }
    val marked = key != null && selection?.contains(key.time) == true
    val highlight = when {
        marked -> Modifier.background(colors.accent.copy(.25f))
        current -> Modifier.background(colors.accent.copy(.14f))
        else -> Modifier
    }
    Box(
        modifier.fillMaxHeight().then(highlight).then(if (current) Modifier.border(1.dp, colors.accent) else Modifier)
            .semantics {
                contentDescription = "${layer.name} · $description"
                if (selection != null) selected = marked
            }.clickable(enabled && (selection == null || key != null), onClick = seek),
        contentAlignment = Alignment.Center,
    ) {
        if (key != null) {
            val beyondHold = time >= track.frames.last().time + track.lastHold
            val line = if (starts) Modifier.fillMaxWidth(.5f).align(Alignment.CenterEnd) else Modifier.fillMaxWidth()
            Box(line.height(3.dp).background(swatch.copy(if (beyondHold) .16f else .48f)))
            if (starts) {
                val size = Modifier.size(31.dp, 24.dp)
                if (summary != null) {
                    TimelineGroupDrawing(summary, time, previews, paused || !enabled, columns, swatch, size)
                } else {
                    val thumbnail = frameThumbnail(previews, layer.id, time, paused || !enabled)
                    TimelineDrawing(thumbnail, swatch, size)
                }
            }
            if (marked && starts) {
                Icon(Icons.Rounded.Check, null, Modifier.align(Alignment.TopEnd).size(13.dp), colors.text)
            }
        }
    }
}
