// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.AudioClip
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTooltip
import kotlin.math.abs

@Composable
internal fun AudioMuteButton(clip: AudioClip, enabled: Boolean, toggle: () -> Unit) {
    val label = if (clip.muted) Res.string.anim_audio_unmute else Res.string.anim_audio_mute
    val icon = if (clip.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp
    ActionIcon(icon, stringResource(label) + " · " + clip.name, enabled, selected = clip.muted, onClick = toggle)
}

@Composable
internal fun audioRange(clip: AudioClip) =
    stringResource(Res.string.anim_audio_range, clip.startFrame + 1, clip.durationFrames)

@Composable
internal fun TimelineAudioRow(
    state: StudioState, tracks: TimelineAudioTracks, clip: AudioClip, header: Dp, window: TimelineWindow,
    edit: (String) -> Unit,
) {
    val colors = RevoTheme.colors
    val ready = state.timelineReady()
    val unsupported = clip.name in state.animation.unsupportedAudioNames
    val waveform = state.animation.audioWaveforms[clip.name].orEmpty()
    val title = stringResource(Res.string.anim_audio_bar_label, clip.name)
    val warning = if (unsupported) stringResource(Res.string.anim_audio_unavailable) else null
    var preview by remember(clip) { mutableStateOf<AudioClip?>(null) }
    var cursor by remember(clip) { mutableStateOf<Int?>(null) }
    val display = preview ?: clip
    val range = audioRange(display)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp).height(32.dp).background(colors.panelHi.copy(.45f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.width(header).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            AudioMuteButton(clip, ready) { tracks.dispatch(state, tracks.mute(clip)) }
            RevoTooltip(warning ?: "$title · $range") {
                Row(
                    Modifier.fillMaxHeight().clickable(ready) { edit(clip.name) }.padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (warning != null) {
                        Icon(Icons.Rounded.WarningAmber, warning, Modifier.size(14.dp), tint = colors.error)
                    }
                    Text(
                        if (preview == null) clip.name else range, color = colors.text, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val tone = when {
            unsupported -> colors.error
            clip.muted -> colors.subText
            else -> colors.accent
        }
        val first = window.first
        Canvas(
            Modifier.weight(1f).fillMaxHeight().clipToBounds().semantics {
                contentDescription = title
                stateDescription = range
                if (ready) onClick { edit(clip.name); true } else disabled()
            }.pointerInput(ready, tracks, clip, first, window.count) {
                if (!ready) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (size.width <= 0) return@awaitEachGesture
                    val lane = AudioLane(first, window.count, size.width.toFloat())
                    val handle = lane.handle(clip, down.position.x, 12.dp.toPx())
                    val slop = viewConfiguration.touchSlop
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed || event.changes.count { it.pressed } > 1) break
                            val offset = change.position - down.position
                            if (!dragging) {
                                if (abs(offset.y) > slop && abs(offset.y) > abs(offset.x)) break
                                dragging = abs(offset.x) > slop
                            }
                            if (dragging) {
                                if (handle == AudioHandle.Seek) cursor = lane.frame(change.position.x)
                                else preview = handle.drag(clip, lane.delta(offset.x))
                                change.consume()
                            }
                            if (!change.pressed) {
                                val update = preview
                                val result = if (update != null) tracks.update(clip, update)
                                    else tracks.seek(cursor ?: lane.frame(down.position.x))
                                tracks.dispatch(state, result)
                                change.consume()
                                break
                            }
                        }
                    } finally {
                        // Recomposition, vertical scrolling or a cancelled pointer must never commit a partial edit.
                        preview = null
                        cursor = null
                    }
                }
            },
        ) {
            if (size.width > 0f) {
                val lane = AudioLane(first, window.count, size.width)
                drawAudioBar(lane, display, waveform, tone)
                val head = lane.center(cursor ?: tracks.time)
                if (head in 0f..size.width) {
                    drawLine(colors.accent, Offset(head, 0f), Offset(head, size.height), 1.5.dp.toPx())
                }
            }
        }
    }
}

/** Work is proportional to visible pixels, even for long, heavily trimmed recordings. */
private fun DrawScope.drawAudioBar(lane: AudioLane, clip: AudioClip, peaks: List<Float>, tone: Color) {
    val left = lane.x(clip.startFrame)
    val right = lane.x(clip.startFrame + clip.durationFrames)
    val start = maxOf(0f, left)
    val end = minOf(size.width, right)
    if (start >= end) return
    val middle = size.height / 2f
    val tick = 2.dp.toPx()
    drawRect(tone.copy(.15f), Offset(start, tick), Size(end - start, size.height - tick * 2))
    drawLine(tone.copy(.55f), Offset(start, middle), Offset(end, middle), 1.dp.toPx())
    if (peaks.isNotEmpty() && !clip.muted && clip.volume > 0f) {
        var x = start
        val step = 3.dp.toPx().coerceAtLeast(1f)
        val height = middle * .75f * clip.volume
        while (x < end) {
            val h = lane.amplitude(clip, x, peaks) * height
            if (h > 0f) drawLine(tone, Offset(x, middle - h), Offset(x, middle + h), tick)
            x += step
        }
    }
    fun grip(x: Float) {
        drawLine(tone, Offset(x, middle * .35f), Offset(x, middle * 1.65f), 3.dp.toPx())
    }
    if (left >= 0f) grip(left + tick)
    if (right <= size.width) grip(right - tick)
}
