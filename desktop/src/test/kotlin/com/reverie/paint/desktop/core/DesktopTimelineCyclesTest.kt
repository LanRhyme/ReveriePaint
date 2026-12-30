// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.studio.TimelineAction
import com.reverie.paint.studio.TimelineBatch
import kotlin.test.*

class DesktopTimelineCyclesTest {
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val track = RasterTrack(0, listOf(RasterKeyframe(2, tag = 1), RasterKeyframe(6, tag = 2)), 3, true)
    private val cycles = listOf(
        AnimationCycle(0, 1, 99), AnimationCycle(2, 4, 3), AnimationCycle(5, 5, 2),
        AnimationCycle(7, 8, 2), AnimationCycle(1_000_000, 1_000_000, 99),
    )
    private val source = RasterTimeline(24, 3, 6, 4, listOf(track), customRange = true, cycles = cycles)

    @AfterTest fun close() {
        Core.closeDocument()
        Core.setAutoKeyframes(false)
    }

    private fun install(
        timeline: RasterTimeline = source, layers: Int = 1, beforeInstall: () -> Unit = {},
    ) = Core.replaceTimeline(
        2, 1, List(layers) { ink }, Array(layers) { IntArray(2) }, 0, arrayOfNulls(layers),
        emptyList(), emptyArray(), timeline,
        read = { key -> IntArray(2) { if (key.time < 6) red else blue } },
        beforeInstall = beforeInstall,
    )

    private fun timeline() = assertNotNull(Core.timeline())
    private fun replace(cycles: List<AnimationCycle>) = Core.setTimelineCycles(Core.info().revision, cycles)
    private fun range(first: Int, last: Int, custom: Boolean = true) =
        Core.setTimelineSettings(Core.info().revision, 30, first, last, custom)

    @Test fun stagedCyclesAreSnapshotDataAndOnlyThePlaybackIntersectionIsRepeated() {
        assertTrue(Core.newDocument(2, 1, 0))
        val static = Core.info()
        assertFalse(replace(cycles))
        assertFalse(replace(emptyList()))
        val extra = RasterTrack(1, listOf(RasterKeyframe(3), RasterKeyframe(7)))
        val both = source.copy(tracks = listOf(track, extra))
        val mutable = cycles.toMutableList()
        assertTrue(install(both.copy(cycles = mutable), layers = 2) {
            mutable.clear()
            assertNull(Core.timeline())
            assertEquals(static, Core.info())
        })
        assertEquals(both, timeline())
        assertEquals(0, Core.info().undoCount)
        assertContentEquals(intArrayOf(3, 4, 3, 4, 3, 4, 5, 5, 6), timeline().playbackTimes())
        assertTrue(range(0, 0, custom = false))
        val automatic = both.copy(fps = 30, first = 2, last = 8, customRange = false)
        assertEquals(automatic, timeline())
        assertEquals(16, timeline().playbackCount)
        assertTrue(Core.undo())
        assertEquals(both, timeline())
        assertTrue(Core.redo())
        assertEquals(automatic, timeline())
        assertTrue(Core.seekTimeline(7))
        assertEquals(automatic.copy(current = 7), timeline())
    }

    @Test fun oneCycleEditIsOneUndoStepAndReplayingItCannotMutateHistoryOrDropRedo() {
        assertTrue(install())
        val original = Core.info()
        val requested = mutableListOf(AnimationCycle(4, 6, 5))
        val expected = source.copy(cycles = requested.toList())
        assertTrue(replace(requested))
        requested.clear()
        val changed = Core.info()
        assertEquals(1, changed.undoCount)
        assertNotEquals(original.revision, changed.revision)
        assertEquals(expected, timeline())
        assertFalse(Core.setTimelineCycles(original.revision, emptyList()))
        assertEquals(changed, Core.info())
        assertTrue(Core.undo())
        assertEquals(source, timeline())
        val restored = original.copy(redoCount = 1)
        assertEquals(restored, Core.info())
        assertTrue(replace(cycles))
        assertFalse(replace(listOf(AnimationCycle(3, 4, 1))))
        assertEquals(restored, Core.info())
        assertTrue(Core.redo())
        assertEquals(changed, Core.info())
        assertEquals(expected, timeline())
        assertTrue(replace(emptyList()))
        assertEquals(source.copy(cycles = emptyList()), timeline())
        assertTrue(Core.undo())
        assertEquals(expected, timeline())
    }

    @Test fun malformedSegmentsCannotReplaceTheCurrentDrawingClipboardOrRedo() {
        assertTrue(install())
        val id = Core.info().layers.first().id
        assertTrue(Core.editTimelineKeys(Core.info().revision, id, TimelineBatch.Copy.code, intArrayOf(2), 0))
        assertTrue(Core.renameLayer(0, "Future"))
        assertTrue(Core.undo())
        val original = Core.info()
        val invalid = listOf(
            listOf(AnimationCycle(-1, 0, 2)),
            listOf(AnimationCycle(1, 0, 3)),
            listOf(AnimationCycle(1, 1, 1)),
            listOf(AnimationCycle(9, 10, 100)),
            listOf(AnimationCycle(1_000_001, 1_000_001, 2)),
            listOf(AnimationCycle(9, Int.MAX_VALUE, Int.MAX_VALUE)),
            listOf(AnimationCycle(9, 12, 2), AnimationCycle(12, 13, 3)),
            listOf(AnimationCycle(20, 24, 3), AnimationCycle(9, 10, 2)),
            List(65) { AnimationCycle(it, it, 2) },
        )
        for (input in invalid) {
            assertFalse(replace(input))
            assertFalse(install(source.copy(cycles = input)))
            assertEquals(original, Core.info())
            assertEquals(source, timeline())
            assertTrue(Core.hasTimelineClipboard())
            assertEquals(red, Core.pick(0, 0))
        }
        assertTrue(Core.redo())
        assertEquals("Future", Core.info().layers.single().name)
        val limit = List(64) { AnimationCycle(it, it, 99) }
        assertTrue(replace(limit))
        assertEquals(limit, timeline().cycles)
        assertEquals(396, timeline().playbackCount)
    }

    @Test fun playbackBudgetIncludesTheOriginalExposureAndIsCheckedWhenTheWindowChanges() {
        val long = listOf(AnimationCycle(0, 599, 99))
        val boundary = source.copy(first = 500, last = 699, cycles = long)
        assertTrue(install(boundary))
        assertEquals(10_000, timeline().playbackCount)
        val before = Core.info()
        assertFalse(range(500, 700))
        assertFalse(range(499, 699))
        assertFalse(replace(long + AnimationCycle(600, 600, 2)))
        assertFalse(install(boundary.copy(last = 700)))
        assertEquals(before, Core.info())
        assertEquals(boundary, timeline())
        assertTrue(range(600, 700))
        assertEquals(101, timeline().playbackCount)
        assertEquals(long, timeline().cycles)
        assertTrue(Core.undo())
        assertEquals(boundary, timeline())
    }

    @Test fun expandingTheAutomaticRangeChecksSingleKeyBatchAndPenDownBeforeTakingAnUndoSlot() {
        val long = track.copy(frames = listOf(RasterKeyframe(0), RasterKeyframe(99)), lastHold = 1)
        val repeated = listOf(AnimationCycle(0, 200, 99))
        val project = RasterTimeline(24, 0, 99, 101, listOf(long), cycles = repeated)
        assertTrue(install(project))
        assertEquals(9_900, timeline().playbackCount)
        val original = Core.info()
        val id = original.layers.first().id
        // Even when the input header suggests a narrow window, the effective
        // automatic range comes from the key table and its final hold.
        assertFalse(install(project.copy(tracks = listOf(long.copy(lastHold = 3)))))
        assertFalse(Core.editTimeline(original.revision, id, TimelineAction.Blank.code, 101, 0))
        assertFalse(Core.editTimeline(original.revision, id, TimelineAction.Hold.code, 99, 3))
        assertFalse(Core.editTimelineKeys(
            original.revision, id, TimelineBatch.AdjustExposure.code, intArrayOf(0), 2,
        ))
        assertTrue(Core.setAutoKeyframes(true))
        assertFalse(Core.beginStroke(.5f, .5f, 1f, red, 1f, Core.ROUND))
        assertEquals(original, Core.info())
        assertEquals(project, timeline())
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.seekTimeline(100))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 1f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(9_999, timeline().playbackCount)
        assertEquals(repeated, timeline().cycles)
        assertTrue(Core.undo())
        assertEquals(project.copy(current = 100), timeline())
        assertTrue(range(0, 9))
        assertTrue(Core.editTimeline(Core.info().revision, id, TimelineAction.Blank.code, 101, 0))
        val custom = timeline()
        assertFalse(range(0, 0, custom = false))
        assertEquals(custom, timeline())
        assertEquals(repeated, timeline().cycles)
    }

    @Test fun cyclesBelongToTheDocumentThroughPaintGeometryAndTrackDeletion() {
        assertTrue(install(layers = 2))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.duplicateLayer(0, "Copy"))
        assertEquals(cycles, timeline().cycles)
        assertEquals(2, timeline().tracks.size)
        assertTrue(Core.resizeCanvas(4, 2, 1, 1))
        assertTrue(Core.removeLayer(0))
        assertEquals(source, timeline())
        assertTrue(Core.removeLayer(0))
        assertNull(Core.timeline())
        assertFalse(replace(cycles))
        assertTrue(Core.undo())
        assertEquals(source, timeline())
        assertTrue(Core.redo())
        assertNull(Core.timeline())
        assertTrue(Core.undo())
        assertTrue(Core.replaceDocument(2, 1, listOf(ink), arrayOf(IntArray(2)), 0))
        assertNull(Core.timeline())
        assertFalse(replace(emptyList()))
    }

    @Test fun anActiveStrokeOrDetachedImportCannotWriteCyclesIntoTheCurrentDocument() {
        assertTrue(install())
        val original = Core.info()
        assertTrue(Core.beginStroke(.5f, .5f, 1f, blue, 1f, Core.ROUND))
        assertFalse(Core.setTimelineCycles(original.revision, emptyList()))
        Core.cancelStroke()
        assertTrue(Core.withTimelineRenderer(
            2, 1, listOf(ink), arrayOf(IntArray(2)), 0, arrayOfNulls(1),
        ) {
            assertFalse(Core.setTimelineCycles(original.revision, emptyList()))
            assertEquals(source, timeline())
        })
        assertEquals(original, Core.info())
        assertEquals(source, timeline())
    }
}
