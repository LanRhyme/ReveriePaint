// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.MAX_AUDIO_BYTES
import com.reverie.paint.document.MAX_AUDIO_CLIPS
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.validAudio
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationAudioClips.MAX_TIMELINE_FRAMES
import com.reverie.paint.model.AudioClip
import kotlin.math.abs
import kotlin.math.roundToInt

/** Retain the same sources. Nothing here decodes media, edits an asset key or copies a byte array. */
internal class TimelineAudioTracks(private val tools: TimelineTools) {
    private val timeline = tools.timeline
    private val assets = timeline?.audio.orEmpty()
    val clips = assets.map(RasterAudioClip::clip)
    val time = timeline?.current ?: 0
    val hasRoom = timeline != null && assets.size < MAX_AUDIO_CLIPS && assets.sumOf { it.source.size } < MAX_AUDIO_BYTES

    fun current(state: StudioState) = timeline != null && state.animation.timeline === timeline &&
        state.document === tools.document

    fun chooseFile(state: StudioState): Boolean {
        val choose = state.animation.onImportAudio ?: return false
        if (!hasRoom || !current(state) || !state.timelineReady()) return false
        choose()
        return true
    }

    fun seek(time: Int): TimelineEdit.Seek? = time.takeIf { it in 0..MAX_TIMELINE_TIME }?.let { TimelineEdit.Seek(it) }

    fun mute(clip: AudioClip) = TimelineEdit.Audio(AnimationAudioClips.withMuted(clips, clip.name, !clip.muted))

    fun remove(clip: AudioClip) = TimelineEdit.Audio(AnimationAudioClips.without(clips, clip.name))

    fun update(before: AudioClip, after: AudioClip): TimelineEdit.Audio? {
        if (before == after || before !in clips || before.name != after.name ||
            before.sourceDurationFrames != after.sourceDurationFrames
        ) return null
        return TimelineEdit.Audio(clips.map { if (it == before) after else it })
    }

    /** Reject stale previews and any edit that would reorder, rename, add or replace a source. */
    fun dispatch(state: StudioState, edit: TimelineEdit?): Boolean {
        if (!current(state)) return false
        when (edit) {
            is TimelineEdit.Seek -> if (seek(edit.time) != edit) return false
            is TimelineEdit.Audio -> {
                if (edit.clips == clips || edit.clips.size > assets.size) return false
                var previous = -1
                val retained = edit.clips.map { clip ->
                    val index = assets.indexOfFirst { it.clip.name == clip.name }
                    if (index <= previous) return false
                    val asset = assets[index]
                    if (asset.clip.sourceDurationFrames != clip.sourceDurationFrames) return false
                    previous = index
                    asset.copy(clip = clip)
                }
                if (!retained.validAudio()) return false
            }
            else -> return false
        }
        return tools.dispatch(state, edit)
    }
}

/** Dialog fields are independent. Start is one-based, each trim is a count removed from the original. */
internal data class AudioClipDraft(
    val start: String,
    val left: String,
    val right: String,
    val muted: Boolean,
    val volume: Float,
) {
    constructor(clip: AudioClip) : this(
        (clip.startFrame + 1).toString(), clip.trimOffsetFrames.toString(),
        (clip.sourceDurationFrames - clip.trimOffsetFrames - clip.durationFrames).toString(), clip.muted, clip.volume,
    )

    fun resolve(clip: AudioClip): AudioClip? {
        val position = start.toIntOrNull()?.takeIf { it in 1..MAX_TIMELINE_FRAMES + 1 } ?: return null
        val head = left.toIntOrNull()?.takeIf { it in 0 until clip.sourceDurationFrames } ?: return null
        val tail = right.toIntOrNull()?.takeIf { it in 0 until clip.sourceDurationFrames - head } ?: return null
        if (!volume.isFinite() || volume !in 0f..1f) return null
        val duration = clip.sourceDurationFrames - head - tail
        val full = clip.copy(startFrame = 0, durationFrames = clip.sourceDurationFrames, trimOffsetFrames = 0)
        return with(AnimationAudioClips) {
            val trimmed = withTrimRight(withTrimLeft(listOf(full), clip.name, head), clip.name, duration)
            val placed = withStart(trimmed, clip.name, position - 1)
            withVolume(withMuted(placed, clip.name, muted), clip.name, volume).single()
        }
    }

    fun restore() = copy(left = "0", right = "0")
}

internal enum class AudioHandle {
    Seek, Move, Left, Right;

    fun drag(clip: AudioClip, delta: Int): AudioClip {
        val limit = MAX_TIMELINE_FRAMES
        val safe = delta.coerceIn(-limit, limit)
        val clips = listOf(clip)
        return when (this) {
            Seek -> clip
            Move -> AnimationAudioClips.withStart(clips, clip.name, clip.startFrame + safe).single()
            Left -> AnimationAudioClips.withTrimLeft(clips, clip.name, minOf(safe, limit - clip.startFrame)).single()
            Right -> AnimationAudioClips.withTrimRight(clips, clip.name, clip.durationFrames + safe).single()
        }
    }
}

/** Convert pointer and waveform positions using the same visible window as the drawing tracks. */
internal class AudioLane(val first: Int, private val count: Int, width: Float) {
    init {
        require(count > 0 && width.isFinite() && width > 0f)
    }

    private val unit = width / count
    private val end = first + count
    fun frame(x: Float) = first + (x / unit).toInt().coerceIn(0, count - 1)
    fun x(time: Int) = (time - first) * unit
    fun center(time: Int) = x(time) + unit / 2f
    fun delta(dx: Float) = (dx / unit).roundToInt()

    fun handle(clip: AudioClip, x: Float, reach: Float): AudioHandle {
        if (clip.startFrame >= end || clip.startFrame + clip.durationFrames <= first) return AudioHandle.Seek
        val left = this.x(clip.startFrame)
        val right = this.x(clip.startFrame + clip.durationFrames)
        // Narrow clips keep a central drag target, even when only one frame long.
        val edge = minOf(reach, (right - left) * .3f)
        return when {
            clip.startFrame in first until end && abs(x - left) <= edge -> AudioHandle.Left
            clip.startFrame + clip.durationFrames in (first + 1)..end && abs(x - right) <= edge -> AudioHandle.Right
            x in left..right -> AudioHandle.Move
            else -> AudioHandle.Seek
        }
    }

    fun amplitude(clip: AudioClip, x: Float, peaks: List<Float>): Float {
        if (peaks.isEmpty()) return 0f
        val offset = (first - clip.startFrame) + x.toDouble() / unit
        if (offset < 0.0 || offset >= clip.durationFrames) return 0f
        val source = (clip.trimOffsetFrames + offset) / clip.sourceDurationFrames
        val peak = peaks[(source * peaks.size).toInt().coerceIn(peaks.indices)]
        return if (peak.isFinite()) peak.coerceIn(0f, 1f) else 0f
    }
}
