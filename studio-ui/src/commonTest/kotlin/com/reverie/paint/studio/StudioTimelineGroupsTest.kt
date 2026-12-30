// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.TimelineViewMode
import kotlin.test.*

class StudioTimelineGroupsTest {
    private val paper = StudioLayer(1, "Paper", true, false, 255, isBackground = true)
    private val ink = StudioLayer(9, "Ink", true, false, 255, node = LayerNode(depth = 1))
    private val wash = ink.copy(id = 10, name = "Wash", node = LayerNode(depth = 2))
    private val folder = ink.copy(id = 11, name = "Folder", node = LayerNode(LayerKind.Group))
    private val inner = folder.copy(id = 12, node = folder.node.copy(depth = 1))
    private val shadow = ink.copy(id = 13, name = "Shadow")
    private val other = folder.copy(id = 14)
    private val empty = folder.copy(id = 15)
    private val doc = StudioDocument(
        84, 70, listOf(paper, ink, wash, inner, folder, shadow, other, empty), 1, false, false, false,
    )
    private val lines = RasterTrack(
        1, listOf(RasterKeyframe(0), RasterKeyframe(3, tag = 2), RasterKeyframe(10, tag = 3)), 3,
    )
    private val colors = RasterTrack(
        2, listOf(RasterKeyframe(0, tag = 1), RasterKeyframe(3, tag = 3), RasterKeyframe(5)), 7,
    )
    private val shades = RasterTrack(5, listOf(RasterKeyframe(4)))
    private val timeline = RasterTimeline(12, 0, 12, 3, listOf(lines, colors, shades))
    private val tools = TimelineTools(doc, timeline)
    private val edits = mutableListOf<TimelineEdit>()
    private val state = StudioState().also {
        it.document = doc
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits.add(edit) }
    }
    private val animation = state.animation
    private fun rows() = state.document.timelineRows(animation.collapsedGroups, emptySet())

    @Test fun nestedFoldsFollowLayerIdentityThroughRenameReorderUndoAndSameNamedNeighbours() {
        assertEquals(listOf(6, 5, 4, 3, 2, 1), rows())
        assertEquals(listOf(7) + rows(), doc.timelineRows(emptySet(), setOf(7)))
        assertFalse(tools.toggleGroup(state, -1))
        assertFalse(tools.toggleGroup(state, 1))
        assertFalse(tools.toggleGroup(state, 7))
        assertTrue(tools.toggleGroup(state, 3))
        assertEquals(listOf(6, 5, 4, 3, 1), rows())
        assertTrue(tools.toggleGroup(state, 4))
        assertEquals(listOf(6, 5, 4), rows())
        assertEquals(4, doc.collapsedParent(2, animation.collapsedGroups))
        assertFalse(tools.toggleGroup(state, 3))
        assertEquals(listOf(shades), tools.drawingTracks(animation.collapsedGroups))
        assertEquals(listOf(shades, colors, lines), tools.drawingTracks())
        assertEquals(doc.layers.indices.reversed().toList(), doc.visibleRows(emptySet()).map { it.index })
        assertSame(timeline, animation.timeline)
        assertSame(doc, state.document)
        assertEquals(0..12, timeline.automaticRange())
        assertEquals(13, timeline.sheetRows())
        assertTrue(edits.isEmpty())

        val renamed = folder.copy(name = "Renamed")
        val next = doc.copy(layers = listOf(paper, shadow, other, ink, wash, inner, renamed), active = 3)
        state.document = next
        assertEquals(listOf(6, 2, 1), rows())
        assertFalse(tools.toggleGroup(state, 4))
        state.document = doc.copy(layers = listOf(paper, shadow, other), active = 1)
        assertEquals(listOf(2, 1), rows())
        state.document = doc
        assertTrue(tools.toggleGroup(state, 4))
        assertEquals(listOf(6, 5, 4, 3, 1), rows())
        animation.resetDocument()
        assertTrue(animation.collapsedGroups.isEmpty())
        assertTrue(tools.toggleGroup(state, 4))
        animation.timeline = null
        assertTrue(animation.collapsedGroups.isEmpty())
    }

    @Test fun groupCellsSummarizeDescendantKeysAndTagsWithoutBecomingEditableChannels() {
        val tracks = timeline.tracks.associateBy { it.layer }
        assertNull(doc.groupSummary(1, tracks))
        assertNull(doc.groupSummary(7, tracks))
        val summary = assertNotNull(doc.groupSummary(4, tracks))
        assertEquals(listOf(0, 3, 5, 10), summary.track.frames.map { it.time })
        assertEquals(listOf(1, 2, 0, 3), summary.track.frames.map { it.tag })
        assertEquals(7, summary.track.lastHold)
        assertEquals(listOf(lines, colors), summary.children.map { it.track })
        assertEquals(listOf(3, 5), summary.children.map { it.track.frameAt(7)?.time })
        val hidden = doc.copy(layers = doc.layers.map { if (it == wash) it.copy(visible = false) else it })
        val hiddenSummary = assertNotNull(hidden.groupSummary(4, tracks))
        assertEquals(summary.track, hiddenSummary.track)
        assertEquals(ink, hiddenSummary.children.single().layer)
        val group = TimelineTools(doc.copy(active = 4), timeline)
        assertNull(group.enable())
        assertNull(group.track)
        assertNull(group.trackConversion(4, null))
        assertEquals(3, timeline.tracks.size)
    }

    @Test fun menuFoldsClearOnlyHiddenSelectionsAndStartingAnotherBatchRevealsItsTrack() {
        animation.viewMode = TimelineViewMode.XSHEET
        tools.enterSelection(state)
        val selection = assertNotNull(animation.selection.forTrack(tools))
        assertTrue(tools.toggleGroup(state, 6))
        assertEquals(selection, animation.selection.forTrack(tools))
        assertTrue(tools.toggleGroup(state, 4))
        assertNull(animation.selection.forTrack(tools))
        assertFalse(tools.visitCell(state, 1, 4))
        assertTrue(edits.isEmpty())
        tools.enterSelection(state)
        assertEquals(setOf(other.id), animation.collapsedGroups)
        assertTrue(tools.visitCell(state, 1, 12))
        assertEquals(listOf(3, 10), animation.selection.forTrack(tools)?.ordered)
        assertEquals(TimelineEdit.Seek(10), edits.single())
        state.busy = true
        assertFalse(tools.toggleGroup(state, 4))
        state.busy = false
        animation.timeline = timeline.copy(current = 8)
        assertFalse(tools.toggleGroup(state, 4))
        assertFalse(tools.visitCell(state, 2, 4))
    }

    @Test fun inactiveRowMenuNeverUsesAnotherLayersBatchOrChangesTheActiveTarget() {
        fun convert(index: Int) = tools.trackConversion(index, animation.selection.forTrack(tools))
            ?.layers("Folder %1\$d", "Frame %1\$s")
        assertEquals(wash.id, convert(2)?.layerId)
        assertEquals(listOf(0, 3, 5), convert(2)?.times)
        assertEquals(ink, state.document.current)
        assertNull(convert(-1))
        assertNull(convert(4))
        tools.enterSelection(state)
        assertEquals(listOf(3), convert(1)?.times)
        assertNull(convert(2))
        animation.selection.toggle(tools, 3)
        assertNull(convert(1))
        val locked = doc.copy(layers = doc.layers.map { if (it == folder) it.copy(locked = true) else it })
        assertNull(TimelineTools(locked, timeline).trackConversion(2, null))
        assertTrue(edits.isEmpty())
    }

    @Test fun successCollapsesOnlyTheNewFolderEvenWithDuplicateNamesAndClippedSiblings() {
        val edit = TimelineEdit.FramesToLayers(ink.id, listOf(0, 3), folder.name, "Frame %1\$s")
        state.collapseConvertedGroup(edit)
        assertTrue(animation.collapsedGroups.isEmpty())
        val clipped = ink.copy(id = 80, node = LayerNode(depth = 1, alpha = LayerAlpha.Clip))
        val created = inner.copy(id = 81)
        val group = listOf(wash.copy(id = 82), wash.copy(id = 83), created)
        state.document = doc.copy(layers = listOf(paper, ink, clipped) + group + listOf(folder), active = 4)
        state.timelineResult(edit)
        assertEquals(setOf(created.id), animation.collapsedGroups)
        assertEquals(listOf(6, 5, 2, 1), rows())
        assertEquals(83L, state.document.current?.id)
        assertEquals(folder.id, state.document.layers.last().id)
        assertTrue(edits.isEmpty())
    }
}
