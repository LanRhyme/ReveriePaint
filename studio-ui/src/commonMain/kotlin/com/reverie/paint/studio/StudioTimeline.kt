// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
internal fun StudioTimeline(
    state: StudioState, execute: (Command) -> Unit, onLayer: (LayerEdit) -> Unit,
    tiles: TileRenderer? = null, onDisplay: (FrameDisplay) -> Unit,
) {
    val doc = state.document
    val timeline = state.animation.timeline
    if (timeline != null) {
        StudioTimelineEditor(state, timeline, execute, onLayer, tiles)
        return
    }
    if (!doc.independentFrames) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (state.animation.onEdit != null) {
                AnimateLayerButton(state)
                val help = if (state.document.current?.node?.paint == true) Res.string.timeline_enable_hint
                    else Res.string.timeline_select_paint
                Text(stringResource(help), Modifier.padding(12.dp), color = RevoTheme.colors.subText)
            } else {
                Text(
                    stringResource(Res.string.tree_no_frames), Modifier.padding(12.dp),
                    color = RevoTheme.colors.subText,
                )
            }
            StudioCompositionGuides(state)
        }
        return
    }
    val options = state.flipbook
    val sequence = remember(doc.layers, options.pin) { FrameSequence.from(doc, options.pin) }
    val scroll = rememberLazyListState()
    val colors = RevoTheme.colors
    LaunchedEffect(doc.active, sequence) {
        val frame = sequence.layers.indexOf(doc.active)
        if (frame >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == frame }) {
            scroll.requestScrollToItem(frame)
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionIcon(
                Icons.Rounded.PlayCircle, stringResource(Res.string.flipbook_open), state.available(Command.Animation),
            ) { execute(Command.Animation) }
            if (state.animation.onEdit != null) AnimateLayerButton(state)
            ActionIcon(Icons.Rounded.Add, stringResource(Command.AddLayer.title), state.available(Command.AddLayer)) {
                execute(Command.AddLayer)
            }
            ActionIcon(
                Icons.Rounded.LibraryAdd, stringResource(Command.Duplicate.title), state.available(Command.Duplicate),
            ) { execute(Command.Duplicate) }
            ActionIcon(
                Icons.Rounded.SkipPrevious, stringResource(Command.PreviousFrame.title),
                state.available(Command.PreviousFrame),
            ) { execute(Command.PreviousFrame) }
            ActionIcon(
                Icons.Rounded.SkipNext, stringResource(Command.NextFrame.title), state.available(Command.NextFrame),
            ) { execute(Command.NextFrame) }
            FrameModePicker(options.display, onDisplay)
            ActionIcon(Icons.Rounded.Tune, stringResource(Command.OnionSettings.title), !state.busy) {
                execute(Command.OnionSettings)
            }
            if (canPin(doc)) PinBackground(options.pin) { onDisplay(options.display.copy(pin = it, solo = null)) }
            Text(stringResource(Res.string.flipbook_fps, options.fps), color = colors.text, fontSize = 13.sp)
        }
        val hint = when {
            options.display.solo != null -> Res.string.layer_solo
            !sequence.playable -> Res.string.flipbook_empty
            options.display.mode == FrameMode.ALL -> Res.string.flipbook_help
            doc.active !in sequence.layers -> Res.string.frame_suspended
            options.display.mode == FrameMode.ONION -> Res.string.onion_hint
            else -> Res.string.frame_hint
        }
        Text(stringResource(hint), color = colors.subText, fontSize = 12.sp)
        LazyRow(
            Modifier.fillMaxWidth().height(82.dp), state = scroll,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(sequence.layers.size, key = { doc.layers[sequence.layers[it]].id }) { frame ->
                val index = sequence.layers[frame]
                val layer = doc.layers[index]
                val selected = doc.active == index
                Column(
                    Modifier.width(96.dp).clip(RevoTheme.current.cardShape)
                        .background(if (selected) colors.accent.copy(.18f) else colors.panelHi)
                        .clickable(enabled = !state.busy && options.display.solo == null) {
                            onLayer(LayerEdit.Select(index))
                        }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(52.dp).background(rememberChecker())) {
                        layer.preview?.let { Image(it, layer.name, Modifier.fillMaxSize()) }
                    }
                    Text(
                        "${frame + 1}  ${layer.name}", color = if (selected) colors.accent else colors.text,
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun canPin(document: StudioDocument): Boolean =
    document.layers.firstOrNull()?.visible == true && document.layers.count { it.visible } >= 2

@Composable
private fun PinBackground(value: Boolean, update: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.clickable { update(!value) },
    ) {
        RevoCheckbox(value, update)
        Text(stringResource(Res.string.flipbook_base), color = RevoTheme.colors.text, fontSize = 13.sp)
    }
}

@Composable
fun FlipbookDialog(
    state: StudioState,
    book: Flipbook,
    reload: (Boolean) -> Unit,
    export: () -> Unit,
    onFrameSettled: (() -> Unit)? = null,
    dismiss: () -> Unit,
) {
    val cursor = remember(book) { PlaybackCursor(book.frames.size) }
    PlaybackDialog(state, cursor, state.flipbook, onFrameSettled, dismiss, export, reload = reload) {
        val frame = book.frames[cursor.position]
        Image(
            frame, null, Modifier.aspectRatio(frame.width.toFloat() / frame.height).background(rememberChecker()),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
fun TimelinePreviewDialog(
    state: StudioState,
    preview: TimelinePreview,
    onDismiss: () -> Unit,
    onFrameSettled: (() -> Unit)? = null,
    isProject: Boolean = false,
    autoPlay: Boolean = false,
    onEditCopy: (() -> Unit)? = null,
    onExport: (mode: AnimationPlaybackMode, fps: Int) -> Unit,
) {
    val playback = remember(preview, isProject, autoPlay) {
        TimelinePlayback(preview.timeline).apply {
            if (isProject) options.mode = state.animation.mode
            if (autoPlay) cursor.toggle(options.mode)
        }
    }
    if (isProject) {
        LaunchedEffect(playback.options.mode) { state.animation.mode = playback.options.mode }
    }
    PlaybackDialog(
        state, playback.cursor, playback.options, onFrameSettled, onDismiss,
        export = {
            playback.cursor.pause()
            onExport(playback.options.mode, playback.options.fps)
        },
        playback = playback, cameraEnabled = preview.cameraEnabled, isProject = isProject,
        editCopy = onEditCopy.takeUnless { isProject },
    ) { TimelinePreviewFrame(preview, playback.time) }
}

@Composable
private fun PlaybackDialog(
    state: StudioState,
    cursor: PlaybackCursor,
    options: FlipbookOptions,
    onFrameSettled: (() -> Unit)?,
    dismiss: () -> Unit,
    export: () -> Unit,
    reload: ((Boolean) -> Unit)? = null,
    playback: TimelinePlayback? = null,
    cameraEnabled: Boolean = true,
    isProject: Boolean = false,
    editCopy: (() -> Unit)? = null,
    frame: @Composable BoxScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    val focus = remember { FocusRequester() }
    val timeline = playback?.timeline
    val keys = remember(cursor, state, options) { PlaybackKeys(state, cursor, options) }
    PlaybackClock(cursor, options.fps, options.mode)
    // A software surface can miss the last presentation when there is no subsequent frame.
    if (onFrameSettled != null && !cursor.playing) {
        LaunchedEffect(cursor, cursor.position, options.mode) { onFrameSettled() }
    }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val frameHeight = (windowHeight - 456.dp).coerceIn(128.dp, 224.dp)
    RevoDialogSurface(dismiss, maxWidth = 620.dp) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(
            Modifier.weight(1f, fill = false).onPreviewKeyEvent(keys::handle).focusRequester(focus).focusable()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val title = if (timeline == null) Res.string.flipbook else Res.string.timeline_preview
                Text(stringResource(title), fontWeight = FontWeight.SemiBold, color = colors.text)
                Spacer(Modifier.weight(1f))
                if (reload != null && canPin(state.document)) PinBackground(options.pin, reload)
                if (timeline != null && timeline.camera.isNotEmpty()) {
                    val status = if (cameraEnabled) Res.string.timeline_camera_on
                        else Res.string.timeline_camera_off
                    Text(stringResource(status), color = colors.subText, fontSize = 12.sp)
                }
            }
            Box(
                Modifier.fillMaxWidth().height(frameHeight).background(colors.bg),
                contentAlignment = Alignment.Center, content = frame,
            )
            if (playback != null && playback.timeline.storyboard != null) {
                StoryboardSubtitle(playback.timeline, playback.time)
            }
            PlaybackControls(cursor, options.mode, playback)
            Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(Res.string.flipbook_fps, options.fps), fontSize = 13.sp, color = colors.text)
                RevoSlider(
                    options.fps.toFloat(), { options.setSpeed(it.roundToInt()) }, Modifier.weight(1f),
                    1f..options.maxFps.toFloat(),
                )
            }
            RevoSegmentedBar(
                AnimationPlaybackMode.entries.map { stringResource(it.title) },
                options.mode.ordinal, { options.mode = AnimationPlaybackMode.entries[it] },
            )
            if (timeline == null) {
                Text(stringResource(Res.string.flipbook_help), color = colors.subText, fontSize = 12.sp)
                Text(stringResource(Res.string.flipbook_format), color = colors.subText, fontSize = 12.sp)
            } else {
                val info = if (isProject) Res.string.timeline_project else Res.string.timeline_preview_info
                Text(
                    stringResource(info, timeline.tracks.size),
                    color = colors.subText, fontSize = 12.sp,
                )
                if (timeline.ignoredAnnotations) {
                    Text(stringResource(Res.string.timeline_preview_stale), color = colors.subText, fontSize = 12.sp)
                }
                Text(stringResource(Res.string.timeline_preview_export), color = colors.subText, fontSize = 12.sp)
                if (editCopy != null) {
                    Text(stringResource(Res.string.timeline_copy_hint), color = colors.subText, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (editCopy != null) {
                RevoTextButton({ cursor.pause(); editCopy() }) { Text(stringResource(Res.string.timeline_edit_copy)) }
            }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.confirm)) }
            RevoButton(export) { Text(stringResource(Res.string.flipbook_export)) }
        }
    }
}

@Composable
private fun PlaybackClock(cursor: PlaybackCursor, fps: Int, mode: AnimationPlaybackMode) {
    LaunchedEffect(cursor, cursor.playing, fps, mode) {
        if (!cursor.playing) return@LaunchedEffect
        var previous = withFrameNanos { it }
        var remainder = 0L
        while (cursor.playing) {
            val now = withFrameNanos { it }
            // Ignore long suspends such as a sleeping computer. Keep fractional frame time between ticks.
            remainder += (now - previous).coerceIn(0L, 250_000_000L) * fps
            previous = now
            while (remainder >= 1_000_000_000L && cursor.playing) {
                cursor.advance(mode)
                remainder -= 1_000_000_000L
            }
        }
    }
}

@Composable
private fun PlaybackControls(cursor: PlaybackCursor, mode: AnimationPlaybackMode, playback: TimelinePlayback?) {
    val count = cursor.count
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(Icons.Rounded.SkipPrevious, stringResource(Res.string.flipbook_back), cursor.position > 0) {
            cursor.jump(cursor.position - 1)
        }
        ActionIcon(
            if (cursor.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (cursor.playing) Res.string.flipbook_pause else Res.string.flipbook_play), count > 1,
        ) { cursor.toggle(mode) }
        ActionIcon(Icons.Rounded.SkipNext, stringResource(Res.string.flipbook_next), cursor.position < count - 1) {
            cursor.jump(cursor.position + 1)
        }
        Spacer(Modifier.width(8.dp))
        val position = if (playback == null) {
            stringResource(Res.string.flipbook_position, cursor.position + 1, count)
        } else {
            // The Android timeline displays one-based absolute frame numbers, even for a cropped range.
            val source = playback.timeline
            stringResource(
                Res.string.timeline_preview_position, playback.time + 1L, source.first + 1L, source.last + 1L,
            )
        }
        Text(position, fontSize = 13.sp, color = RevoTheme.colors.text)
    }
    if (playback?.repeated == true) {
        Text(
            stringResource(
                Res.string.timeline_cycle_position, cursor.position + 1, count,
                playbackSeconds(count, playback.options.fps),
            ),
            fontSize = 12.sp, color = RevoTheme.colors.subText,
        )
    }
    if (count > 1) {
        RevoSlider(
            cursor.position.toFloat(), { cursor.jump(it.roundToInt()) }, Modifier.fillMaxWidth(),
            0f..(count - 1).toFloat(),
        )
    }
}
