// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioTrackDeletionTest {
    private val ink = StudioLayer(4, "Ink", true, false, 255)
    private val wash = ink.copy(id = 12, name = "Wash")
    private val group = ink.copy(id = 56, name = "Group", node = LayerNode(LayerKind.Group))
    private val child = ink.copy(node = LayerNode(depth = 1))
    private val doc = StudioDocument(64, 64, listOf(ink, wash), 0, false, false, false)
    private val track = RasterTrack(0, listOf(RasterKeyframe(2), RasterKeyframe(8)))
    private val board = RasterStoryboard(
        SrtStoryboard.parsePlainText("First\nSecond"), listOf(2, 8), 12, 0, singleFrame = true,
    )
    private val timeline = RasterTimeline(12, 2, 8, 4, listOf(track))
    private val edits = mutableListOf<TimelineEdit>()
    private val state = StudioState().also {
        it.document = doc
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits += edit }
    }

    private fun command() = buildList<Command> { state.activate(Command.DeleteLayer) { add(it) } }

    @Test fun deleteLayerUsesAnExposureEvenOnTheOnlyDrawingLayer() {
        state.document = doc.copy(layers = listOf(ink))
        assertTrue(state.deletesExposure(0))
        assertFalse(state.canDeleteTrack(0))
        assertEquals(Res.string.timeline_delete, state.deleteLabel(0, Res.string.delete_layer))
        assertEquals(listOf(Command.DeleteLayer), command())
        state.animation.timeline = timeline.copy(current = 1)
        assertTrue(state.deletesExposure(0))
        assertTrue(command().isEmpty())
        state.animation.timeline = timeline.copy(tracks = listOf(RasterTrack(0, listOf(RasterKeyframe(3)))))
        assertEquals(Res.string.timeline_clear, state.deleteLabel(0, Res.string.delete_layer))
        assertEquals(listOf(Command.DeleteLayer), command())
        state.animation.timeline = null
        assertFalse(state.deletesExposure(0))
        assertTrue(command().isEmpty())
    }

    @Test fun storyboardOwnerAlwaysClearsAndAuxiliaryDrawingIsIsolatedEvenInManualMode() {
        state.animation.manualKeyframes = true
        val auxiliary = RasterTrack(1, listOf(RasterKeyframe(9)))
        val shots = timeline.copy(storyboard = board, tracks = listOf(track, auxiliary))
        state.animation.timeline = shots
        assertEquals(Res.string.timeline_clear, state.deleteLabel(0, Res.string.delete_layer))
        assertEquals(listOf(Command.DeleteLayer), command())
        state.document = doc.copy(active = 1)
        assertTrue(state.deletesExposure(1))
        assertTrue(state.canDraw())
        state.animation.timeline = shots.copy(storyboard = null)
        assertFalse(state.canDraw())
        state.animation.timeline = shots.copy(current = 1)
        state.document = doc
        assertFalse(state.canDraw())
        assertTrue(state.animation.manualKeyframes)
        state.animation.timeline = timeline
        assertTrue(state.deletesExposure(1))
        assertTrue(state.canRemoveLayer(1))
    }

    @Test fun unavailableDrawingsNeverFallThroughToWholeTrackRemoval() {
        for (layer in listOf(ink.copy(locked = true), ink.copy(visible = false))) {
            state.document = doc.copy(layers = listOf(layer, wash))
            assertTrue(state.deletesExposure(0))
            assertFalse(state.canRemoveLayer(0))
            assertTrue(command().isEmpty())
            assertNull(state.animation.pendingDeletion)
        }
        state.document = doc.copy(layers = listOf(child, group.copy(locked = true), wash))
        assertFalse(state.canRemoveLayer(0))
        assertFalse(state.confirmTrackDeletion(0))
        state.document = doc.copy(layers = listOf(ink.copy(alphaLocked = true), wash))
        assertEquals(listOf(Command.DeleteLayer), command())
        assertFalse(state.confirmTrackDeletion(-1))
        assertFalse(state.canRemoveLayer(99))
        assertFalse(state.deletesExposure(-1))
    }

    @Test fun attachedMasksAndDownstreamClonesCannotBeLostByOrdinaryDelete() {
        val mask = LayerNode(maskEnabled = true, maskSelected = true)
        state.document = doc.copy(layers = listOf(ink.copy(node = mask), wash))
        assertFalse(state.deletesExposure(0))
        assertFalse(state.canDeleteTrack(0))
        assertEquals(listOf(Command.DeleteLayer), command()) // Routed to RemoveMask by the host.
        val lockedMask = mask.copy(maskLocked = true, maskSelected = false)
        state.document = doc.copy(layers = listOf(ink.copy(node = lockedMask), wash))
        assertTrue(state.canRemoveLayer(0))
        assertFalse(state.confirmTrackDeletion(0))
        val clone = wash.copy(node = LayerNode(LayerKind.Clone, argument = 0))
        state.document = doc.copy(layers = listOf(ink, clone))
        assertTrue(state.canRemoveLayer(0))
        assertFalse(state.confirmTrackDeletion(0))
    }

    @Test fun specialLayersAndMarkersAskForTheCompleteTrack() {
        val text = LayerNode(textItems = listOf(TypographyConfig(id = "type", text = "Title")))
        for (node in listOf(LayerNode(LayerKind.Fill), LayerNode(LayerKind.Adjustment), text)) {
            state.document = doc.copy(active = 1, layers = listOf(ink, wash.copy(node = node)))
            assertFalse(state.deletesExposure(1))
            assertTrue(state.confirmTrackDeletion(1))
            assertNotNull(state.animation.pendingDeletion).dismiss(state)
        }
        state.document = doc.copy(active = 1)
        state.animation.timeline = timeline.copy(foregroundLayer = 1)
        assertFalse(state.deletesExposure(1))
        assertEquals(Res.string.anim_delete_track_confirm, state.deleteLabel(1, Res.string.delete_layer))
        assertEquals(listOf(Command.DeleteLayer), command())
        state.document = doc.copy(layers = listOf(ink.copy(isBackground = true), wash))
        assertFalse(state.confirmTrackDeletion(0))
        assertTrue(command().isEmpty())
        assertTrue(edits.isEmpty())
    }

    @Test fun storyboardPreventsLosingTheLastTrackIncludingViaAGroupOrBatch() {
        state.document = doc.copy(active = 1, layers = listOf(child, group, wash))
        state.animation.timeline = timeline.copy(storyboard = board)
        assertFalse(state.deletesExposure(1))
        assertFalse(state.canDeleteBranches(setOf(0, 1)))
        assertFalse(state.confirmTrackDeletion(1))
        assertTrue(command().isEmpty())
        assertEquals(Res.string.timeline_keep_last_track, state.actions.message)
        state.animation.timeline = timeline.copy(storyboard = board.copy(layer = null))
        assertFalse(state.canDeleteTrack(1))
        state.animation.timeline = timeline.copy(storyboard = board, tracks = listOf(track, track.copy(layer = 2)))
        assertTrue(state.canDeleteBranches(setOf(0, 1)))
        assertTrue(state.confirmTrackDeletion(1))
        assertTrue(edits.isEmpty())
        assertNotNull(state.animation.pendingDeletion).confirm(state)
        assertEquals(TimelineEdit.DeleteTrack(group.id), edits.single())
    }

    @Test fun explicitlyDeletingADrawingTrackIsASeparateSingleUseRequest() {
        val tools = TimelineTools(doc, timeline)
        assertFalse(tools.dispatch(state, TimelineEdit.DeleteTrack(ink.id)))
        assertTrue(state.confirmTrackDeletion(1))
        assertFalse(state.confirmTrackDeletion(0))
        val canceled = assertNotNull(state.animation.pendingDeletion)
        canceled.dismiss(state)
        assertTrue(state.confirmTrackDeletion(0))
        val accepted = assertNotNull(state.animation.pendingDeletion)
        canceled.confirm(state)
        assertTrue(edits.isEmpty())
        assertSame(accepted, state.animation.pendingDeletion)
        accepted.confirm(state)
        accepted.confirm(state)
        assertEquals(TimelineEdit.DeleteTrack(ink.id), edits.single())
        assertNull(state.animation.pendingDeletion)
    }

    @Test fun changedDocumentsPlayheadsAndAvailabilityInvalidateTheOriginalRequest() {
        fun ask(): TrackDeletion {
            assertTrue(state.confirmTrackDeletion(0))
            return assertNotNull(state.animation.pendingDeletion)
        }
        val row = ask()
        state.document = doc.copy(layers = listOf(wash, ink))
        row.confirm(state)
        val time = ask()
        state.animation.timeline = timeline.copy(current = 5)
        time.confirm(state)
        val project = ask()
        state.animation.clearSelection()
        project.confirm(state)
        val suspended = ask()
        state.busy = true
        suspended.confirm(state)
        assertTrue(edits.isEmpty())
        assertNull(state.animation.pendingDeletion)
    }

    @Test fun publishingANewPaintLayerReplacesTheOldKeySelectionWithoutMovingTime() {
        val tools = TimelineTools(doc, timeline)
        state.animation.selection.enter(tools)
        assertNotNull(state.animation.selection.forTrack(tools))
        val inserted = RasterTrack(1, listOf(RasterKeyframe(timeline.current)))
        state.document = doc.copy(active = 1, layers = listOf(ink, wash, group))
        state.animation.timeline = timeline.copy(tracks = listOf(track, inserted))
        val current = TimelineTools(state.document, state.animation.timeline)
        assertNull(state.animation.selection.forTrack(tools))
        assertNull(state.animation.selection.forTrack(current))
        assertEquals(wash, current.layer)
        assertEquals(timeline.current, current.exposure?.time)
        assertTrue(state.canDraw())
    }
}
