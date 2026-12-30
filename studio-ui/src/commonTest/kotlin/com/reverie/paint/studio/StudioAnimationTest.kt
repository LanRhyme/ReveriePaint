// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationPlaybackMode.*
import com.reverie.paint.studio.TimelineAction.*
import com.reverie.paint.studio.TimelineEdit.Key
import kotlin.test.*

class StudioAnimationTest {
    private val drawing = StudioLayer(41L, "Ink", true, false, 255)
    private val paper = StudioLayer(9L, "Paper", true, false, 255, isBackground = true)
    private val document = StudioDocument(8, 8, listOf(paper, drawing), 1, false, false, false)
    private val track = RasterTrack(
        1, listOf(RasterKeyframe(2, "a"), RasterKeyframe(3, "b", 1), RasterKeyframe(7, "c")), lastHold = 4,
    )
    private val timeline = RasterTimeline(24, 2, 10, 5, listOf(track))

    @Test fun conversionKeepsStableLayerIdentityAndRequiresAPaintTarget() {
        assertEquals(Key(41, Enable, 0), TimelineTools(document, null).enable())
        assertNull(TimelineTools(document, timeline).enable())
        assertNull(TimelineTools(document.copy(active = -1), null).enable())
        val selectedMask = LayerNode(maskEnabled = true, maskSelected = true)
        val invalid = listOf(
            paper, drawing.copy(visible = false), drawing.copy(locked = true), drawing.copy(node = selectedMask),
        ) + LayerKind.entries.filter { it != LayerKind.Paint }.map { drawing.copy(node = LayerNode(it)) }
        for (layer in invalid) {
            val tools = TimelineTools(document.copy(layers = listOf(paper, layer)), null)
            assertNull(tools.enable())
        }
        val child = drawing.copy(node = LayerNode(depth = 1))
        val folder = drawing.copy(id = 55, locked = true, node = LayerNode(LayerKind.Group))
        assertNull(TimelineTools(document.copy(layers = listOf(paper, child, folder)), null).enable())
    }

    @Test fun gapsAllowEditingTheHeldDrawingButNeverOverwriteKeys() {
        val tools = TimelineTools(document, timeline)
        assertEquals(Key(41, Blank, 5), tools.blank())
        assertEquals(Key(41, Duplicate, 5), tools.duplicate())
        assertEquals(Key(41, Remove, 3), tools.remove())
        assertEquals(Key(41, Tag, 3, 2), tools.tag(2))
        assertNull(tools.tag(1))
        assertNull(tools.tag(4))
        assertEquals(Key(41, Move, 3, 4), tools.transfer(4, copy = false))
        assertEquals(Key(41, Copy, 3, 6), tools.transfer(6, copy = true))
        for (t in listOf(null, -1, 2, 3, 7, MAX_TIMELINE_TIME + 1)) {
            assertNull(tools.transfer(t, copy = false))
            assertNull(tools.transfer(t, copy = true))
        }
        assertEquals(Key(41, Hold, 7, 5), tools.hold(5))
        assertNull(tools.hold(0))
        assertNull(tools.hold(4))
        assertNull(tools.hold(10_001))
    }

    @Test fun duplicateSkipsContiguousKeysAndCopiesTheVisibleDrawing() {
        val tools = TimelineTools(document, timeline.copy(current = 2))
        assertEquals(Key(41, Blank, 4), tools.blank())
        assertEquals(Key(41, Copy, 2, 4), tools.duplicate())
        val first = timeline.copy(tracks = listOf(RasterTrack(1, listOf(RasterKeyframe(2, "a")))))
        assertNull(TimelineTools(document, first).remove())
        val empty = TimelineTools(document, first.copy(current = 0))
        assertEquals(Key(41, Blank, 0), empty.blank())
        assertNull(empty.duplicate())
        assertNull(empty.transfer(0, copy = false))
        assertNull(empty.remove())
        assertNull(empty.tag(2))
    }

    @Test fun trackLimitsAndAutomaticBoundsRespectTheLastHold() {
        val second = RasterTrack(2, listOf(RasterKeyframe(1, "d"), RasterKeyframe(8, "e")), 6)
        val multi = timeline.copy(tracks = listOf(track, second))
        assertEquals(1..13, multi.automaticRange())
        val capped = multi.copy(current = 9_998)
        assertNull(TimelineTools(document, capped).blank())
        assertNull(TimelineTools(document, capped).hold(10_000))
        val custom = TimelineTools(document, capped.copy(customRange = true))
        assertEquals(Key(41, Blank, 9_998), custom.blank())
        assertEquals(Key(41, Hold, 7, 10_000), custom.hold(10_000))
        val many = RasterTrack(1, List(4096) { RasterKeyframe(it, "key") })
        val full = TimelineTools(document, timeline.copy(tracks = listOf(many)))
        assertNull(full.blank())
        assertNull(full.duplicate())
        assertNull(full.transfer(4096, copy = true))
        assertNotNull(full.transfer(4096, copy = false))
        assertNotNull(full.remove())
    }

    @Test fun inclusivePlaybackRangeChecksRateLengthAndExtremeTimes() {
        assertEquals(TimelineEdit.Settings(240, 1, 10000, true), timelineSettings(240, 1, 10000, true))
        assertNotNull(timelineSettings(1, 1_000_000, 1_000_000, true))
        for (fps in listOf(null, 0, 241)) assertNull(timelineSettings(fps, 0, 2, false))
        assertNull(timelineSettings(12, 0, 10000, true))
        assertNull(timelineSettings(12, 9, 8, true))
        assertNull(timelineSettings(12, -1, 2, false))
        assertNull(timelineSettings(12, 1_000_000, 1_000_001, true))
    }

    @Test fun keyboardNavigationUsesExposuresIndependentlyFromLayerAndFlipbookOptions() {
        val requests = mutableListOf<TimelineEdit>()
        val state = StudioState()
        state.document = document
        state.animation.timeline = timeline.copy(first = 4, last = 5, customRange = true)
        state.animation.onEdit = { requests += it }
        state.flipbook.mode = ONCE
        assertTrue(state.available(Command.PreviousFrame))
        assertTrue(state.available(Command.NextFrame))
        assertFalse(state.available(Command.LastFrame))
        assertFalse(state.available(Command.OnionSkin))
        assertFalse(state.available(Command.OnionSettings))
        assertEquals(6, state.animation.destination(Command.NextFrame))
        assertEquals(4, state.animation.destination(Command.FirstFrame))
        state.cyclePlaybackMode()
        assertEquals(PING_PONG, state.animation.mode)
        assertEquals(ONCE, state.flipbook.mode)
        val tools = TimelineTools(document, state.animation.timeline)
        assertTrue(tools.dispatch(state, tools.blank()))
        state.busy = true
        assertFalse(tools.dispatch(state, tools.blank()))
        state.busy = false
        state.animation.timeline = timeline.copy(current = 0)
        assertTrue(state.canDraw())
        state.animation.manualKeyframes = true
        assertFalse(state.canDraw())
        assertFalse(state.available(Command.PreviousFrame))
        assertFalse(tools.dispatch(state, tools.blank()))
        state.animation.timeline = timeline.copy(current = MAX_TIMELINE_TIME)
        assertFalse(state.available(Command.NextFrame))
        assertTrue(state.canDraw())
        assertEquals(listOf<TimelineEdit>(Key(41, Blank, 5)), requests)
        assertSame(document, state.document)
    }

    @Test fun gridPagesAndFollowsFarAwayFramesWithoutAllocatingTheWholeTimeline() {
        val window = TimelineWindow(12, 1)
        assertEquals(0, window.first)
        assertEquals(0f, window.drag(12f, 24f))
        repeat(2) { window.drag(-12f, 24f) }
        assertEquals(1, window.first)
        window.page(true)
        assertEquals(13, window.first)
        window.reveal(MAX_TIMELINE_TIME)
        assertEquals(MAX_TIMELINE_TIME, window.last)
        window.page(true)
        assertEquals(MAX_TIMELINE_TIME, window.last)
        window.reveal(0)
        assertEquals(0, window.first)
    }
}
