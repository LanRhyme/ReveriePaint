// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.AudioClip
import kotlin.test.*

class TimelineAudioMixTest {
    // Only opaque map keys and synthetic stereo impulses are needed. No decoder or audio device.
    private val source = RasterAudioSource(byteArrayOf(1))
    private val other = RasterAudioSource(byteArrayOf(2))
    private val clip = AudioClip("a.wav", 0, 10)
    private val span = TIMELINE_AUDIO_RATE / 100

    private fun pcm(vararg impulses: Pair<Int, Int>): DecodedTimelineAudio {
        val samples = ShortArray((impulses.maxOf { it.first } + 1) * 2)
        for ((frame, amplitude) in impulses) {
            samples[2 * frame] = amplitude.toShort()
            samples[2 * frame + 1] = (-amplitude).toShort()
        }
        return DecodedTimelineAudio(samples, emptyList())
    }

    private fun mix(
        pcm: DecodedTimelineAudio,
        track: AudioClip = clip,
        times: IntArray = intArrayOf(0, 1, 2, 3),
        mode: AnimationPlaybackMode = AnimationPlaybackMode.ONCE,
        start: Int = 0, direction: Int = 1, fps: Int = 100, speed: Int = fps,
        repeat: Boolean = mode != AnimationPlaybackMode.ONCE,
    ) = TimelineAudioMix(
        listOf(RasterAudioClip(track, source)), mapOf(source to pcm), fps, speed, times, mode, start, direction, repeat,
    )

    private fun TimelineAudioMix.read(position: Long, count: Int = 1): ShortArray =
        ShortArray(count * 2) { 1 }.also { mixInto(position, it) }

    private fun TimelineAudioMix.checkPulse(at: Long, expected: Int) {
        assertContentEquals(shortArrayOf(expected.toShort(), (-expected).toShort()), read(at), "sample $at")
    }

    @Test fun customRangeShiftAndBothTrimsRespectExclusiveEndAndVolume() {
        val samples = pcm(0 to 2000, span to 4000, 2 * span to 7000, 3 * span - 1 to 8000, 3 * span to 9000)
        val trimmed = AudioClip("a.wav", 6, 2, 4, 1, volume = 0.5f)
        val mix = mix(samples, trimmed, intArrayOf(5, 6, 7, 8))
        assertTrue(mix.hasAudio)
        mix.checkPulse(0, 0)
        mix.checkPulse(span - 1L, 0)
        mix.checkPulse(span.toLong(), 1999)
        mix.checkPulse(2L * span, 3499)
        mix.checkPulse(3L * span - 1, 3999)
        mix.checkPulse(3L * span, 0)
        assertContentEquals(ShortArray(8), mix.read(4L * span, 4))
    }

    @Test fun speedConvertsBothPlacementAndSourceTimeWithoutReadingBeyondTrim() {
        val samples = pcm(
            span to 1000, span + 1 to 4000, span + 3 to 16000, 2 * span - 1 to 6000, 2 * span to 20000,
        )
        val trimmed = AudioClip("a.wav", 1, 1, 3, 1)
        val fast = mix(samples, trimmed, speed = 200)
        fast.checkPulse(220, 0)
        fast.checkPulse(221, 3999)
        fast.checkPulse(222, 15999)
        fast.checkPulse(441, 0)
        val slow = mix(samples, trimmed, speed = 50)
        slow.checkPulse(881, 0)
        slow.checkPulse(882, 999)
        slow.checkPulse(883, 2499)
        slow.checkPulse(1763, 5999)
        slow.checkPulse(1764, 0)
        val tail = mix(pcm(0 to 1000), speed = 50)
        tail.checkPulse(1, 999)
        tail.checkPulse(2, 0)
    }

    @Test fun overlappingStereoVoicesAreSummedBeforeAndroidSoftLimiting() {
        val positive = DecodedTimelineAudio(shortArrayOf(30000, -30000, 20000, 5000, 15000, 0), emptyList())
        val negative = DecodedTimelineAudio(shortArrayOf(0, 0, -30000, 0, 0, -32767), emptyList())
        val audio = listOf(
            RasterAudioClip(clip, source),
            RasterAudioClip(clip.copy(name = "b.wav"), RasterAudioSource(source.copyBytes())),
            RasterAudioClip(clip.copy(name = "c.wav"), other),
            RasterAudioClip(clip.copy(name = "d.wav", muted = true), other),
            RasterAudioClip(clip.copy(name = "e.wav", volume = 0f), source),
        )
        val mix = TimelineAudioMix(
            audio, mapOf(source to positive, other to negative), 24, 24, intArrayOf(0), AnimationPlaybackMode.ONCE,
        )
        assertContentEquals(shortArrayOf(32767, -32767, 9999, 9999, 29995, -31985, 0, 0), mix.read(0, 4))
    }

    @Test fun silentMissingOutOfRangeAndExhaustedClipsClearOnlyTheRequestedPairs() {
        val samples = pcm(0 to 7000)
        val muted = listOf(
            RasterAudioClip(clip.copy(muted = true), source),
            RasterAudioClip(clip.copy(volume = 0f), source),
            RasterAudioClip(clip, other),
            RasterAudioClip(clip.copy(startFrame = 5), source),
            RasterAudioClip(clip.copy(durationFrames = 1, trimOffsetFrames = 9), source),
        )
        val silent = TimelineAudioMix(
            muted, mapOf(source to samples), 100, 100, intArrayOf(0, 1, 2), AnimationPlaybackMode.LOOP,
        )
        assertFalse(silent.hasAudio)
        val buffer = ShortArray(10) { 9 }
        silent.mixInto(123, buffer, frames = 3, offset = 1)
        assertContentEquals(shortArrayOf(9, 9, 0, 0, 0, 0, 0, 0, 9, 9), buffer)
        assertFalse(mix(samples, start = 2).hasAudio)
        val later = mix(samples, start = 2, mode = AnimationPlaybackMode.LOOP)
        assertTrue(later.hasAudio)
        later.checkPulse(2L * span, 6999)
    }

    @Test fun drawingCyclesAdvanceTheClockContinuouslyButSeekingReanchorsIt() {
        val samples = pcm(0 to 13000, span to 11000, 2 * span to 9000, 3 * span to 7000, 4 * span to 5000)
        val times = intArrayOf(5, 6, 5, 6, 7)
        val track = clip.copy(startFrame = 5)
        val continuous = mix(samples, track, times, AnimationPlaybackMode.LOOP)
        val seek = mix(samples, track, times, AnimationPlaybackMode.LOOP, start = 2)
        times.fill(42)
        for ((i, sample) in listOf(12999, 10999, 8999, 6999, 4999, 12999).withIndex()) {
            continuous.checkPulse(i.toLong() * span, sample)
        }
        for ((i, sample) in listOf(12999, 10999, 8999, 12999, 10999).withIndex()) {
            seek.checkPulse(i.toLong() * span, sample)
        }
    }

    @Test fun everyStartAndDirectionFollowTheSharedPlaybackCursorIncludingSilentReturns() {
        val samples = pcm(0 to 1000, span to 2000, 2 * span to 3000, 3 * span to 4000)
        for (times in listOf(intArrayOf(0, 1), intArrayOf(0, 1, 2, 3), intArrayOf(0, 0, 1, 2))) {
            for (start in times.indices) for (direction in listOf(1, -1)) {
                val mode = AnimationPlaybackMode.PING_PONG
                val mix = mix(samples, times = times, mode = mode, start = start, direction = direction)
                var index = start
                var dir = direction
                var clock = times[index]
                repeat(times.size * 4) { i ->
                    mix.checkPulse(i.toLong() * span, if (dir < 0) 0 else (clock + 1) * 1000 - 1)
                    val step = AnimationPlaybackModel.stepPlaybackFrame(index, 0, times.lastIndex, mode, dir)
                    index = step.nextFrame
                    dir = step.nextDirection
                    clock = if (step.wrapped) times[index] else clock + 1
                }
            }
        }
    }

    @Test fun paddedOneFrameMp4RepeatsWithoutRoundingEveryLoopOrOverflowingOnFarSeeks() {
        val samples = pcm(0 to 8000, 1 to 4000)
        val once = mix(samples, times = intArrayOf(0), fps = 24)
        val padded = mix(samples, times = intArrayOf(0), fps = 24, repeat = true)
        val count = AnimationExportModel.expandFramesForMp4MinDuration(listOf(0), 24).size
        assertEquals(1838L, padded.sampleFrames(1))
        assertEquals(44100L, padded.sampleFrames(count))
        once.checkPulse(1838, 0)
        padded.checkPulse(1838, 5999)
        padded.checkPulse(3675, 7999)
        val far = Long.MAX_VALUE - Long.MAX_VALUE % 3675L
        padded.checkPulse(far, 7999)
        padded.checkPulse(far + 1, 3999)
        assertEquals(44100L * Int.MAX_VALUE, mix(samples, fps = 1).sampleFrames(Int.MAX_VALUE))
    }

    @Test fun outOfOrderBlocksMatchOnePassAcrossFractionalTurnaroundsAndPreserveBothBuffers() {
        val samples = pcm(0 to 1000, 1 to 3000, 1838 to 2000, 3675 to 6000, 5512 to 11000)
        val original = samples.samples.copyOf()
        val mix = mix(samples, mode = AnimationPlaybackMode.PING_PONG, start = 2, fps = 24, speed = 23)
        val count = mix.sampleFrames(18).toInt()
        val expected = mix.read(0, count)
        assertTrue(expected.any { it != 0.toShort() })
        val buffer = ShortArray(expected.size + 4) { 42 }
        for (index in (0 until count step 509).reversed()) {
            mix.mixInto(index.toLong(), buffer, frames = minOf(509, count - index), offset = 1 + index)
        }
        assertContentEquals(shortArrayOf(42, 42) + expected + shortArrayOf(42, 42), buffer)
        assertContentEquals(expected, mix.read(0, count))
        assertContentEquals(original, samples.samples)
    }

    @Test fun rejectedCoordinatesDoNotWriteAndExtremeTrimsCannotWrapToTheStart() {
        val samples = pcm(0 to 4000)
        val mix = mix(samples)
        val target = shortArrayOf(9, 9)
        assertFailsWith<IllegalArgumentException> { mix.mixInto(-1, target) }
        assertFailsWith<IllegalArgumentException> { mix.mixInto(0, target, Int.MAX_VALUE, Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { mix.mixInto(0, target, 1, 1) }
        assertFailsWith<IllegalArgumentException> { mix.mixInto(0, samples.samples) }
        mix.mixInto(0, target, 0, 1)
        assertContentEquals(shortArrayOf(9, 9), target)
        assertFailsWith<IllegalArgumentException> { mix.sampleFrames(-1) }
        assertFailsWith<IllegalArgumentException> { mix(samples, times = intArrayOf()) }
        assertFailsWith<IllegalArgumentException> { mix(samples, start = 4) }
        assertFailsWith<IllegalArgumentException> { mix(samples, speed = 0) }
        assertFailsWith<IllegalArgumentException> { mix(samples, fps = 241) }
        val max = AnimationAudioClips.MAX_TIMELINE_FRAMES
        val end = AnimationCycleModel.MAX_TIME
        assertFalse(mix(samples, AudioClip("a.wav", end, 1, max, max - 1), intArrayOf(end)).hasAudio)
    }
}
