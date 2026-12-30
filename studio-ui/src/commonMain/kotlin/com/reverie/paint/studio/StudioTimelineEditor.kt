// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

internal enum class TimelinePrompt { Seek, Settings, Transfer, Delete, Tag, Hold }

@Composable
internal fun AnimateLayerButton(state: StudioState) {
    val tools = remember(state.document, state.animation.timeline) {
        TimelineTools(state.document, state.animation.timeline)
    }
    val enabled = state.timelineReady() && tools.enable() != null
    RevoTooltip(stringResource(if (enabled) Res.string.timeline_enable_hint else Res.string.timeline_select_paint)) {
        RevoTextButton({ tools.dispatch(state, tools.enable()) }, primary = true, enabled = enabled) {
            Text(stringResource(Res.string.timeline_enable))
        }
    }
}

@Composable
internal fun StudioTimelineEditor(
    state: StudioState,
    timeline: RasterTimeline,
    execute: (Command) -> Unit,
    onLayer: (LayerEdit) -> Unit,
) {
    val tools = remember(state.document, timeline) { TimelineTools(state.document, timeline) }
    var prompt by remember(tools) { mutableStateOf<TimelinePrompt?>(null) }
    val ready = state.timelineReady()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 640.dp
        // Even a collapsed dock must leave one complete track and its controls reachable.
        val minimum = if (narrow) 178.dp else 140.dp
        val height = if (maxHeight == Dp.Infinity) 220.dp else maxOf(minimum, maxHeight)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().height(height).padding(horizontal = 6.dp, vertical = 3.dp)) {
                TimelineGrid(state, timeline, tools, onLayer, Modifier.fillMaxWidth().weight(1f))
                Row(
                    Modifier.fillMaxWidth().then(
                        if (narrow) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Transport(state, timeline, execute) { prompt = TimelinePrompt.Seek }
                    if (!narrow) {
                        KeyActions(state, tools, Modifier.weight(1f)) { prompt = it }
                    }
                    ActionIcon(
                        Icons.Rounded.IosShare, stringResource(Res.string.timeline_export),
                        state.available(Command.Animation),
                    ) { execute(Command.Animation) }
                    ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.timeline_settings), ready) {
                        prompt = TimelinePrompt.Settings
                    }
                }
                if (narrow) KeyActions(state, tools, Modifier.fillMaxWidth()) { prompt = it }
                TimelineStatus(timeline, tools)
            }
        }
    }
    if (ready) prompt?.let { action ->
        TimelineEditDialog(action, timeline, tools, dismiss = { prompt = null }) { edit ->
            prompt = null
            tools.dispatch(state, edit)
        }
    }
}

@Composable
private fun Transport(
    state: StudioState,
    timeline: RasterTimeline,
    execute: (Command) -> Unit,
    jump: () -> Unit,
) {
    val previous = Command.PreviousFrame
    val next = Command.NextFrame
    ActionIcon(Icons.Rounded.SkipPrevious, stringResource(previous.title), state.available(previous)) {
        execute(previous)
    }
    ActionIcon(Icons.Rounded.PlayArrow, stringResource(Res.string.flipbook_play), state.available(Command.PlayPause)) {
        execute(Command.PlayPause)
    }
    ActionIcon(Icons.Rounded.SkipNext, stringResource(next.title), state.available(next)) { execute(next) }
    val mode = state.animation.mode
    val icon = when (mode) {
        AnimationPlaybackMode.LOOP -> Icons.Rounded.Repeat
        AnimationPlaybackMode.PING_PONG -> Icons.AutoMirrored.Rounded.CompareArrows
        AnimationPlaybackMode.ONCE -> Icons.Rounded.East
    }
    ActionIcon(icon, stringResource(mode.title), state.available(Command.CyclePlayback)) {
        execute(Command.CyclePlayback)
    }
    RevoTooltip(stringResource(Res.string.timeline_jump)) {
        RevoTextButton(jump, enabled = state.timelineReady()) {
            Text(stringResource(Res.string.timeline_time, timeline.current + 1), maxLines = 1)
        }
    }
}

@Composable
private fun KeyActions(
    state: StudioState,
    tools: TimelineTools,
    modifier: Modifier,
    open: (TimelinePrompt) -> Unit,
) {
    val ready = state.timelineReady()
    val editable = ready && tools.editable
    val hasKey = editable && tools.exposure != null
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (tools.track == null) {
            AnimateLayerButton(state)
            return@Row
        }
        ActionIcon(Icons.Rounded.AddBox, stringResource(Res.string.timeline_blank), ready && tools.blank() != null) {
            tools.dispatch(state, tools.blank())
        }
        ActionIcon(
            Icons.Rounded.LibraryAdd, stringResource(Res.string.timeline_duplicate), ready && tools.duplicate() != null,
        ) { tools.dispatch(state, tools.duplicate()) }
        ActionIcon(Icons.Rounded.SwapHoriz, stringResource(Res.string.timeline_transfer), hasKey) {
            open(TimelinePrompt.Transfer)
        }
        ActionIcon(Icons.Rounded.Bookmark, stringResource(Res.string.timeline_tag), hasKey) {
            open(TimelinePrompt.Tag)
        }
        ActionIcon(Icons.Rounded.Timer, stringResource(Res.string.timeline_hold), editable) {
            open(TimelinePrompt.Hold)
        }
        ActionIcon(
            Icons.Rounded.DeleteOutline, stringResource(Res.string.timeline_delete), ready && tools.remove() != null,
        ) { open(TimelinePrompt.Delete) }
    }
}

@Composable
private fun TimelineStatus(timeline: RasterTimeline, tools: TimelineTools) {
    val colors = RevoTheme.colors
    val key = tools.exposure
    val hint = when {
        !tools.editable -> stringResource(Res.string.timeline_select_paint)
        tools.track == null -> stringResource(
            if (tools.enable() == null) Res.string.timeline_limit else Res.string.timeline_enable_hint,
        )
        key == null -> stringResource(Res.string.timeline_before_first)
        tools.blank() == null -> stringResource(Res.string.timeline_limit)
        else -> stringResource(Res.string.timeline_exposure, key.time + 1)
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(Res.string.flipbook_fps, timeline.fps), color = colors.accent, fontSize = 12.sp)
        Text(
            stringResource(Res.string.timeline_range, timeline.first + 1, timeline.last + 1),
            color = colors.text, fontSize = 12.sp,
        )
        if (key != null && key.tag in 1..3) {
            Text(stringResource(timelineTagTitle(key.tag)), color = colors.text, fontSize = 12.sp)
        }
        Text(hint, color = colors.subText, fontSize = 12.sp)
    }
}
