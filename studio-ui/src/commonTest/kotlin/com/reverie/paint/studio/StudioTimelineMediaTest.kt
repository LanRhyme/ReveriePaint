// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioTimelineMediaTest {
    private val ink = StudioLayer(83, "Ink", true, false, 255)
    private val light = StudioLayer(94, "Light", true, false, 255)
    private val document = StudioDocument(32, 48, listOf(ink, light), 0, false, false, false)
    private val track = RasterTrack(0, listOf(RasterKeyframe(0, "a"), RasterKeyframe(20, "b")))
    private val timeline = RasterTimeline(120, 0, 20, 4, listOf(track))
    private val calls = mutableListOf<Triple<Long, Int, Int>>()
    private val open: (Long, Int, Int) -> Unit = { id, time, fps -> calls += Triple(id, time, fps) }
    private val state = StudioState().also {
        it.document = document
        it.animation.timeline = timeline
        it.animation.onEdit = { fail("Import must not create a track before the files are ready") }
        it.animation.onImportMedia = open
    }

    private fun request() = TimelineMediaRequest(TimelineTools(state.document, state.animation.timeline), open)

    @Test fun aNewAnimationUsesTheHostDefaultAndRequiresPermissionToReplaceTheOriginalDrawing() {
        state.animation.timeline = null
        state.flipbook.setSpeed(30)
        val plan = request()
        assertTrue(plan.newTrack)
        assertEquals(0, plan.firstOverlap)
        assertFalse(plan.submit(state, allowOverwrite = false))
        assertTrue(calls.isEmpty())
        assertTrue(plan.submit(state, allowOverwrite = true))
        assertEquals(Triple(83L, 0, 12), calls.single())
        assertNull(state.animation.timeline)
        assertEquals(30, state.flipbook.fps)
    }

    @Test fun aStaticLayerCanStartAtALaterExposureWithoutOverwritingItsOriginal() {
        state.document = document.copy(active = 1)
        val plan = request()
        assertTrue(plan.newTrack)
        assertNull(plan.firstOverlap)
        assertEquals(120, plan.fps)
        assertEquals(60, plan.videoFps)
        assertTrue(plan.submit(state, allowOverwrite = false))
        assertEquals(Triple(94L, 4, 120), calls.single())
        assertSame(timeline, state.animation.timeline)
    }

    @Test fun overlapChecksExistingKeysWithinThePossibleImportIncludingTheLastFrame() {
        val plan = request()
        assertEquals(20, plan.firstOverlap)
        assertFalse(plan.submit(state, allowOverwrite = false))
        assertTrue(plan.submit(state, allowOverwrite = true))
        assertEquals(Triple(83L, 4, 120), calls.single())
        for (frame in listOf(4, 303, 304)) {
            val keys = listOf(RasterKeyframe(0, "a"), RasterKeyframe(frame, "b"))
            state.animation.timeline = timeline.copy(tracks = listOf(RasterTrack(0, keys)), last = frame)
            val candidate = request()
            assertEquals(300, candidate.limit)
            assertEquals(frame.takeIf { it <= 303 }, candidate.firstOverlap)
        }
        state.animation.timeline = timeline.copy(current = MAX_TIMELINE_TIME, fps = 1, customRange = true)
        assertEquals(1, request().limit)
        assertEquals(1, request().videoFps)
        assertNull(request().firstOverlap)
    }

    @Test fun reservedSlotsForTheOriginalAndExistingDestinationKeysCountDifferently() {
        val keys = List(MAX_TIMELINE_KEYS) { RasterKeyframe(it, "k$it") }
        val full = timeline.copy(current = keys.lastIndex, last = keys.lastIndex, tracks = listOf(RasterTrack(0, keys)))
        state.animation.timeline = full
        assertEquals(1, request().limit)
        assertEquals(keys.lastIndex, request().firstOverlap)
        state.animation.timeline = full.copy(current = keys.size)
        assertEquals(Res.string.timeline_limit, request().blocked)
        state.document = document.copy(active = 1)
        val oneSlot = full.copy(tracks = listOf(RasterTrack(0, keys.dropLast(1))))
        state.animation.timeline = oneSlot
        assertEquals(0, request().limit)
        state.animation.timeline = oneSlot.copy(current = 0)
        assertEquals(1, request().limit)
        assertEquals(0, request().firstOverlap)
    }

    @Test fun loadingMediaRequiresAnEditablePaintingTargetWithoutAMarkerOrAlphaLock() {
        for (target in listOf(
            ink.copy(visible = false), ink.copy(locked = true), ink.copy(alphaLocked = true),
            ink.copy(isBackground = true), ink.copy(node = LayerNode(LayerKind.Fill)),
            ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true)),
            ink.copy(node = LayerNode(textItems = listOf(TypographyConfig(id = "a", text = "Text")))),
        )) {
            state.document = document.copy(layers = listOf(target, light))
            assertFalse(request().submit(state, allowOverwrite = true))
        }
        val child = ink.copy(node = LayerNode(depth = 1))
        val group = light.copy(node = LayerNode(LayerKind.Group), visible = false)
        state.document = document.copy(layers = listOf(child, group))
        assertFalse(request().ready(state))
        state.document = document.copy(active = 1)
        for (marked in listOf(timeline.copy(backgroundLayer = 1), timeline.copy(foregroundLayer = 1))) {
            state.animation.timeline = marked
            assertEquals(Res.string.timeline_media_static, request().blocked)
            assertFalse(request().submit(state, allowOverwrite = true))
        }
        assertTrue(calls.isEmpty())
        state.document = document.copy(layers = listOf(ink.copy(node = LayerNode(maskEnabled = true)), light))
        state.animation.timeline = timeline
        assertTrue(request().ready(state))
    }

    @Test fun confirmationCannotBeReusedForAnotherPlayheadLayerOrHost() {
        val initial = request()
        state.busy = true
        assertFalse(initial.submit(state, true))
        state.busy = false
        state.animation.timeline = timeline.copy(current = 7)
        assertFalse(initial.submit(state, true))
        val moved = request()
        state.document = document.copy(active = 1)
        assertFalse(moved.submit(state, true))
        val switched = request()
        state.animation.onImportMedia = { _, _, _ -> fail("Replaced host") }
        assertFalse(switched.submit(state, true))
        state.animation.onImportMedia = null
        assertFalse(switched.submit(state, true))
        assertTrue(calls.isEmpty())
    }

    @Test fun aSuccessfulImportPublishesTheFrameCountAndEndsTheEditedTracksSelection() {
        val tools = TimelineTools(document, timeline)
        val selection = state.animation.selection
        selection.enter(tools)
        val previous = state.actions.message
        state.timelineImported(0)
        assertEquals(previous, state.actions.message)
        assertNotNull(selection.forTrack(tools))
        state.timelineImported(7)
        assertNull(selection.forTrack(tools))
        assertEquals(Res.string.timeline_media_done, state.actions.message)
        assertEquals(7, state.actions.argument)
        assertEquals(Res.drawable.ic_image, state.actions.icon)
    }
}
