// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.MAX_AUDIO_BYTES
import com.reverie.paint.document.MAX_AUDIO_CLIPS
import com.reverie.paint.document.MAX_AUDIO_SOURCE_BYTES
import com.reverie.paint.model.AnimationAudioClips.MAX_TIMELINE_FRAMES
import com.reverie.paint.model.AudioClip
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private const val MIB = 1024 * 1024

@Composable
internal fun TimelineAudioButton(state: StudioState, tools: TimelineTools) {
    var open by remember(tools) { mutableStateOf(false) }
    ActionIcon(Icons.Rounded.LibraryMusic, stringResource(Res.string.anim_audio_menu), state.timelineReady()) {
        open = true
    }
    if (open) TimelineAudioDialog(state, remember(tools) { TimelineAudioTracks(tools) }) { open = false }
}

@Composable
internal fun TimelineAudioDialog(
    state: StudioState, tracks: TimelineAudioTracks, initialName: String? = null, dismiss: () -> Unit,
) {
    if (!tracks.current(state)) {
        LaunchedEffect(tracks) { dismiss() }
        return
    }
    val ready = state.timelineReady()
    var editing by remember(tracks) { mutableStateOf(tracks.clips.firstOrNull { it.name == initialName }) }
    val clip = editing
    var draft by remember(clip) { mutableStateOf(clip?.let { AudioClipDraft(it) }) }
    var confirm by remember(clip) { mutableStateOf(false) }
    val back: () -> Unit = {
        when {
            confirm -> confirm = false
            clip != null && initialName == null -> editing = null
            else -> dismiss()
        }
    }
    DismissBeforeLeaving(back)
    fun submit(edit: TimelineEdit?) {
        if (tracks.dispatch(state, edit)) dismiss()
    }
    if (confirm) {
        val title = if (clip == null) Res.string.anim_audio_remove_all else Res.string.anim_audio_remove_title
        val message = if (clip == null) stringResource(Res.string.anim_audio_clear_message, tracks.clips.size)
            else stringResource(Res.string.anim_audio_remove_message, clip.name)
        RevoConfirmDialog(
            title = stringResource(title), message = message,
            confirmText = stringResource(Res.string.anim_audio_remove_confirm),
            cancelText = stringResource(Res.string.cancel), isDestructive = true, confirmEnabled = ready,
            onConfirm = { submit(clip?.let(tracks::remove) ?: TimelineEdit.Audio(emptyList())) },
            onDismissRequest = back,
        )
    } else if (clip == null) {
        TimelineAudioList(state, tracks, { editing = it }, { confirm = true }, ::submit, dismiss)
    } else {
        AudioClipEditor(
            clip, checkNotNull(draft), ready, tracks.time, clip.name in state.animation.unsupportedAudioNames,
            onDraft = { draft = it }, remove = { confirm = true }, cancel = back,
            save = { submit(tracks.update(clip, it)) },
        )
    }
}

@Composable
private fun TimelineAudioList(
    state: StudioState, tracks: TimelineAudioTracks, edit: (AudioClip) -> Unit, clear: () -> Unit,
    submit: (TimelineEdit?) -> Unit, dismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val ready = state.timelineReady()
    RevoDialogSurface(dismiss, maxWidth = 488.dp) {
        Text(
            stringResource(Res.string.anim_audio_menu), color = colors.text,
            fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(
                    Res.string.anim_audio_limits, MAX_AUDIO_CLIPS, MAX_AUDIO_SOURCE_BYTES / MIB, MAX_AUDIO_BYTES / MIB,
                ),
                color = colors.subText, fontSize = 12.sp,
            )
            if (!tracks.hasRoom) {
                Text(stringResource(Res.string.anim_audio_limit), color = colors.error, fontSize = 12.sp)
            }
            if (tracks.clips.isNotEmpty()) {
                Text(stringResource(Res.string.anim_audio_hint), color = colors.subText, fontSize = 12.sp)
            }
            for (clip in tracks.clips) {
                val seek = tracks.seek(clip.startFrame)
                Row(
                    Modifier.fillMaxWidth().clip(RevoTheme.current.cardShape)
                        .background(colors.panelHi).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AudioMuteButton(clip, ready) { submit(tracks.mute(clip)) }
                    Column(
                        Modifier.weight(1f).clickable(enabled = ready, role = Role.Button) { edit(clip) }.padding(8.dp),
                    ) {
                        Text(clip.name, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(audioRange(clip), color = colors.subText, fontSize = 12.sp)
                        if (clip.name in state.animation.unsupportedAudioNames) {
                            Text(
                                stringResource(Res.string.anim_audio_unavailable),
                                color = colors.error, fontSize = 12.sp,
                            )
                        }
                        if (seek == null) {
                            Text(
                                stringResource(Res.string.anim_audio_outside), color = colors.subText, fontSize = 12.sp,
                            )
                        }
                    }
                    ActionIcon(
                        Icons.Rounded.MyLocation, stringResource(Res.string.anim_audio_locate, clip.name),
                        enabled = ready && seek != null,
                    ) { submit(seek) }
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (tracks.clips.isNotEmpty()) {
                RevoTextButton(clear, enabled = ready, contentColor = colors.error) {
                    Text(stringResource(Res.string.anim_audio_remove_all))
                }
            }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.close)) }
            if (state.animation.onImportAudio != null) {
                RevoButton(
                    { if (tracks.chooseFile(state)) dismiss() }, enabled = ready && tracks.hasRoom,
                ) { Text(stringResource(Res.string.anim_audio_file_open)) }
            }
        }
    }
}

@Composable
private fun AudioClipEditor(
    clip: AudioClip, draft: AudioClipDraft, ready: Boolean, current: Int, unsupported: Boolean,
    onDraft: (AudioClipDraft) -> Unit, remove: () -> Unit, cancel: () -> Unit, save: (AudioClip) -> Unit,
) {
    val colors = RevoTheme.colors
    val updated = remember(clip, draft) { draft.resolve(clip) }
    val digits = (MAX_TIMELINE_FRAMES + 1).toString().length
    RevoDialogSurface(cancel, maxWidth = 480.dp) {
        Text(
            clip.name, color = colors.text, fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (unsupported) {
                Text(stringResource(Res.string.anim_audio_unavailable), color = colors.error, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimelineFrameInput(Res.string.timeline_start, draft.start, Modifier.weight(1f), digits) {
                    onDraft(draft.copy(start = it))
                }
                RevoTextButton(
                    { onDraft(draft.copy(start = (current + 1).toString())) }, enabled = ready,
                ) { Text(stringResource(Res.string.anim_audio_playhead)) }
            }
            Text(
                stringResource(Res.string.anim_audio_source, clip.sourceDurationFrames),
                color = colors.subText, fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimelineFrameInput(Res.string.anim_audio_left, draft.left, Modifier.weight(1f), digits) {
                    onDraft(draft.copy(left = it))
                }
                TimelineFrameInput(Res.string.anim_audio_right, draft.right, Modifier.weight(1f), digits) {
                    onDraft(draft.copy(right = it))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (updated != null) {
                    Text(audioRange(updated), Modifier.weight(1f), color = colors.accent, fontSize = 12.sp)
                } else {
                    Text(
                        stringResource(Res.string.anim_audio_invalid, MAX_TIMELINE_FRAMES + 1),
                        Modifier.weight(1f), color = colors.error, fontSize = 12.sp,
                    )
                }
                RevoTextButton({ onDraft(draft.restore()) }, enabled = ready) {
                    Text(stringResource(Res.string.anim_audio_restore))
                }
            }
            if (updated != null && updated.startFrame > MAX_TIMELINE_TIME) {
                Text(stringResource(Res.string.anim_audio_outside), color = colors.subText, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = stringResource(Res.string.anim_audio_volume)
                Text("$label · ${(draft.volume * 100).roundToInt()}%", color = colors.text, fontSize = 13.sp)
                Spacer(Modifier.width(12.dp))
                RevoSlider(
                    draft.volume, { onDraft(draft.copy(volume = it)) },
                    Modifier.weight(1f).semantics { contentDescription = label }, enabled = ready,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val label = stringResource(Res.string.anim_audio_mute)
                Text(label, color = colors.text, fontSize = 13.sp)
                RevoSwitch(
                    draft.muted, { onDraft(draft.copy(muted = it)) },
                    Modifier.semantics { contentDescription = label }, enabled = ready,
                )
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(remove, enabled = ready, contentColor = colors.error) {
                Text(stringResource(Res.string.anim_audio_remove_confirm))
            }
            RevoTextButton(cancel) { Text(stringResource(Res.string.cancel)) }
            RevoButton(
                { updated?.let(save) }, enabled = ready && updated != null && updated != clip,
            ) { Text(stringResource(Res.string.confirm)) }
        }
    }
}
