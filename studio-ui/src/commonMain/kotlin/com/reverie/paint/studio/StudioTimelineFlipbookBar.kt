// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Cards address this layer's keys. Independent-layer animation remains a separate workflow. */
@Composable
internal fun TimelineFlipbookBar(
    state: StudioState, tools: TimelineTools, previews: TimelineThumbnailCache?, modifier: Modifier,
) {
    val tracks = remember(tools) { tools.drawingTracks() }
    val track = tools.track
    val ready = state.timelineReady()
    val colors = RevoTheme.colors
    val selection = state.animation.selection.forTrack(tools)
    var menu by remember(tools, selection) { mutableStateOf<TimelineTools?>(null) }
    BoxWithConstraints(modifier) {
        val header = minOf(maxWidth * .34f, 120.dp)
        Row(Modifier.fillMaxSize().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tracks.isNotEmpty()) {
                FlipbookTrackPicker(state, tools, tracks, Modifier.width(header))
            }
            val layer = tools.layer
            if (track == null || layer == null) {
                val hint = if (tracks.isEmpty()) Res.string.anim_xsheet_empty_tracks else Res.string.timeline_pick_track
                Text(
                    stringResource(hint), Modifier.weight(1f).padding(horizontal = 6.dp),
                    color = colors.subText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                return@Row
            }
            val active = track.cardAt(tools.time)
            val scroll = key(layer.id) { rememberLazyListState(initialFirstVisibleItemIndex = active.coerceAtLeast(0)) }
            LaunchedEffect(scroll, active, this@BoxWithConstraints.maxWidth) {
                if (active >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == active }) {
                    scroll.requestScrollToItem(active)
                }
            }
            val paused = !ready || scroll.isScrollInProgress
            LazyRow(
                state = scroll, modifier = Modifier.weight(1f).heightIn(max = 118.dp).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                items(track.frames.size, key = { track.frames[it].time }) { index ->
                    val frame = track.frames[index]
                    val thumbnail = frameThumbnail(previews, layer.id, frame.time, paused)
                    FlipbookCard(
                        layer, frame, track.durationAt(index), thumbnail, ready, active == index,
                        selection?.selected?.contains(frame.time), select = {
                            tools.visitCell(state, track.layer, frame.time)
                        },
                        actions = {
                            if (state.timelineReady() && state.document === tools.document &&
                                state.animation.timeline === tools.timeline
                            ) menu = TimelineTools(tools.document, tools.timeline, frame.time)
                        },
                    )
                }
                if (selection == null) item { AppendDrawing(state, tools) }
            }
        }
    }
    if (ready && menu != null) {
        val target = menu ?: return
        val clipboard = state.animation.hasClipboard
        val batch = remember(target, clipboard) { TimelineBatchTools(target, null, clipboard) }
        var page by remember(batch) { mutableStateOf<FrameMenuPrompt>(BatchPrompt.Frame) }
        TimelineFramePrompt(state, batch, null, page) { next ->
            if (next == null) menu = null else page = next
        }
    }
}

@Composable
private fun FlipbookTrackPicker(
    state: StudioState, tools: TimelineTools, tracks: List<RasterTrack>, modifier: Modifier,
) {
    val current = tools.track
    var open by remember(tools) { mutableStateOf(false) }
    val title = stringResource(Res.string.timeline_pick_track)
    Box(modifier) {
        RevoTextButton(
            { open = true }, enabled = state.timelineReady() && (tracks.size > 1 || current == null),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (current == null) title else tools.layer?.name.orEmpty(),
                    Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(15.dp))
            }
        }
        if (open) {
            val dismiss = { open = false }
            DismissBeforeLeaving(dismiss)
            RevoDropdownMenu(true, dismiss) {
                for (track in tracks) {
                    val index = track.layer
                    RevoDropdownMenuItem(
                        tools.document.layers[index].name, selected = track == current,
                        onClick = {
                            dismiss()
                            if (track != current) tools.visitCell(state, index, tools.time)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FlipbookCard(
    layer: StudioLayer, frame: RasterKeyframe, span: Int, thumbnail: TimelineThumbnail?,
    enabled: Boolean, active: Boolean, chosen: Boolean?, select: () -> Unit, actions: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoTheme.current.cardShape
    val label = stringResource(Res.string.timeline_card, layer.name, frame.time + 1, span)
    val menu = stringResource(Res.string.timeline_frame_menu)
    val tint = timelineTagColor(frame.tag, colors.accent)
    val marked = chosen == true
    val border = if (active || marked) colors.accent else colors.subText.copy(.35f)
    val background = if (marked) colors.accent.copy(.28f) else colors.panelHi
    val show by rememberUpdatedState(actions)
    Column(
        Modifier.width(86.dp).fillMaxHeight().clip(shape).background(background)
            .border(if (active || marked) 2.dp else 1.dp, border, shape)
            .semantics {
                contentDescription = label
                selected = chosen ?: active
            }.pointerInput(enabled, chosen) {
                if (!enabled || chosen != null) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            show()
                        }
                    }
                }
            }.combinedClickable(
                enabled = enabled, onClick = select, onLongClickLabel = menu,
                onLongClick = if (chosen == null) actions else null,
            ).padding(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            TimelineDrawing(thumbnail, tint, Modifier.fillMaxSize())
            if (marked) {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.align(Alignment.TopEnd).size(16.dp), colors.accent)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (frame.tag in 1..3) Box(Modifier.size(6.dp).background(tint))
            Text(
                (frame.time + 1).toString(), Modifier.weight(1f), fontSize = 11.sp,
                color = if (active) colors.accent else colors.text,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
            )
            if (span > 1) Text("×$span", color = colors.subText, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun AppendDrawing(state: StudioState, tools: TimelineTools) {
    val blank = remember(tools) { tools.appendFrame(copy = false) }
    val copy = remember(tools) { tools.appendFrame(copy = true) }
    val ready = state.timelineReady()
    val colors = RevoTheme.colors
    val label = stringResource(Res.string.timeline_add_tail_frame)
    val duplicate = stringResource(Res.string.timeline_copy_tail_frame)
    val appendCopy: () -> Unit = { tools.dispatch(state, copy) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RevoTooltip(label) {
            Box(
                Modifier.size(44.dp).background(colors.panelHi, RevoTheme.current.cardShape)
                    .combinedClickable(
                        enabled = ready && blank != null, onClick = { tools.dispatch(state, blank) },
                        onLongClickLabel = duplicate, onLongClick = if (copy != null) appendCopy else null,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val tint = if (ready && blank != null) colors.accent else colors.subText
                Icon(Icons.Rounded.Add, label, Modifier.size(24.dp), tint)
            }
        }
        ActionIcon(Icons.Rounded.LibraryAdd, duplicate, ready && copy != null, onClick = appendCopy)
    }
}
