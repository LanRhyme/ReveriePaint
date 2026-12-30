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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (tools.timeline == null) {
            TimelineMediaButton(state, tools)
            StoryboardButton(state)
            TimelineMotionButton(state, tools)
        }
        val hint = if (enabled) Res.string.timeline_enable_hint else Res.string.timeline_select_paint
        RevoTooltip(stringResource(hint)) {
            RevoTextButton({ tools.dispatch(state, tools.enable()) }, primary = true, enabled = enabled) {
                Text(stringResource(Res.string.timeline_enable))
            }
        }
    }
}

@Composable
internal fun StudioTimelineEditor(
    state: StudioState,
    timeline: RasterTimeline,
    execute: (Command) -> Unit,
    onLayer: (LayerEdit) -> Unit,
    tiles: TileRenderer?,
) {
    val tools = remember(state.document, timeline) { TimelineTools(state.document, timeline) }
    var prompt by remember(tools) { mutableStateOf<TimelinePrompt?>(null) }
    val ready = state.timelineReady()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val baseWidth = if (state.animation.onOnionChange == null) 744.dp else 812.dp
        val mediaWidth = if (state.animation.onImportMedia == null) 0.dp else 32.dp
        val showImport = state.animation.onImportStoryboard != null && timeline.storyboard == null
        val audio = state.animation.onImportAudio != null || timeline.audio.isNotEmpty()
        val audioWidth = if (audio) 32.dp else 0.dp
        val previews = if (state.animation.onThumbnail == null) 0.dp else 32.dp
        val viewWidth = 114.dp + previews + if (state.animation.shiftAvailable) 32.dp else 0.dp
        val narrow = maxWidth < baseWidth + mediaWidth + audioWidth + viewWidth + (if (showImport) 32.dp else 0.dp)
        // Even a collapsed dock must leave one complete track and its controls reachable.
        val captionHeight = if (timeline.storyboard == null) 0.dp else 32.dp
        val minimum = (if (narrow) 186.dp else 150.dp) + captionHeight
        val height = if (maxHeight == Dp.Infinity) 220.dp else maxOf(minimum, maxHeight)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().height(height).padding(horizontal = 6.dp, vertical = 3.dp)) {
                if (timeline.storyboard != null) StoryboardReferenceBar(state, timeline)
                TimelineSurface(state, timeline, tools, onLayer, Modifier.fillMaxWidth().weight(1f))
                Row(
                    Modifier.fillMaxWidth().then(
                        if (narrow) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Transport(state, timeline, execute) { prompt = TimelinePrompt.Seek }
                    TimelineViews(state)
                    if (!narrow) {
                        KeyActions(state, tools, Modifier.weight(1f)) { prompt = it }
                        TimelineOnionActions(state, execute)
                    }
                    TimelineMediaButton(state, tools)
                    if (showImport) StoryboardButton(state)
                    if (audio) TimelineAudioButton(state, tools)
                    ActionIcon(
                        Icons.Rounded.IosShare, stringResource(Res.string.timeline_export),
                        state.available(Command.Animation),
                    ) { execute(Command.Animation) }
                    TimelineCycleButton(state, timeline, tools)
                    TimelineMotionButton(state, tools)
                    TimelineCameraButton(state, timeline, tools, tiles)
                    ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.timeline_settings), ready) {
                        prompt = TimelinePrompt.Settings
                    }
                }
                if (narrow) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        KeyActions(state, tools, Modifier.weight(1f)) { prompt = it }
                        TimelineOnionActions(state, execute)
                    }
                }
                TimelineStatus(state, timeline, tools)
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
    if (tools.marker != null) {
        Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
            Text(stringResource(Res.string.timeline_static_shared), color = RevoTheme.colors.text, fontSize = 12.sp)
        }
        return
    }
    val ready = state.timelineReady()
    val editable = ready && tools.editable
    val hasKey = editable && tools.exposure != null
    TimelineBatchBar(state, tools, modifier) {
        if (tools.track == null) {
            AnimateLayerButton(state)
            return@TimelineBatchBar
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
private fun TimelineOnionActions(state: StudioState, execute: (Command) -> Unit) {
    TimelineShiftButton(state)
    if (state.animation.onOnionChange == null) return
    ActionIcon(
        Icons.Rounded.FilterNone, stringResource(Command.OnionSkin.title),
        enabled = !state.animation.tracing && state.available(Command.OnionSkin),
        selected = !state.animation.tracing && state.animation.onionSkin,
    ) { execute(Command.OnionSkin) }
    ActionIcon(
        Icons.Rounded.Opacity, stringResource(Command.OnionSettings.title), state.available(Command.OnionSettings),
    ) { execute(Command.OnionSettings) }
}

@Composable
private fun KeyframePreference(state: StudioState) {
    val change = state.animation.onManualKeyframes ?: return
    val manual = state.animation.manualKeyframes
    val label = stringResource(Res.string.timeline_manual)
    val help = if (manual) Res.string.timeline_manual_hint else Res.string.timeline_auto_hint
    RevoTooltip(stringResource(help)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = RevoTheme.colors.text, fontSize = 12.sp)
            RevoSwitch(
                manual, change, Modifier.semantics { contentDescription = label }, enabled = state.timelineReady(),
            )
        }
    }
}

@Composable
private fun TimelineStatus(state: StudioState, timeline: RasterTimeline, tools: TimelineTools) {
    val colors = RevoTheme.colors
    val key = tools.exposure
    val auxiliary = timeline.usesStoryboardCel(state.document.active)
    val hint = when {
        tools.marker != null -> stringResource(Res.string.timeline_static_clear_hint)
        state.animation.selection.forTrack(tools) != null -> stringResource(Res.string.timeline_batch_hint)
        !tools.editable -> stringResource(Res.string.timeline_select_paint)
        auxiliary -> stringResource(Res.string.timeline_storyboard_auxiliary)
        tools.track == null -> stringResource(
            if (tools.enable() == null) Res.string.timeline_limit else Res.string.timeline_enable_hint,
        )
        tools.storyboardTrack -> stringResource(Res.string.storyboard_protected)
        !state.animation.manualKeyframes && !timeline.hasStoryboardBinding(state.document.active) -> when {
            key?.time == timeline.current -> stringResource(Res.string.timeline_key, timeline.current + 1)
            tools.blank() == null -> stringResource(Res.string.timeline_limit)
            else -> stringResource(Res.string.timeline_auto_hint)
        }
        key == null -> stringResource(Res.string.timeline_before_first)
        else -> stringResource(Res.string.timeline_exposure, key.time + 1)
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (tools.marker == null && !auxiliary && !timeline.hasStoryboardBinding(state.document.active)) {
            KeyframePreference(state)
        }
        TimelineMarkerChips(state, tools)
        Text(stringResource(Res.string.flipbook_fps, timeline.fps), color = colors.accent, fontSize = 12.sp)
        Text(
            stringResource(Res.string.timeline_range, timeline.first + 1, timeline.last + 1),
            color = colors.text, fontSize = 12.sp,
        )
        if (timeline.cycles.isNotEmpty()) {
            timeline.cycleAt(timeline.current)?.let {
                Text(cycleLabel(it), color = colors.accent, fontSize = 12.sp)
            }
            TimelineCycleLength(timeline.playbackCount, timeline.fps)
        }
        if (timeline.hasCameraKey(timeline.current)) {
            Text(
                stringResource(Res.string.timeline_camera_key, timeline.current + 1),
                color = if (state.animation.cameraEnabled) colors.accent else colors.subText, fontSize = 12.sp,
            )
        }
        val motion = timeline.motion[state.document.active]
        if (motion != null && motion.binarySearchBy(timeline.current) { it.frame } >= 0) {
            Text(
                stringResource(Res.string.anim_motion_key, timeline.current + 1),
                color = colors.accent, fontSize = 12.sp,
            )
        }
        if (key != null && key.tag in 1..3) {
            Text(stringResource(timelineTagTitle(key.tag)), color = colors.text, fontSize = 12.sp)
        }
        Text(hint, color = colors.subText, fontSize = 12.sp)
    }
}
