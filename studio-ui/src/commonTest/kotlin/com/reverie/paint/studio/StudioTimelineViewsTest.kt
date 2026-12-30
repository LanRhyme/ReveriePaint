// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.TimelineViewMode
import com.reverie.paint.studio.TimelineEdit.Batch
import com.reverie.paint.studio.TimelineEdit.Key
import com.reverie.paint.studio.TimelineEdit.Seek
import kotlin.test.*

class StudioTimelineViewsTest {
    private val ink = StudioLayer(51, "Ink", true, false, 255)
    private val wash = StudioLayer(73, "Wash", true, false, 255)
    private val document = StudioDocument(120, 80, listOf(ink, wash), 0, false, false, false)
    private val drawings = RasterTrack(0, listOf(RasterKeyframe(2, tag = 1), RasterKeyframe(6)), lastHold = 3)
    private val shading = RasterTrack(1, listOf(RasterKeyframe(0)), lastHold = 7)
    private val timeline = RasterTimeline(12, 0, 8, 4, listOf(drawings, shading))
    private val tools = TimelineTools(document, timeline)
    private val edits = mutableListOf<TimelineEdit>()
    private val state = StudioState().also {
        it.document = document
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits += edit }
    }

    @Test fun drawingCardsAndSheetUseTheSameOwnersAndStopAtTheDeclaredHold() {
        assertEquals(4, drawings.durationAt(0))
        assertEquals(3, drawings.durationAt(1))
        assertEquals(-1, drawings.cardAt(1))
        assertEquals(0, drawings.cardAt(5))
        assertEquals(1, drawings.cardAt(6))
        assertEquals(1, drawings.cardAt(8))
        assertEquals(-1, drawings.cardAt(9))
        for (time in 0..10) {
            assertEquals(drawings.frames.getOrNull(drawings.cardAt(time)), drawings.sheetKey(time))
        }
        assertEquals(6, drawings.frameAt(9)?.time)
        assertEquals(9, timeline.sheetRows())
        assertEquals(9, timeline.copy(last = 4, customRange = true).sheetRows())
        assertEquals(900_001, timeline.copy(current = 900_000).sheetRows())
        val poses = mapOf(0 to listOf(LayerPose(160, px = 60f, py = 40f)))
        assertEquals(161, timeline.copy(motion = poses, tracks = emptyList()).sheetRows())
    }

    @Test fun sheetTracksAreInLayerPanelOrderAndExcludeStaticRolesAndPaper() {
        assertEquals(listOf(shading, drawings), tools.drawingTracks())
        val background = timeline.copy(backgroundLayer = 1)
        assertEquals(listOf(drawings), TimelineTools(document, background).drawingTracks())
        val paper = document.copy(layers = listOf(ink, wash.copy(isBackground = true)))
        assertEquals(listOf(drawings), TimelineTools(paper, timeline).drawingTracks())
        val hidden = document.copy(layers = listOf(ink.copy(visible = false), wash.copy(locked = true)))
        assertEquals(listOf(shading, drawings), TimelineTools(hidden, timeline).drawingTracks())
    }

    @Test fun tailStartsAfterLastHoldAndCopiesTheLastDrawingRegardlessOfPlayhead() {
        assertEquals(Key(51, TimelineAction.Blank, 9), tools.appendFrame(false))
        assertEquals(Key(51, TimelineAction.Copy, 6, 9), tools.appendFrame(true))
        assertEquals(Key(51, TimelineAction.Copy, 6, 9), TimelineTools(document, timeline, 0).appendFrame(true))
        assertEquals(Key(73, TimelineAction.Copy, 0, 7), TimelineTools(document.copy(active = 1), timeline)
            .appendFrame(true))
        assertEquals(4, timeline.current)
    }

    @Test fun tailRespectsEditProtectionKeyBudgetAndTimeLimits() {
        val board = RasterStoryboard(listOf(SrtCue(0, 100, "A"), SrtCue(100, 200, "B")), listOf(2, 6), 12, 0, true)
        val locked = document.copy(layers = listOf(ink.copy(locked = true), wash))
        val full = RasterTrack(0, List(MAX_TIMELINE_KEYS) { RasterKeyframe(it) })
        val end = RasterTrack(0, listOf(RasterKeyframe(MAX_TIMELINE_TIME - 2)), lastHold = 2)
        val restricted = listOf(
            TimelineTools(locked, timeline),
            TimelineTools(document.copy(active = 1), timeline.copy(foregroundLayer = 1)),
            TimelineTools(document, timeline.copy(storyboard = board)),
            TimelineTools(document, timeline.copy(tracks = listOf(full))),
            TimelineTools(document, timeline.copy(tracks = listOf(end), customRange = true)),
            TimelineTools(document, null),
        )
        for (source in restricted) {
            assertNull(source.appendFrame(true))
            assertNull(source.appendFrame(false))
        }
    }

    @Test fun sheetSeeksPhysicalTimeOrSelectsTheOwnerInSelectionMode() {
        assertTrue(tools.visitCell(state, 0, 4))
        assertTrue(edits.isEmpty())
        assertTrue(tools.visitCell(state, 1, 4))
        assertEquals(Seek(4, 73), edits.single())
        assertTrue(tools.visitCell(state, 0, 7))
        assertEquals(Seek(7), edits.last())
        val animation = state.animation
        animation.selection.enter(tools)
        assertTrue(tools.visitCell(state, 0, 7))
        assertEquals(Seek(6), edits.last())
        animation.viewMode = TimelineViewMode.FLIPBOOK
        assertEquals(listOf(2, 6), animation.selection.forTrack(tools)?.ordered)
        assertTrue(tools.visitCell(state, 0, 2))
        assertEquals(listOf(6), animation.selection.forTrack(tools)?.ordered)
        state.animation.timeline = null
        assertEquals(TimelineViewMode.TIMELINE, animation.viewMode)
        assertNull(animation.selection.forTrack(tools))
    }

    @Test fun contextMenuTargetsTheCardWithoutSeekingAndRejectsStalePopups() {
        val menu = TimelineBatchTools(TimelineTools(document, timeline, 6), null, true)
        val copy = Batch(51, TimelineBatch.Copy, listOf(6))
        assertEquals(copy, menu.edit(TimelineBatch.Copy))
        assertEquals(Batch(51, TimelineBatch.Clear, listOf(6)), menu.edit(TimelineBatch.Clear))
        assertEquals(Batch(51, TimelineBatch.Paste, listOf(6)), menu.edit(TimelineBatch.Paste))
        assertTrue(menu.dispatch(state, copy))
        assertEquals(copy, edits.single())
        assertFalse(tools.visitCell(state, 2, 0))
        assertFalse(tools.visitCell(state, 0, -1))
        state.animation.timeline = timeline.copy(current = 5)
        assertFalse(menu.dispatch(state, copy))
        assertFalse(tools.visitCell(state, 1, 6))
        assertEquals(1, edits.size)
    }

    @Test fun columnPagingAndPanKeepHeadersAlignedEvenWithOnlyOneVisibleColumn() {
        val window = TimelineWindow(3, 0, 7)
        assertFalse(window.hasPrevious)
        assertEquals(0f, window.drag(100f, 100f))
        window.page(true)
        assertEquals(3..5, window.range)
        window.page(true)
        assertEquals(4..6, window.range)
        assertFalse(window.hasNext)
        window.reveal(1)
        assertEquals(0..2, window.range)
        assertEquals(-48f, window.drag(-48f, 80f))
        assertEquals(0, window.first)
        window.drag(-32f, 80f)
        assertEquals(1..3, window.range)
        window.page(false)
        assertEquals(0..2, window.range)
        assertEquals(0f, window.drag(Float.NaN, 80f))
        val narrow = TimelineWindow(1, 0, 128)
        narrow.reveal(127)
        assertEquals(127..127, narrow.range)
        narrow.page(false)
        assertEquals(126..126, narrow.range)
    }
}
