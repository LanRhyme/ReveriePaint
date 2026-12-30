// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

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
}
