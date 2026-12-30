// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.TimelineEdit.StaticLayer
import com.reverie.paint.studio.TimelineMarker.*
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioTimelineMarkersTest {
    private val paper = StudioLayer(41, "Paper", true, true, 255, isBackground = true)
    private val ink = StudioLayer(75, "Ink", true, false, 255)
    private val light = StudioLayer(98, "Light", true, false, 255)
    private val document = StudioDocument(24, 12, listOf(paper, ink, light), 2, false, false, false)
    private val moving = RasterTrack(1, listOf(RasterKeyframe(0, "a"), RasterKeyframe(8, "b")))
    private val held = RasterTrack(2, listOf(RasterKeyframe(4, "c")), lastHold = 3, onion = true)
    private val timeline = RasterTimeline(24, 0, 8, 2, listOf(moving, held))

    private fun tools(target: StudioLayer) =
        TimelineTools(document.copy(layers = listOf(paper, ink, target)), timeline.copy(tracks = listOf(moving)))

    @Test fun actionsResolveLogicalIndicesToStableIdsAndReplaceTheOppositeMarker() {
        val plain = TimelineTools(document.copy(active = 1), timeline)
        assertNull(plain.marker)
        val set = StaticLayer(98, foreground = true, enabled = true)
        assertEquals(set, plain.toggleMarker(2, Foreground))
        val marked = timeline.copy(foregroundLayer = 2)
        val current = TimelineTools(document, marked)
        assertEquals(Foreground, current.marker)
        assertEquals(set.copy(enabled = false), current.toggleMarker(2, Foreground))
        assertEquals(set.copy(foreground = false), current.toggleMarker(2, Background))
        assertNull(current.toggleMarker(-1, Background))
        assertNull(current.toggleMarker(3, Foreground))
        assertNull(TimelineTools(document, null).toggleMarker(2, Background))
        assertEquals(2, marked.foregroundLayer)
        assertNull(marked.backgroundLayer)
        assertEquals(4, marked.tracks.last().frames.single().time)
    }

    @Test fun hidingOrLockingAlphaDoesNotPreventReorderingAnOrdinaryLayer() {
        val text = LayerNode(textItems = listOf(TypographyConfig(id = "type", text = "Title")))
        val candidates = listOf(
            LayerNode(), text, LayerNode(LayerKind.Clone), LayerNode(LayerKind.Fill),
            LayerNode(LayerKind.PaintedFill), LayerNode(LayerKind.Adjustment), LayerNode(LayerKind.Pattern),
            LayerNode(maskEnabled = false, maskLocked = true),
        )
        for (node in candidates) {
            val target = light.copy(visible = false, alphaLocked = true, node = node)
            val tools = tools(target)
            assertNull(tools.markerRestriction(2))
            assertEquals(StaticLayer(98, foreground = false, enabled = true), tools.toggleMarker(2, Background))
        }
    }

    @Test fun protectedLayersAndAnimatedTracksCannotBeMarkedButExistingMarkersCanAlwaysBeCleared() {
        val regular = TimelineTools(document, timeline)
        assertEquals(Res.string.timeline_static_multi, regular.markerRestriction(1))
        assertNull(regular.toggleMarker(1, Foreground))
        assertEquals(Res.string.timeline_static_paper, regular.markerRestriction(0))
        assertNull(regular.toggleMarker(0, Background))
        val forbidden = listOf(
            light.copy(node = LayerNode(depth = 1)) to Res.string.timeline_static_top,
            light.copy(node = LayerNode(LayerKind.Group)) to Res.string.timeline_static_top,
            light.copy(node = LayerNode(maskSelected = true, maskEnabled = true)) to Res.string.timeline_static_mask,
            light.copy(locked = true) to Res.string.timeline_static_locked,
        )
        for ((target, reason) in forbidden) {
            val tools = tools(target)
            assertEquals(reason, tools.markerRestriction(2))
            assertNull(tools.toggleMarker(2, Background))
            val existing = TimelineTools(tools.document, timeline.copy(backgroundLayer = 2))
            assertEquals(StaticLayer(target.id, false, false), existing.toggleMarker(2, Background))
            assertNull(existing.toggleMarker(2, Foreground))
        }
    }

    @Test fun aSingleLateKeyCoversEarlierTimesWithoutExposingFrameEditsUntilCleared() {
        val marked = timeline.copy(foregroundLayer = 2)
        val tools = TimelineTools(document, marked)
        val state = StudioState().apply {
            document = this@StudioTimelineMarkersTest.document
            animation.timeline = marked
            animation.manualKeyframes = true
        }
        assertTrue(state.canDraw())
        assertFalse(tools.editable)
        assertNull(tools.enable())
        assertNull(tools.blank())
        assertNull(tools.duplicate())
        assertNull(tools.remove())
        assertNull(tools.tag(1))
        assertNull(tools.hold(5))
        assertNull(tools.transfer(7, copy = false))
        assertNull(tools.toggleOnion(2))
        val batch = TimelineBatchTools(tools, null, clipboard = true)
        for (action in TimelineBatch.entries) assertNull(batch.edit(action), action.name)
        state.animation.selection.enter(tools)
        assertNull(state.animation.selection.forTrack(tools))
        state.animation.timeline = timeline
        assertFalse(state.canDraw())
        state.animation.manualKeyframes = false
        assertTrue(state.canDraw())
        assertNotNull(TimelineTools(document, timeline).blank())
    }

    @Test fun aPinnedStaticTrackDoesNotCreateGhostsOrSuppressOtherPinnedTracks() {
        val marked = timeline.copy(foregroundLayer = 2)
        val setting = OnionSettings()
        assertNull(setting.timelineProjection(marked, document, enabled = true))
        assertNull(setting.timelineProjection(marked, document, enabled = false))
        val pinned = marked.copy(tracks = listOf(moving.copy(onion = true), held))
        assertEquals(-1, assertNotNull(setting.timelineProjection(pinned, document, enabled = true)).active)
        val paint = document.copy(active = 1)
        assertEquals(1, assertNotNull(setting.timelineProjection(marked, paint, enabled = true)).active)
        assertNotNull(TimelineTools(paint, marked).toggleOnion(1))
    }

    @Test fun staleCommandsAreRejectedAndSelectionChangesOnlyAfterSuccessForItsOwnLayer() {
        val edits = mutableListOf<TimelineEdit>()
        val state = StudioState()
        state.document = document
        state.animation.timeline = timeline
        state.animation.onEdit = { edits.add(it) }
        val tools = TimelineTools(document, timeline)
        val selection = state.animation.selection
        selection.enter(tools)
        selection.toggle(tools, 4)
        assertEquals(setOf(4), selection.forTrack(tools)?.selected)
        val edit = assertNotNull(tools.toggleMarker(2, Background))
        assertFalse(tools.dispatch(state, edit.copy(layerId = 75)))
        assertFalse(tools.dispatch(state, edit.copy(enabled = false)))
        state.busy = true
        assertFalse(tools.dispatch(state, edit))
        state.busy = false
        assertTrue(tools.dispatch(state, edit))
        assertEquals(edit, edits.single())
        assertNotNull(selection.forTrack(tools))
        state.timelineResult(edit.copy(layerId = 99))
        assertNotNull(selection.forTrack(tools))
        state.animation.timeline = timeline.copy(backgroundLayer = 2)
        state.timelineResult(edit)
        assertEquals(Res.string.timeline_static_bg_done, state.actions.message)
        assertFalse(tools.dispatch(state, edit))
        assertNull(selection.forTrack(tools))
        state.timelineResult(edit.copy(enabled = false))
        assertEquals(Res.string.timeline_static_cleared, state.actions.message)
    }
}
