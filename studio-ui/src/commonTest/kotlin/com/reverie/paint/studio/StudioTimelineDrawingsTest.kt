// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.studio.TimelineEdit.*
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioTimelineDrawingsTest {
    private val layer = StudioLayer(57, "Ink", true, false, 255)
    private val doc = StudioDocument(30, 21, listOf(layer), 0, false, false, false)
    private fun track(vararg times: Int) = RasterTrack(0, times.map { RasterKeyframe(it) })
    private val track = track(0, 2, 9, 111)
    private val timeline = RasterTimeline(24, 0, 111, 4, listOf(track))
    private val groupTemplate = "Drawings %1\$d"
    private val frameTemplate = "Exposure %1\$s"

    private fun tools(
        source: RasterTimeline = timeline, document: StudioDocument = doc, selection: TimelineSelection? = null,
    ) = TimelineDrawings(TimelineTools(document, source), selection)

    private fun TimelineDrawings.convert() = layers(groupTemplate, frameTemplate)

    @Test fun heldFramesUseTheirOwningKeyAndTheNextRealDrawing() {
        val frames = tools()
        val color = 0xff287d43.toInt()
        assertEquals(5, frames.target)
        assertFalse(frames.ripple)
        assertEquals(Inbetween(57, 2, 9, -1, .5f, color), frames.inbetween(color))
        assertEquals(Inbetween(57, 2, 9, 7, .8f, color), frames.inbetween(color, 7, .8f))
        for (t in listOf(Float.NaN, 0f, -1f, 1f, Float.POSITIVE_INFINITY)) {
            assertNull(frames.inbetween(color, 5, t))
        }
        for (time in listOf(null, -2, 0, 2, 9, 10)) assertNull(frames.inbetween(color, time))
        assertEquals(PropagateColor(57, 0, 2), frames.propagate(true))
        assertEquals(PropagateColor(57, 9, 2), frames.propagate(false))
        val first = tools(timeline.copy(current = 0))
        assertNull(first.propagate(true))
        val last = tools(timeline.copy(current = 118))
        assertNull(last.propagate(false))
        assertNull(last.inbetween())
        val before = tools(timeline.copy(tracks = listOf(track(6, 7, 8))))
        assertNull(before.inbetween())
        assertNull(before.propagate(false))
    }

    @Test fun onlyAutomaticInsertionPushesKeysAndRespectsExpandedBounds() {
        val adjacent = timeline.copy(
            current = 0, first = 0, last = 4999, tracks = listOf(track(0, 1, 4999)),
            cycles = listOf(AnimationCycle(0, 4999, 2)),
        )
        val frames = tools(adjacent.copy(customRange = true))
        assertTrue(frames.ripple)
        assertEquals(1, frames.target)
        assertEquals(Inbetween(57, 0, 1), frames.inbetween())
        assertNull(frames.inbetween(targetTime = 1))
        assertNull(tools(adjacent).inbetween())
        val edge = adjacent.copy(customRange = true, tracks = listOf(track(0, 1, MAX_TIMELINE_TIME)))
        assertNull(tools(edge).inbetween())
        val full = RasterTrack(0, List(MAX_TIMELINE_KEYS) { RasterKeyframe(it) })
        assertNull(tools(timeline.copy(tracks = listOf(full))).inbetween())
    }

    @Test fun visibilityLocksMasksAndMaximumDepthAreHandledBeforeDispatch() {
        val folder = layer.copy(id = 95, node = LayerNode(kind = LayerKind.Group), locked = true)
        val child = layer.copy(node = LayerNode(depth = 1))
        val mask = layer.copy(node = LayerNode(maskEnabled = true, maskSelected = true))
        for (layers in listOf(
            listOf(layer.copy(visible = false)), listOf(layer.copy(locked = true)), listOf(mask),
            listOf(child, folder), listOf(child, folder.copy(locked = false, visible = false)),
        )) {
            val frames = tools(document = doc.copy(layers = layers))
            assertNull(frames.inbetween())
            assertNull(frames.propagate(true))
            assertNull(frames.convert())
        }
        val locked = tools(document = doc.copy(layers = listOf(layer.copy(alphaLocked = true))))
        assertNull(locked.inbetween())
        assertNull(locked.propagate(false))
        assertNotNull(locked.convert())
        val deep = layer.copy(node = LayerNode(depth = LayerNode.MAX_DEPTH))
        assertNull(tools(document = doc.copy(layers = listOf(deep))).convert())
    }

    @Test fun wholeTrackAndSelectionUseRealKeysDistinctGroupNamesAndFormattedNumbers() {
        val named = doc.copy(layers = listOf(
            layer, layer.copy(id = 2, name = "Drawings 1"), layer.copy(id = 3, name = "Drawings 3"),
        ))
        val request = assertNotNull(tools(document = named).convert())
        assertEquals(FramesToLayers(57, listOf(0, 2, 9, 111), "Drawings 2", frameTemplate), request)
        assertEquals("Exposure 02", request.frameName("02"))
        assertEquals("Exposure 111", request.frameName("111"))
        val selection = TimelineSelection(57, track, setOf(111, 0))
        val picked = tools(selection = selection)
        assertEquals(listOf(0, 111), picked.convert()?.times)
        assertNull(picked.inbetween())
        assertNull(picked.propagate(true))
        assertNull(tools(selection = selection.copy(selected = emptySet())).convert())
        assertNull(tools(selection = selection.copy(layerId = 48)).convert())
        assertNull(tools().layers("No number", frameTemplate))
        assertNull(tools().layers(groupTemplate, "Missing number"))
    }

    @Test fun splitLimitCountsRealKeysWithoutHoldsOrRepeatedCycles() {
        val many = RasterTrack(0, List(65) { RasterKeyframe(it * 2) })
        val source = timeline.copy(tracks = listOf(many), cycles = listOf(AnimationCycle(0, 10, 8)))
        assertNull(tools(source).convert())
        val selected = TimelineSelection(57, many, many.frames.drop(1).map { it.time }.toSet())
        val result = assertNotNull(tools(source, selection = selected).convert())
        assertEquals((2..128 step 2).toList(), result.times)
    }

    @Test fun onlyCompletedOperationsShowFeedbackAndZeroFillsAreNotReportedAsPaint() {
        val state = StudioState()
        val propagate = PropagateColor(57, 0, 2)
        state.timelineResult(propagate, 4)
        assertEquals(Res.string.timeline_propagate_done, state.actions.message)
        assertEquals(4, state.actions.argument)
        state.timelineResult(propagate, 0)
        assertEquals(Res.string.timeline_propagate_none, state.actions.message)
        assertNull(state.actions.argument)
        val revision = state.actions.revision
        state.timelineResult(propagate, -1)
        state.timelineResult(Seek(2))
        assertEquals(revision, state.actions.revision)
        state.timelineResult(assertNotNull(tools().convert()))
        assertEquals(Res.string.timeline_to_layers_done, state.actions.message)
        assertEquals(4, state.actions.argument)
        state.timelineResult(Inbetween(57, 2, 9))
        assertEquals(Res.string.timeline_inbetween_done, state.actions.message)
        assertNull(state.actions.argument)
    }
}
