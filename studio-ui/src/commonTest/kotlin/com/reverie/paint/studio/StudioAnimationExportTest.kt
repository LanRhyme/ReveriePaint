// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationPlaybackMode.*
import com.reverie.paint.model.AudioClip
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioAnimationExportTest {
    private val track = RasterTrack(0, listOf(RasterKeyframe(2), RasterKeyframe(5)), lastHold = 3)
    private val voice = RasterAudioClip(AudioClip("test.wav", 5, 3), RasterAudioSource(byteArrayOf(1)))
    private val timeline = RasterTimeline(
        24, 3, 5, 4, listOf(track), customRange = true,
        cycles = listOf(AnimationCycle(3, 4, 3)), audio = listOf(voice),
    )

    @Test fun currentPlaybackAndEntireDrawingIncludeDifferentExposuresBeforeMirroring() {
        val draft = AnimationExportDraft(120, 80, 3, timeline, PING_PONG, 24)
        assertEquals(ExportRange.Playback, draft.range)
        assertEquals(3..5, draft.selection)
        val start = draft.plan()
        val request = assertNotNull(start.request)
        assertEquals("gif", request.format)
        assertNull(request.options.range)
        assertEquals(12, start.frames)
        assertEquals("0.5", start.seconds)
        draft.format = AnimationOutput.Mp4
        assertEquals(24, draft.plan().frames)
        draft.format = AnimationOutput.Mov
        assertEquals(12, draft.plan().frames)
        draft.range = ExportRange.All
        assertEquals(0..7, draft.selection)
        assertEquals(22, draft.plan().frames)
        assertEquals(0..7, draft.plan().request?.options?.range)
        draft.range = ExportRange.Custom
        draft.first = "8"
        draft.last = "12"
        assertEquals(7..11, draft.plan().request?.options?.range)
        assertEquals(8, draft.plan().frames)
        assertEquals(3, timeline.first)
        assertEquals(5, timeline.last)
    }

    @Test fun audioChoicesRequirePositiveGainAndAnOverlappingForwardInterval() {
        val draft = AnimationExportDraft(64, 64, 3, timeline, PING_PONG, 24)
        draft.format = AnimationOutput.Wav
        draft.range = ExportRange.Custom
        draft.first = "1"
        draft.last = "3"
        assertEquals(Res.string.anim_out_audio_range, draft.plan().error)
        // A drawing cycle repeats frame four three times, advancing the clock to the sixth frame.
        draft.first = "4"
        draft.last = "4"
        assertEquals("wav", draft.plan().request?.format)
        draft.format = AnimationOutput.Mov
        draft.first = "9"
        draft.last = "14"
        assertNull(draft.plan().request)
        for (clip in listOf(voice.clip.copy(muted = true), voice.clip.copy(volume = 0f))) {
            val silent = timeline.copy(audio = listOf(voice.copy(clip = clip)))
            assertFalse(AnimationExportDraft(64, 64, 3, silent, LOOP, 24).formats.any { it.audio })
        }
    }

    @Test fun flipbooksUseIndicesOfTheForwardLayersAndRejectUnrepresentableText() {
        val draft = AnimationExportDraft(48, 20, 4, null, PING_PONG, 10)
        assertEquals(listOf(ExportRange.All, ExportRange.Custom), draft.ranges)
        assertEquals(listOf("GIF", "MP4", "ZIP", "WebP"), draft.formats.map { it.format })
        draft.range = ExportRange.Custom
        draft.first = "2"
        draft.last = "4"
        assertEquals(4, draft.plan().frames)
        assertEquals(1..3, draft.plan().request?.options?.range)
        for (value in listOf("", "0", "1", "5", "9999999", "abc")) {
            draft.last = value
            assertEquals(Res.string.lapse_bad_range, draft.plan().error)
            assertNull(draft.plan().request)
        }
    }

    @Test fun hiddenOptionsDoNotLeakBetweenFormats() {
        val draft = AnimationExportDraft(240, 120, 3, timeline, LOOP, 60)
        draft.background = 0xff445566.toInt()
        draft.transparent = true
        draft.dither = true
        draft.lossless = false
        draft.quality = 41
        draft.repeats = "100"
        assertEquals(Res.string.anim_out_loop_range, draft.plan().error)
        draft.repeats = "7"
        val summary = draft.plan()
        assertEquals(4, summary.frames)
        assertEquals("0.12", summary.seconds)
        val gif = assertNotNull(summary.request).options
        assertEquals(7, gif.gifRepeatCount)
        assertTrue(gif.transparentBg && gif.gifDither)
        assertNull(gif.backgroundColor)
        draft.loop = false
        assertEquals(-1, draft.plan().request?.options?.gifRepeatCount)
        draft.format = AnimationOutput.Mp4
        val mp4 = assertNotNull(draft.plan().request).options
        assertFalse(mp4.transparentBg || mp4.gifDither)
        assertEquals(draft.background, mp4.backgroundColor)
        assertNull(mp4.gifRepeatCount)
        draft.format = AnimationOutput.Webp
        val webp = assertNotNull(draft.plan().request).options
        assertTrue(webp.transparentBg && !webp.webpLossless)
        assertEquals(41, webp.webpQuality)
        draft.format = AnimationOutput.Wav
        assertEquals(AnimationExportOptions(), draft.plan().request?.options)
    }

    @Test fun expandedFrameAndPixelBudgetsMatchEncodingWithoutAllocatingFrames() {
        val draft = AnimationExportDraft(3840, 2160, 3, timeline, LOOP, 12)
        draft.range = ExportRange.Custom
        draft.first = "1"
        draft.last = "10000"
        assertEquals(Res.string.timeline_cycle_limit, draft.plan().error)
        draft.last = "80"
        draft.format = AnimationOutput.Zip
        assertEquals(1920 to 1080, draft.dimensions)
        assertEquals(Res.string.anim_out_pixel_limit, draft.plan().error)
        draft.scale = 2
        assertEquals(960 to 540, draft.dimensions)
        assertEquals(84, draft.plan().frames)
        assertNotNull(draft.plan().request)
        draft.format = AnimationOutput.Wav
        draft.last = "9996"
        assertEquals(10000, draft.plan().frames)
        assertNotNull(draft.plan().request)
        assertFalse(AnimationExportOptions.fitsPixelBudget("mov", Int.MAX_VALUE, Int.MAX_VALUE, 20000))
        assertEquals(6, AnimationExportOptions.encodedFrameCount("mp4", 3, 5))
        assertEquals(3, AnimationExportOptions.encodedFrameCount("mov", 3, 5))
    }
}
