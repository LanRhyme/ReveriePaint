// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.MAX_AUDIO_CLIPS
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationPlaybackMode
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.tanh

/**
 * Stateless 44.1 kHz stereo mix for both playback and export. Supply one forward pass of
 * RasterTimeline.playbackTimes(), before mirroring or MP4 minimum-duration repeats. A seek or speed
 * change starts a new mix at the cursor's exposure index and direction. Decoded samples stay read-only.
 *
 * Like Android, let audio run continuously across local drawing cycles. The source clock is anchored
 * to the displayed time on a seek and resynchronised only on a whole-sequence wrap. One exposure is
 * exactly RATE ticks, one output PCM frame advances outputFps ticks and a source PCM frame spans
 * timelineFps ticks. Keeping the remainder across wraps avoids drift at e.g. 24 fps.
 */
internal class TimelineAudioMix(
    audio: List<RasterAudioClip>,
    decoded: Map<RasterAudioSource, DecodedTimelineAudio>,
    private val timelineFps: Int,
    private val outputFps: Int,
    exposures: IntArray,
    mode: AnimationPlaybackMode,
    startIndex: Int = 0,
    direction: Int = 1,
    repeat: Boolean = mode != AnimationPlaybackMode.ONCE,
) {
    /** An audible forward run followed by a silent return, measured in ticks. */
    private class Pass(start: Int, forward: Int, backward: Int) {
        val origin = start * RATE
        val audible = forward * RATE
        val length = (forward + backward) * RATE

        fun overlaps(start: Long, end: Long): Boolean =
            audible > 0 && start < origin + audible && end > origin
    }

    private class Voice(
        val pcm: ShortArray, val gain: Float, val start: Long, val end: Long, val trim: Long,
    )

    private val first: Pass
    private val loop: Pass?
    private val voices: Array<Voice>
    val hasAudio: Boolean get() = voices.isNotEmpty()

    init {
        require(timelineFps in 1..240 && outputFps in 1..240)
        require(exposures.size in 1..AnimationCycleModel.MAX_EXPOSURES)
        require(exposures.all { it in 0..AnimationCycleModel.MAX_TIME })
        require(startIndex in exposures.indices && (direction == 1 || direction == -1))
        require(audio.size <= MAX_AUDIO_CLIPS)

        // stepPlaybackFrame reaches index zero while still in reverse. The next forward run starts
        // at index one, without ever playing a turnaround twice. A one-frame MP4 can still be padded.
        val pingPong = mode == AnimationPlaybackMode.PING_PONG && exposures.size > 1
        val restart = if (pingPong) 1 else 0
        val backward = if (pingPong) exposures.lastIndex else 0
        first = if (pingPong && direction < 0) {
            Pass(exposures[startIndex], 0, startIndex + 1)
        } else {
            Pass(exposures[startIndex], exposures.size - startIndex, backward)
        }
        loop = if (repeat) Pass(exposures[restart], exposures.size - restart, backward) else null

        voices = audio.mapNotNull { (clip, source) ->
            if (clip.muted || clip.volume <= 0f) return@mapNotNull null
            val pcm = decoded[source] ?: return@mapNotNull null
            require(clip.volume in 0f..1f && clip.startFrame >= 0 && clip.trimOffsetFrames >= 0)
            require(pcm.samples.size % 2 == 0)
            val start = clip.startFrame * RATE
            val trim = clip.trimOffsetFrames * RATE
            val available = minOf(clip.sourceDurationFrames * RATE, pcm.frames.toLong() * timelineFps) - trim
            val duration = minOf(clip.durationFrames * RATE, available)
            val end = start + duration
            if (duration <= 0 || (!first.overlaps(start, end) && loop?.overlaps(start, end) != true)) {
                return@mapNotNull null
            }
            Voice(pcm.samples, clip.volume / 32768f, start, end, trim)
        }.toTypedArray()
    }

    /** Number of PCM stereo frames needed for the entire encoded exposure count. Round only once. */
    fun sampleFrames(exposureCount: Int): Long {
        require(exposureCount >= 0)
        return (exposureCount * RATE + outputFps - 1) / outputFps
    }

    /**
     * [position] is elapsed PCM stereo frames since the start of this mix. [frames] and [offset] also
     * count stereo pairs. Overwrite exactly the requested range, padding gaps and the end with silence.
     * Blocks may be fetched in any order and need no state or intermediate buffers.
     */
    fun mixInto(position: Long, target: ShortArray, frames: Int = target.size / 2, offset: Int = 0) {
        require(position >= 0 && offset in 0..target.size / 2 && frames in 0..(target.size / 2 - offset))
        require(voices.none { it.pcm === target })
        var out = offset * 2
        val limit = out + frames * 2
        if (!hasAudio) return target.fill(0, out, limit)

        var pass = first
        var tick: Long
        if (position <= (first.length - 1) / outputFps) {
            tick = position * outputFps
        } else {
            pass = loop ?: return target.fill(0, out, limit)
            // Reduce before multiplying so even a far seek cannot overflow a Long.
            tick = (position % pass.length * outputFps + pass.length - first.length % pass.length) % pass.length
        }
        while (out < limit) {
            if (tick >= pass.length) {
                tick -= pass.length
                pass = loop ?: return target.fill(0, out, limit)
            }
            if (tick < pass.audible) {
                mixSample(pass.origin + tick, target, out)
            } else {
                target[out] = 0
                target[out + 1] = 0
            }
            out += 2
            tick += outputFps
        }
    }

    private fun mixSample(time: Long, target: ShortArray, out: Int) {
        var left = 0f
        var right = 0f
        for (voice in voices) {
            if (time < voice.start || time >= voice.end) continue
            val source = time - voice.start + voice.trim
            val index = source / timelineFps
            val a = index.toInt() * 2
            val pcm = voice.pcm
            val fraction = (source - index * timelineFps).toFloat() / timelineFps
            // Never interpolate from a trimmed-away sample or past the actual decoded tail.
            if (fraction == 0f || (index + 1) * timelineFps >= voice.end - voice.start + voice.trim) {
                left += pcm[a] * voice.gain
                right += pcm[a + 1] * voice.gain
            } else {
                left += (pcm[a] + (pcm[a + 2] - pcm[a]) * fraction) * voice.gain
                right += (pcm[a + 1] + (pcm[a + 3] - pcm[a + 1]) * fraction) * voice.gain
            }
        }
        target[out] = softClamp(left)
        target[out + 1] = softClamp(right)
    }

    /** Match Android Mp4AudioMuxer.softClampToShort after summing every active voice. */
    private fun softClamp(sample: Float): Short {
        val magnitude = abs(sample)
        val limited = if (magnitude <= 0.9f) sample else {
            val excess = (magnitude - 0.9f) / 0.1f
            sign(sample) * (0.9f + 0.1f * tanh(excess.toDouble()).toFloat())
        }
        return (limited * 32767f).toInt().toShort()
    }

    private companion object {
        const val RATE = 1L * TIMELINE_AUDIO_RATE
    }
}
