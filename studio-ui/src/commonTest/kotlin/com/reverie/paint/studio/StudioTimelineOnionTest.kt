// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.OnionDecayMode
import kotlin.test.*

class StudioTimelineOnionTest {
    private val drawing = StudioLayer(91, "Ink", true, false, 255)
    private val guide = StudioLayer(83, "Light", true, false, 255)
    private val paper = StudioLayer(73, "Paper", true, false, 255, isBackground = true)
    private val document = StudioDocument(16, 16, listOf(paper, drawing, guide), 1, false, false, false)
    private val inkTrack = RasterTrack(1, listOf(RasterKeyframe(2, "a"), RasterKeyframe(8, "b")))
    private val guideTrack = RasterTrack(2, listOf(RasterKeyframe(0, "c"), RasterKeyframe(11, "d")))
    private val timeline = RasterTimeline(24, 0, 11, 6, listOf(inkTrack, guideTrack))
    private val settings = OnionSettings(previous = 3, next = 2, opacity = 120, tint = 61)

    @Test fun offsetsCountFromEachTrackAndDecayFarthestFirst() {
        val plan = assertNotNull(settings.timelineProjection(timeline, document, enabled = true))
        assertEquals(1, plan.active)
        assertEquals(-6, plan.background)
        assertEquals(61, plan.tint)
        assertEquals(
            listOf(OnionFrame(-3, 40), OnionFrame(-2, 80), OnionFrame(2, 60), OnionFrame(-1, 120), OnionFrame(1, 120)),
            plan.ghosts,
        )
        val keys = settings.copy(keyframesOnly = true)
        assertEquals(plan.copy(background = -5), keys.timelineProjection(timeline, document, enabled = true))
        assertEquals(plan, settings.timelineProjection(timeline.copy(current = 2), document, enabled = true))
    }

    @Test fun bothSidesSupportTenStepsAllDecayModesAndEmptySettings() {
        val steady = settings.copy(previous = 10, next = 10, decay = OnionDecayMode.CONSTANT)
        val ghosts = assertNotNull(steady.timelineProjection(timeline, document, true)).ghosts
        assertEquals(20, ghosts.size)
        assertEquals((10 downTo 1).flatMap { listOf(-it, it) }, ghosts.map { it.layer })
        assertTrue(ghosts.all { it.opacity == 120 })
        val smooth = settings.copy(previous = 0, decay = OnionDecayMode.SMOOTH)
        val next = assertNotNull(smooth.timelineProjection(timeline, document, true)).ghosts
        assertEquals(listOf(OnionFrame(2, 74), OnionFrame(1, 120)), next)
        assertNull(settings.copy(previous = 0, next = 0).timelineProjection(timeline, document, true))
        assertNull(settings.copy(opacity = 0).timelineProjection(timeline, document, true))
        assertNull(settings.timelineProjection(timeline, document, enabled = false))
    }

    @Test fun pinsRemainIndependentOfTheActiveTrackAndRespectVisibleClones() {
        val pinned = timeline.copy(tracks = listOf(inkTrack, guideTrack.copy(onion = true)))
        val static = document.copy(active = 0)
        assertNull(settings.timelineProjection(timeline, static, true))
        assertEquals(-1, settings.timelineProjection(pinned, static, false)?.active)
        assertEquals(1, settings.timelineProjection(pinned, document, true)?.active)
        val clone = guide.copy(id = 12, node = LayerNode(LayerKind.Clone, argument = 2))
        val hidden = document.copy(layers = listOf(paper, drawing, guide.copy(visible = false), clone))
        assertEquals(-1, settings.timelineProjection(pinned, hidden, false)?.active)
        assertNull(settings.timelineProjection(pinned, document.copy(layers = listOf(paper, drawing, clone)), false))
        assertNull(settings.timelineProjection(pinned, document.copy(layers = emptyList(), active = -1), true))
        assertNull(settings.timelineProjection(pinned, document.copy(layers = listOf(paper, drawing)), false))
    }

    @Test fun perTrackPinEditsTargetTheStableLayerAndNeverTheCurrentDrawing() {
        assertEquals(7, TimelineAction.Onion.code)
        val tools = TimelineTools(document, timeline)
        assertEquals(TimelineEdit.Key(83, TimelineAction.Onion, 6, 1), tools.toggleOnion(2))
        assertNull(tools.toggleOnion(0))
        assertNull(tools.toggleOnion(-1))
        val pinned = timeline.copy(tracks = listOf(inkTrack, guideTrack.copy(onion = true)))
        assertEquals(TimelineEdit.Key(83, TimelineAction.Onion, 6, 0), TimelineTools(document, pinned).toggleOnion(2))
        val locked = document.copy(layers = listOf(paper, drawing, guide.copy(locked = true)))
        assertNull(TimelineTools(locked, timeline).toggleOnion(2))
        assertEquals(1, document.active)
        assertFalse(guideTrack.onion)
    }

    @Test fun settingsCommitThroughHostWithoutMutatingTheLayerFlipbook() {
        val state = StudioState()
        state.document = document
        val display = FrameDisplay(pin = true, onion = OnionSettings(previous = 5))
        state.flipbook.display = display
        state.animation.timeline = timeline
        state.animation.onEdit = { fail("Preview preferences must not edit the project") }
        val calls = mutableListOf<Pair<Boolean, OnionSettings>>()
        state.animation.onOnionChange = { enabled, pending -> calls += enabled to pending }
        assertFalse(state.available(Command.SaveTemplate))
        assertTrue(state.available(Command.OnionSettings))
        assertTrue(state.available(Command.OnionSkin))
        state.animation.applyOnion(settings)
        assertEquals(true to settings, calls.single())
        assertNull(state.animation.projection(document))
        state.animation.onionSkin = true
        state.animation.onionSettings = settings
        assertEquals(settings.timelineProjection(timeline, document, true), state.animation.projection(document))
        state.animation.toggleOnion()
        assertEquals(false to settings, calls.last())
        state.animation.timeline = null
        state.animation.toggleOnion()
        state.animation.applyOnion(OnionSettings())
        assertEquals(2, calls.size)
        assertNull(state.animation.projection(document))
        assertEquals(display, state.flipbook.display)
        assertTrue(state.available(Command.SaveTemplate))
    }

    @Test fun manualDrawingBlocksEmptyTimeOnlyOnTheAnimatedPaintTarget() {
        val state = StudioState()
        state.document = document
        state.animation.timeline = timeline.copy(current = 0)
        assertFalse(state.animation.manualKeyframes)
        assertTrue(state.canDraw())
        state.animation.manualKeyframes = true
        assertFalse(state.canDraw())
        state.document = document.copy(active = 2)
        assertTrue(state.canDraw())
        val mask = drawing.copy(node = LayerNode(maskSelected = true, maskEnabled = true))
        state.document = document.copy(layers = listOf(paper, mask, guide))
        assertTrue(state.canDraw())
        state.animation.timeline = null
        state.document = document
        assertTrue(state.animation.manualKeyframes)
        assertTrue(state.canDraw())
    }
}
