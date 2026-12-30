// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioTimelineCycleTest {
    private val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(4), RasterKeyframe(9)))
    private val timeline = RasterTimeline(24, 3, 8, 3, listOf(track), customRange = true)
    private val document = StudioDocument(
        12, 12, listOf(StudioLayer(21, "Ink", true, false, 255)), 0, false, false, false,
    )

    @Test fun defaultRangeUsesTheSelectionIncludingGapsOrThePlaybackRange() {
        assertEquals(3..8, timeline.cycleRange(null))
        assertEquals(3..8, timeline.cycleRange(TimelineSelection(21, track, emptySet())))
        assertEquals(4..4, timeline.cycleRange(TimelineSelection(21, track, setOf(4))))
        assertEquals(0..9, timeline.cycleRange(TimelineSelection(21, track, setOf(9, 0))))
    }

    @Test fun editsKeepOffRangeCyclesAndNeverTrimNeighbours() {
        val before = AnimationCycle(0, 2, 2)
        val after = AnimationCycle(12, 19, 4)
        val source = timeline.copy(cycles = listOf(before, after))
        val plan = source.planCycle(3, 7, 3)
        assertEquals(listOf(before, AnimationCycle(3, 7, 3), after), plan.change?.cycles)
        assertEquals(16, plan.count)
        assertEquals(Res.string.timeline_cycle_overlap, source.planCycle(2, 3, 2).error)
        assertEquals(Res.string.timeline_cycle_overlap, source.planCycle(3, 12, 2, before).error)
        assertNull(source.planCycle(0, 2, 2, before).change)
        val moved = source.planCycle(20, 22, 5, before)
        assertEquals(listOf(after, AnimationCycle(20, 22, 5)), moved.change?.cycles)
        assertEquals(6, moved.count)
        assertNull(source.planCycle(0, 1, 3, AnimationCycle(0, 1, 4)).change)
        assertEquals(listOf(before, after), source.cycles)
    }

    @Test fun countOnlyTheIntersectionAndRejectOversizedEditsBeforeExpansion() {
        val small = timeline.planCycle(5, 1_000_000, 99)
        assertEquals(398, small.count)
        val far = timeline.copy(first = 1_000_000, last = 1_000_000)
        assertEquals(99, far.planCycle(0, 1_000_000, 99).count)
        val large = timeline.copy(first = 0, last = 4999)
        assertEquals(10_000, large.planCycle(0, 4999, 2).count)
        assertEquals(Res.string.timeline_cycle_limit, large.planCycle(0, 4999, 3).error)
        for (n in listOf(null, -1, 0, 1, 100, Int.MAX_VALUE)) assertNull(timeline.planCycle(0, 1, n).change)
        for (n in listOf(null, -1, 1_000_001, Int.MAX_VALUE)) assertNull(timeline.planCycle(n, n, 2).change)
        assertNull(timeline.planCycle(8, 7, 2).change)
        val full = timeline.copy(cycles = List(64) { AnimationCycle(it, it, 2) })
        assertEquals(Res.string.timeline_cycle_full, full.planCycle(64, 64, 2).error)
        assertNotNull(full.planCycle(64, 64, 2, full.cycles.first()).change)
    }

    @Test fun automaticRangeChecksCyclesEvenWhenTheyAreOutsideTheCurrentPlaybackRange() {
        val cycle = AnimationCycle(0, 4999, 2)
        val source = timeline.copy(cycles = listOf(cycle), current = 5000, customRange = false)
        assertTrue(source.fitsPlayback(0, 4999))
        assertFalse(source.fitsPlayback(0, 5000))
        assertTrue(source.fitsPlayback(5000, 14999))
        assertNull(TimelineTools(document, source).blank())
        assertNotNull(TimelineTools(document, source.copy(customRange = true)).blank())
        assertNull(TimelineTools(document, source).hold(4992))
        assertNotNull(TimelineTools(document, source).hold(4991))
    }

    @Test fun repeatingOneExposureEnablesPlaybackWithoutChangingPhysicalNavigation() {
        val source = timeline.copy(last = 3)
        val state = StudioState().apply {
            document = this@StudioTimelineCycleTest.document
            animation.timeline = source
            animation.onEdit = {}
        }
        assertFalse(state.available(Command.PlayPause))
        state.animation.timeline = source.copy(cycles = listOf(AnimationCycle(3, 3, 2)))
        assertTrue(state.available(Command.PlayPause))
        assertEquals(4, state.animation.destination(Command.NextFrame))
        assertEquals(2, state.animation.destination(Command.PreviousFrame))
        assertNull(state.animation.destination(Command.LastFrame))
        assertEquals("0.004", playbackSeconds(1, 240))
        assertEquals("0.083", playbackSeconds(2, 24))
        assertEquals("5", playbackSeconds(120, 24))
    }
}
