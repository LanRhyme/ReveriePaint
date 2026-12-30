// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.MAX_AUDIO_SOURCE_BYTES
import com.reverie.paint.document.RasterAudioSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal const val TIMELINE_AUDIO_RATE = 44_100
internal const val MAX_DECODED_AUDIO_BYTES = 128 * 1024 * 1024
internal const val MAX_DECODED_AUDIO_SOURCE_BYTES = 64 * 1024 * 1024
internal val timelineAudioExtensions = listOf(
    "wav", "wave", "mp3", "aif", "aiff", "aifc", "au", "snd", "aac", "adts", "m4a",
)

/** Interleaved signed 16-bit stereo at [TIMELINE_AUDIO_RATE]. The original asset remains in the project. */
internal class DecodedTimelineAudio(
    val samples: ShortArray, val waveform: List<Float>,
    private val sourceFrames: Int = samples.size / 2, private val sourceRate: Int = TIMELINE_AUDIO_RATE,
) {
    val frames: Int get() = samples.size / 2
    val sizeBytes: Int get() = samples.size * 2

    /** Round exactly once. A fractional output sample at the end must not add a whole animation frame. */
    fun durationFrames(fps: Int): Int {
        require(fps in 1..240)
        return ((sourceFrames.toLong() * fps + sourceRate - 1) / sourceRate).toInt()
    }
}

/** Supply the remaining shared PCM budget after accounting for any other tracks in use. */
internal fun decodeTimelineAudio(
    source: RasterAudioSource, maxBytes: Int = MAX_DECODED_AUDIO_BYTES, checkActive: () -> Unit = {},
): DecodedTimelineAudio = fileIO(FileError.DAMAGED) {
    checkActive()
    val limit = minOf(maxBytes, MAX_DECODED_AUDIO_SOURCE_BYTES)
    if (source.size > MAX_AUDIO_SOURCE_BYTES || limit < 4) fail(FileError.LIMIT)
    val data = source.copyBytes()
    valid(data.size >= 4)
    val header = ByteBuffer.wrap(data)
    val compressed = header.getInt(0) ushr 8 == 0x494433 || header.getInt(0) ushr 21 == 0x7ff ||
        data.size >= 8 && header.getInt(4) == 0x66747970
    val pcm = if (compressed) decodeCompressed(data, limit, checkActive) else decodePcmFile(data, limit, checkActive)
    pcm.finish()
}

private fun decodeCompressed(data: ByteArray, limit: Int, checkActive: () -> Unit): TimelinePcmBuffer =
    TimelineCodec.AUDIO.decode(intArrayOf(data.size, limit), checkActive) { pipe ->
        pipe.send(data)
        val frames = pipe.number()
        val rate = pipe.number()
        val channels = pipe.number()
        valid(frames > 0 && rate in 8000..96000 && channels in 1..2)
        val pcm = TimelinePcmBuffer(frames, rate, limit, checkActive)
        val bytes = ByteArray(32 * 1024)
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var remaining = frames
        while (remaining > 0) {
            val count = pipe.number()
            valid(count in 1..minOf(remaining, shorts.capacity() / channels))
            pipe.read { readFully(bytes, 0, count * channels * 2) }
            shorts.rewind()
            repeat(count) {
                val left = shorts.get().toInt()
                pcm.sample(left, if (channels == 2) shorts.get().toInt() else left)
            }
            remaining -= count
        }
        pcm
    }

/**
 * Keep only the final PCM allocation. Integer positions cross packet boundaries without drift.
 * Interpolate slower sources. For faster ones, average the overlap with each destination interval
 * so a short transient between output samples is still audible.
 */
internal class TimelinePcmBuffer(
    private val frames: Int, private val rate: Int, limit: Int, private val checkActive: () -> Unit,
) {
    private val output: ShortArray
    private var inputFrames = 0
    private var offset = 0
    private var next = 0L
    private var previousLeft = 0
    private var previousRight = 0
    private var weight = 0
    private var sumLeft = 0L
    private var sumRight = 0L

    init {
        valid(frames > 0 && rate in 4000..192000)
        val count = (frames.toLong() * TIMELINE_AUDIO_RATE + rate - 1) / rate
        if (count * 4 > limit || count * 4 > Runtime.getRuntime().maxMemory() / 3) fail(FileError.LIMIT)
        checkActive()
        output = ShortArray(count.toInt() * 2)
    }

    fun sample(left: Int, right: Int) {
        if (inputFrames and 8191 == 0) checkActive()
        when {
            rate == TIMELINE_AUDIO_RATE -> write(left, right)
            rate < TIMELINE_AUDIO_RATE -> interpolate(left, right)
            else -> average(left, right)
        }
        inputFrames++
    }

    private fun interpolate(left: Int, right: Int) {
        val now = inputFrames.toLong() * TIMELINE_AUDIO_RATE
        while (next <= now) {
            val earlier = now - next
            val later = TIMELINE_AUDIO_RATE - earlier
            write(
                ((previousLeft * earlier + left * later) / TIMELINE_AUDIO_RATE).toInt(),
                ((previousRight * earlier + right * later) / TIMELINE_AUDIO_RATE).toInt(),
            )
            next += rate
        }
        previousLeft = left
        previousRight = right
    }

    private fun average(left: Int, right: Int) {
        val part = minOf(rate - weight, TIMELINE_AUDIO_RATE)
        sumLeft += left.toLong() * part
        sumRight += right.toLong() * part
        weight += part
        if (weight == rate) {
            write((sumLeft / weight).toInt(), (sumRight / weight).toInt())
            weight = TIMELINE_AUDIO_RATE - part
            sumLeft = left.toLong() * weight
            sumRight = right.toLong() * weight
        }
    }

    private fun write(left: Int, right: Int) {
        output[offset++] = left.toShort()
        output[offset++] = right.toShort()
    }

    fun finish(): DecodedTimelineAudio {
        valid(inputFrames == frames)
        if (weight > 0) write((sumLeft / weight).toInt(), (sumRight / weight).toInt())
        if (rate < TIMELINE_AUDIO_RATE) while (offset < output.size) write(previousLeft, previousRight)
        valid(offset == output.size)
        val peaks = IntArray(200)
        val count = output.size / 2L
        for (index in peaks.indices) {
            checkActive()
            val start = (count * index / peaks.size).toInt()
            val end = maxOf(start + 1, (count * (index + 1) / peaks.size).toInt())
            var peak = 0
            for (i in start * 2 until end * 2) peak = maxOf(peak, abs(output[i].toInt()))
            peaks[index] = peak
        }
        val full = maxOf(1, peaks.max()).toFloat()
        checkActive()
        return DecodedTimelineAudio(output, peaks.map { it / full }, frames, rate)
    }
}
