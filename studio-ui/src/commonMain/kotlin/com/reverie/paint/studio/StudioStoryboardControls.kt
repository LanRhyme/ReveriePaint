// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
private fun rememberShots(timeline: RasterTimeline): StoryboardShots? {
    val board = timeline.storyboard ?: return null
    return remember(board, timeline.tracks) { StoryboardShots(board, timeline) }
}

@Composable
internal fun StoryboardButton(state: StudioState) {
    if (state.animation.onImportStoryboard == null) return
    var open by remember(state) { mutableStateOf(false) }
    ActionIcon(Icons.Rounded.Subtitles, stringResource(Res.string.srt_import_title), state.timelineReady()) {
        open = true
    }
    if (open) StoryboardDialog(state) { open = false }
}

/** Reference text lives outside the frame renderer, including during playback with a camera or cycles. */
@Composable
internal fun StoryboardSubtitle(timeline: RasterTimeline, time: Int) {
    val list = rememberShots(timeline) ?: return
    val cue = list.cue(list.active(time))
    Text(
        cue?.text.orEmpty(), Modifier.fillMaxWidth(), color = RevoTheme.colors.text,
        fontSize = 13.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun StoryboardReferenceBar(state: StudioState, timeline: RasterTimeline) {
    val list = rememberShots(timeline) ?: return
    val active = list.active(timeline.current)
    val colors = RevoTheme.colors
    var open by remember(state) { mutableStateOf(false) }
    val title = stringResource(Res.string.storyboard_title)
    val ready = state.timelineReady()
    Row(
        Modifier.fillMaxWidth().height(32.dp).clip(RevoTheme.current.cardShape).background(colors.panelHi)
            .clickable(enabled = ready, role = Role.Button, onClickLabel = title) { open = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(Icons.Rounded.Subtitles, title, ready) { open = true }
        val summary = when {
            list.indices.isEmpty() -> Res.string.storyboard_empty
            !list.mapped -> Res.string.srt_mapping_changed
            active < 0 -> Res.string.srt_reference_gap
            else -> null
        }
        if (summary != null) {
            Text(stringResource(summary), color = colors.subText, fontSize = 12.sp, maxLines = 1)
        } else {
            Text(
                stringResource(Res.string.storyboard_active, active + 1, list.indices.size),
                color = colors.accent, fontSize = 12.sp, maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                list.cue(active)?.text.orEmpty(), Modifier.weight(1f), color = colors.text,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (open) StoryboardDialog(state) { open = false }
}

private sealed interface BoardPage {
    data object Browse : BoardPage
    data object Import : BoardPage
    data object Export : BoardPage
    data object Clear : BoardPage
    data class Edit(val position: Int, val start: Boolean = false) : BoardPage
    data class Delete(val position: Int) : BoardPage
}

@Composable
internal fun StoryboardDialog(state: StudioState, dismiss: () -> Unit) {
    val timeline = state.animation.timeline
    val list = timeline?.let { rememberShots(it) }
    val tools = remember(state.document, timeline) { TimelineTools(state.document, timeline) }
    val actions = list?.let { remember(it, tools) { StoryboardActions(tools, it) } }
    var page by remember { mutableStateOf<BoardPage>(if (list == null) BoardPage.Import else BoardPage.Browse) }
    val back: () -> Unit = {
        if (list == null || page == BoardPage.Browse) dismiss() else page = BoardPage.Browse
    }
    DismissBeforeLeaving(back)
    val entered = remember(page) { tools }
    if (page != BoardPage.Browse && page !is BoardPage.Edit && entered !== tools) {
        // A confirmation must never retarget a different shot after undo, layer changes or project replacement.
        LaunchedEffect(Unit) { back() }
        return
    }
    if (page == BoardPage.Import) {
        StoryboardImportDialog(state, list != null, back, dismiss)
        return
    }
    if (list == null || actions == null) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    val ready = state.timelineReady()
    when (val p = page) {
        BoardPage.Browse -> StoryboardList(state, actions, timeline.current, { page = it }, dismiss)
        BoardPage.Import -> Unit
        BoardPage.Export -> StoryboardPdfDialog(ready, back) { cells ->
            if (actions.export(state, cells)) dismiss()
        }
        BoardPage.Clear -> RevoConfirmDialog(
            title = stringResource(Res.string.srt_remove_title),
            message = stringResource(Res.string.srt_remove_message),
            confirmText = stringResource(Res.string.srt_remove_confirm),
            cancelText = stringResource(Res.string.cancel),
            onConfirm = { if (tools.dispatch(state, TimelineEdit.ClearStoryboard)) dismiss() },
            onDismissRequest = back, isDestructive = true, confirmEnabled = ready,
        )
        is BoardPage.Delete -> RevoConfirmDialog(
            title = stringResource(Res.string.srt_delete_cue_title),
            message = stringResource(Res.string.srt_shot_header, p.position + 1) + "\n" +
                stringResource(Res.string.srt_delete_cue_message),
            confirmText = stringResource(Res.string.srt_delete_cue_confirm),
            cancelText = stringResource(Res.string.cancel),
            onConfirm = { if (tools.dispatch(state, actions.remove(p.position))) page = BoardPage.Browse },
            onDismissRequest = back, isDestructive = true, confirmEnabled = ready,
        )
        is BoardPage.Edit -> key(p) {
            StoryboardCaptionDialog(state, actions, p.position, p.start, back) {
                page = BoardPage.Edit(p.position + 1, start = true)
            }
        }
    }
}

@Composable
private fun StoryboardList(
    state: StudioState, actions: StoryboardActions, time: Int, select: (BoardPage) -> Unit, dismiss: () -> Unit,
) {
    val list = actions.list
    val ready = state.timelineReady()
    val colors = RevoTheme.colors
    val active = list.active(time)
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = active.coerceAtLeast(0))
    RevoDialogSurface(dismiss, maxWidth = 556.dp) {
        Text(
            stringResource(Res.string.storyboard_title), color = colors.text,
            fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
        )
        val status = when {
            list.indices.isEmpty() -> stringResource(Res.string.storyboard_empty)
            !list.mapped -> stringResource(Res.string.srt_mapping_changed)
            !list.board.singleFrame -> stringResource(Res.string.srt_list_title, list.board.fps)
            else -> stringResource(Res.string.storyboard_hint)
        }
        Text(status, Modifier.padding(vertical = 6.dp), color = colors.subText, fontSize = 12.sp)
        if (!actions.canWrite) {
            Text(stringResource(Res.string.storyboard_read_only), color = colors.subText, fontSize = 12.sp)
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false), state = scroll,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(list.indices.size) { i ->
                val cue = list.cue(i) ?: return@items
                val jump = actions.seek(i)
                val shot = stringResource(Res.string.srt_shot_header, i + 1)
                val caption = if (jump == null) shot else shot + " · " +
                    stringResource(Res.string.timeline_time, jump.time + 1)
                val accent = if (i == active) colors.accent.copy(.12f) else colors.panelHi
                Row(
                    Modifier.fillMaxWidth().clip(RevoTheme.current.cardShape).background(accent),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).clickable(enabled = ready && jump != null, role = Role.Button) {
                            if (actions.source.dispatch(state, jump)) dismiss()
                        }.padding(10.dp),
                    ) {
                        Text(caption, fontSize = 12.sp, color = colors.accent)
                        Text(
                            SrtStoryboard.timestamp(cue.startMs) + " – " + SrtStoryboard.timestamp(cue.endMs),
                            color = colors.subText, fontSize = 11.sp,
                        )
                        Text(cue.text, color = colors.text, fontSize = 14.sp)
                    }
                    if (actions.canWrite) {
                        ActionIcon(Icons.Rounded.Edit, stringResource(Res.string.storyboard_edit, i + 1), ready) {
                            select(BoardPage.Edit(i))
                        }
                    }
                    if (actions.canRemove) {
                        ActionIcon(
                            Icons.Rounded.DeleteOutline, stringResource(Res.string.storyboard_delete, i + 1), ready,
                        ) { select(BoardPage.Delete(i)) }
                    }
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (state.animation.onImportStoryboard != null) {
                RevoTextButton({ select(BoardPage.Import) }, enabled = ready) {
                    Text(stringResource(Res.string.srt_import_title))
                }
            }
            if (state.animation.onExportStoryboard != null) {
                RevoTextButton({ select(BoardPage.Export) }, enabled = ready && list.mapped) {
                    Text(stringResource(Res.string.srt_pdf_export))
                }
            }
            RevoTextButton({ select(BoardPage.Clear) }, enabled = ready, contentColor = colors.error) {
                Text(stringResource(Res.string.srt_remove_confirm))
            }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.close)) }
        }
    }
}

@Composable
private fun StoryboardPdfDialog(ready: Boolean, back: () -> Unit, export: (Int) -> Unit) {
    val colors = RevoTheme.colors
    RevoDialogSurface(back, maxWidth = 420.dp) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(Res.string.srt_pdf_layout_title),
                color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
            )
            Text(stringResource(Res.string.srt_pdf_layout_description), fontSize = 13.sp, color = colors.subText)
            RevoButton({ export(4) }, Modifier.fillMaxWidth(), enabled = ready) {
                Text(stringResource(Res.string.srt_pdf_four))
            }
            RevoButton({ export(6) }, Modifier.fillMaxWidth(), primary = false, enabled = ready) {
                Text(stringResource(Res.string.srt_pdf_six))
            }
        }
        RevoTextButton(back, Modifier.align(Alignment.End)) { Text(stringResource(Res.string.cancel)) }
    }
}
