// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

internal sealed interface FrameMenuPrompt
internal enum class BatchPrompt : FrameMenuPrompt { Frame, Timing, Delete }

@Composable
internal fun TimelineBatchBar(
    state: StudioState, tools: TimelineTools, modifier: Modifier, single: @Composable () -> Unit,
) {
    val mode = state.animation.selection
    val selection = mode.forTrack(tools)
    val clipboard = state.animation.hasClipboard
    val batch = remember(tools, selection, clipboard) { TimelineBatchTools(tools, selection, clipboard) }
    var prompt by remember(batch) { mutableStateOf<FrameMenuPrompt?>(null) }
    val ready = state.timelineReady()
    val editable = ready && tools.editable
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (selection != null) {
            ActionIcon(Icons.Rounded.Close, stringResource(Res.string.timeline_batch_exit), ready) { mode.exit() }
        }
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (selection != null) {
                val count = selection.ordered.size
                Text(
                    stringResource(Res.string.timeline_selected, count), color = RevoTheme.colors.accent,
                    fontSize = 12.sp,
                )
                ActionIcon(Icons.Rounded.SelectAll, stringResource(Res.string.timeline_select_all), ready) {
                    mode.all(tools)
                }
                ActionIcon(Icons.Rounded.FlipToFront, stringResource(Res.string.timeline_invert), ready) {
                    mode.all(tools, invert = true)
                }
                RevoTextButton({ prompt = BatchPrompt.Timing }, enabled = editable && count > 0) {
                    Text(stringResource(Res.string.timeline_timing))
                }
                ActionIcon(
                    Icons.Rounded.Layers, stringResource(Res.string.timeline_to_layers), editable && count > 0,
                ) { prompt = FrameTool.Layers }
                val duplicate = batch.edit(TimelineBatch.Duplicate)
                ActionIcon(
                    Icons.Rounded.LibraryAdd, stringResource(Res.string.timeline_batch_duplicate),
                    ready && duplicate != null,
                ) { if (duplicate != null) batch.dispatch(state, duplicate) }
                ActionIcon(
                    Icons.Rounded.DeleteOutline, stringResource(Res.string.timeline_batch_delete),
                    enabled = editable && count > 0,
                ) { prompt = BatchPrompt.Delete }
            } else {
                if (tools.track != null) {
                    ActionIcon(Icons.Rounded.Checklist, stringResource(Res.string.timeline_multi), editable) {
                        tools.enterSelection(state)
                    }
                }
                if (tools.track != null || clipboard) {
                    val enabled = when {
                        !ready -> false
                        tools.track == null -> batch.edit(TimelineBatch.Paste) != null
                        else -> tools.editable || batch.edit(TimelineBatch.Copy) != null
                    }
                    ActionIcon(Icons.Rounded.ContentPaste, stringResource(Res.string.timeline_frame_menu), enabled) {
                        prompt = BatchPrompt.Frame
                    }
                }
                single()
            }
        }
    }
    if (ready) TimelineFramePrompt(state, batch, selection, prompt) { prompt = it }
}

@Composable
internal fun TimelineFramePrompt(
    state: StudioState, batch: TimelineBatchTools, selection: TimelineSelection?, page: FrameMenuPrompt?,
    open: (FrameMenuPrompt?) -> Unit,
) {
    when (page) {
        is BatchPrompt -> TimelineBatchDialog(
            batch, page, selection?.ordered?.size ?: 0, open = open, dismiss = { open(null) },
        ) { edit ->
            if (batch.dispatch(state, edit)) open(null)
        }
        is FrameTool -> TimelineFrameToolDialog(state, batch.source, selection, page) { open(null) }
        null -> Unit
    }
}
