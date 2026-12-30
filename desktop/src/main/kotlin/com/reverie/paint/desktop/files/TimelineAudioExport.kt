// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.validAudio
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationPlaybackMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal val timelineAudioExportExtensions = listOf("mov", "wav")

/**
 * Playback can skip an unavailable voice. An audio export must account for every unmuted source.
 * Count only the distinct inputs actually needed by this job, independently of the preview cache.
 */
internal fun RasterTimeline.exportMix(
    extension: String, mode: AnimationPlaybackMode, outputFps: Int, task: TimelineTask,
    cached: Map<RasterAudioSource, DecodedTimelineAudio>,
): TimelineAudioMix? {
    if (extension.lowercase() !in timelineAudioExportExtensions) return null
    if (outputFps !in 1..240) fail(FileError.LIMIT)
    valid(audio.validAudio())
    val inputs = mutableMapOf<RasterAudioSource, DecodedTimelineAudio>()
    var remaining = MAX_DECODED_AUDIO_BYTES
    for ((clip, source) in audio) {
        task.checkActive()
        if (clip.muted || clip.volume <= 0f || source in inputs) continue
        val pcm = cached[source] ?: decodeTimelineAudio(source, remaining, task::checkActive)
        valid(pcm.frames > 0 && pcm.samples.size % 2 == 0)
        if (pcm.sizeBytes > minOf(remaining, MAX_DECODED_AUDIO_SOURCE_BYTES)) fail(FileError.LIMIT)
        remaining -= pcm.sizeBytes
        inputs[source] = pcm
    }
    val mix = TimelineAudioMix(audio, inputs, fps, outputFps, playbackTimes(), mode, repeat = false)
    supported(mix.hasAudio)
    return mix
}

/** Mov and WAV use identical sample intervals. Round absolute boundaries once, never each frame's duration. */
internal class TimelineSoundtrack(
    private val mix: TimelineAudioMix, private val exposures: Int, fps: Int, limit: Long,
) {
    private val samples: ShortArray
    private val dataSize: Long

    init {
        supported(mix.hasAudio)
        if (exposures !in 1..2 * AnimationCycleModel.MAX_EXPOSURES || fps !in 1..240) fail(FileError.LIMIT)
        val frames = mix.sampleFrames(exposures)
        if (frames != (exposures.toLong() * TIMELINE_AUDIO_RATE + fps - 1) / fps) fail(FileError.CHANGED)
        dataSize = frames * 4
        if (dataSize + 44 > minOf(limit, MAX_SEQUENCE_BYTES)) fail(FileError.LIMIT)
        samples = ShortArray(2 * mix.sampleFrames(1).toInt())
    }

    /** The QuickTime muxer may retain a packet until its complete interleaving chunk is written. */
    fun packet(index: Int): ByteBuffer {
        val first = mix.sampleFrames(index)
        val count = (mix.sampleFrames(index + 1) - first).toInt()
        mix.mixInto(first, samples, count)
        val packet = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        packet.asShortBuffer().put(samples, 0, count * 2)
        return packet
    }

    fun writeWave(channel: FrameChannel, progress: (Int, Int) -> Unit) {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".encodeToByteArray()).putInt((dataSize + 36).toInt()).put("WAVE".encodeToByteArray())
        header.put("fmt ".encodeToByteArray()).putInt(16).putShort(1).putShort(2)
        header.putInt(TIMELINE_AUDIO_RATE).putInt(TIMELINE_AUDIO_RATE * 4).putShort(4).putShort(16)
        header.put("data".encodeToByteArray()).putInt(dataSize.toInt())
        header.flip()
        channel.write(header)
        repeat(exposures) { index ->
            channel.write(packet(index))
            progress(index + 1, exposures)
        }
    }
}
