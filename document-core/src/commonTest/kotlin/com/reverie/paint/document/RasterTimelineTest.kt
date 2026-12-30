// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.LayerPose
import kotlin.test.*

class RasterTimelineTest {
    private val early = RasterKeyframe(2, "early")
    private val late = RasterKeyframe(7, "late")
    private val track = RasterTrack(3, listOf(early, late), lastHold = 2)

    @Test fun emptyBeforeFirstKeyAndHoldUntilNextKeyOrEndOfPlayback() {
        assertNull(track.frameAt(1))
        assertEquals(early, track.frameAt(2))
        assertEquals(early, track.frameAt(6))
        assertEquals(late, track.frameAt(7))
        assertEquals(late, track.frameAt(27))
        assertFailsWith<IllegalArgumentException> { track.copy(frames = listOf(late, early)) }
        assertFailsWith<IllegalArgumentException> { track.copy(frames = listOf(early, early)) }
    }

    @Test fun rangeOpensMidHoldAndSimultaneousChangesCountOnce() {
        val second = RasterTrack(4, listOf(5, 7, 12).map { RasterKeyframe(it, "second-$it") })
        val timeline = RasterTimeline(24, 3, 7, 12, listOf(track, second))
        assertEquals(listOf(3, 5, 7), timeline.changeTimes())
        assertEquals(listOf(7), timeline.copy(first = 7).changeTimes())
        assertEquals(listOf(0, 2, 5, 7, 12), timeline.copy(first = 0, last = 12).changeTimes())
        assertFailsWith<IllegalArgumentException> { timeline.copy(tracks = listOf(track, track)) }
    }

    @Test fun residentKeysShareOneExposurePerTrackWithoutTakingLayerOrTransferSlots() {
        val side = 8192
        val area = side * side
        val limits = RasterLimits(side, area, 3, area * 8, 1024, maxTransferBytes = area * 35L)
        val tracks = listOf(
            RasterTrack(0, List(5) { RasterKeyframe(it + 1) }, lastHold = 30),
            RasterTrack(1, listOf(early, late)),
        )
        val timeline = RasterTimeline(24, 0, 40, 0, tracks)
        // Three active planes and five extra keys, even though neither track exposes a frame yet.
        assertTrue(limits.fitsDocument(side, side, 3, 3, timeline))
        assertFalse(limits.copy(maxTotalPixels = area * 8 - 1).fitsDocument(side, side, 3, 3, timeline))
        assertFalse(limits.fitsDocument(side, side, 3, 4, timeline))
        assertFalse(limits.fitsDocument(side, side, 4, 0, null))
        assertTrue(limits.fitsDocument(side / 2, side, 3, 4, timeline))
        assertFalse(limits.fitsDocument(0, side, 3, 0, timeline))
        assertFalse(limits.fitsDocument(Int.MAX_VALUE, Int.MAX_VALUE, 3, 0, timeline))
    }

    @Test fun motionDoesNotAllocateKeysAndAnEmptiedTrackCannotGrantExtraRoom() {
        val limits = RasterLimits(32, 1024, 2, 2048, 1024)
        val motion = mapOf(0 to listOf(LayerPose(frame = 0, px = 0f, py = 0f)))
        val timeline = RasterTimeline(24, 0, 12, 0, emptyList(), motion = motion)
        assertTrue(limits.fitsDocument(32, 32, 2, timeline = timeline))
        val frames = mutableListOf(early)
        val drawing = timeline.copy(tracks = listOf(RasterTrack(0, frames)))
        assertTrue(limits.fitsDocument(32, 32, 2, timeline = drawing))
        frames.clear()
        assertFalse(limits.fitsDocument(32, 32, 2, timeline = drawing))
    }
}
