// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode.*
import kotlin.test.*

class StudioTimelinePlaybackTest {
    private val timeline = RasterTimeline(
        fps = 120, first = 7, last = 9, current = 8,
        tracks = listOf(RasterTrack(0, listOf(RasterKeyframe(6, "a.png"), RasterKeyframe(9, "b.png")))),
    )

    @Test fun opensPausedAtSavedTimeAndClampsToThePlaybackRange() {
        for ((saved, index) in listOf(0 to 0, 7 to 0, 8 to 1, 9 to 2, Int.MAX_VALUE to 2)) {
            val cursor = TimelinePlayback(timeline.copy(current = saved)).cursor
            assertEquals(3, cursor.count)
            assertEquals(index, cursor.position)
            assertFalse(cursor.playing)
        }
        val single = TimelinePlayback(timeline.copy(last = 7)).cursor
        single.toggle(LOOP)
        assertEquals(0, single.position)
        assertFalse(single.playing)
    }

    @Test fun pingPongCountsHeldExposuresAndDoesNotRepeatEndFrames() {
        val cursor = TimelinePlayback(timeline).cursor
        cursor.toggle(PING_PONG)
        repeat(2) {
            for (time in listOf(8, 9, 8, 7)) {
                assertEquals(time, timeline.first + cursor.position)
                cursor.advance(PING_PONG)
            }
        }
    }

    @Test fun highFrameRateAndModeBelongToThisPreviewOnly() {
        val options = TimelinePlayback(timeline).options
        assertEquals(120, options.fps)
        options.mode = ONCE
        options.setSpeed(0)
        assertEquals(1, options.fps)
        options.setSpeed(300)
        assertEquals(240, options.fps)
        val reopened = TimelinePlayback(timeline).options
        assertEquals(120, reopened.fps)
        assertEquals(LOOP, reopened.mode)
        val book = FlipbookOptions()
        assertEquals(12, book.fps)
        book.setSpeed(120)
        assertEquals(30, book.fps)
    }

    @Test fun cyclesSeekTheFirstMatchingPoseAndMapEveryPassToThePhysicalFrame() {
        val cycles = listOf(AnimationCycle(2, 8, 3), AnimationCycle(20, 22, 99))
        val expected = listOf(7, 8, 7, 8, 7, 8, 9)
        for ((saved, index) in listOf(0 to 0, 7 to 0, 8 to 1, 9 to 6, 99 to 6)) {
            val playback = TimelinePlayback(timeline.copy(current = saved, cycles = cycles))
            assertTrue(playback.repeated)
            assertFalse(playback.cursor.playing)
            assertEquals(index, playback.cursor.position)
            assertEquals(expected.size, playback.cursor.count)
            expected.forEachIndexed { position, time ->
                playback.cursor.jump(position)
                assertEquals(time, playback.time)
                assertEquals(time - 7, playback.frameIndex)
            }
        }
    }

    @Test fun pingPongReversesTheExpandedSequenceAndOnceStopsAtItsLastOccurrence() {
        val source = timeline.copy(current = 7, cycles = listOf(AnimationCycle(8, 9, 2)))
        val forward = listOf(7, 8, 9, 8, 9)
        val playback = TimelinePlayback(source)
        val cursor = playback.cursor
        cursor.toggle(PING_PONG)
        for (time in forward + listOf(8, 9, 8, 7)) {
            assertEquals(time, playback.time)
            cursor.advance(PING_PONG)
        }
        cursor.jump(0)
        cursor.toggle(ONCE)
        for (time in forward) {
            assertTrue(cursor.playing)
            assertEquals(time, playback.time)
            cursor.advance(ONCE)
        }
        assertFalse(cursor.playing)
        assertEquals(4, cursor.position)
        cursor.toggle(LOOP)
        cursor.advance(LOOP)
        assertEquals(7, playback.time)
    }
}
