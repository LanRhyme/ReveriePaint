// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.studio.TimelineBatch
import com.reverie.paint.studio.TimelineBatch.*
import kotlin.test.*

class DesktopTimelineBatchTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val yellow = 0xffffff00.toInt()
    private val black = 0xff000000.toInt()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val colors = mapOf(2 to red, 5 to blue, 9 to green, 14 to yellow)
    private val frames = colors.keys.mapIndexed { i, t -> RasterKeyframe(t, tag = (i + 1) % 4) }
    private val track = RasterTrack(0, frames, lastHold = 4, onion = true)
    private val animation = RasterTimeline(24, 2, 17, 5, listOf(track))

    @AfterTest fun close() = Core.closeDocument()

    private fun solid(color: Int) = IntArray(3) { color }

    private fun install(second: Boolean = false, timeline: RasterTimeline = animation) {
        val layers = if (second) listOf(ink, ink.copy(name = "Other")) else listOf(ink)
        val pixels = if (second) arrayOf(solid(blue), solid(black)) else arrayOf(solid(blue))
        assertTrue(Core.replaceTimeline(
            3, 1, layers, pixels, 0, arrayOfNulls(layers.size), emptyList(), emptyArray(), timeline,
            read = { solid(colors.getValue(it.time)) },
        ))
    }

    private fun batch(action: TimelineBatch, vararg times: Int, value: Int = 0, layer: Int = 0): Boolean {
        val doc = Core.info()
        return Core.editTimelineKeys(doc.revision, doc.layers[layer].id, action.code, times, value)
    }

    private fun timeline() = assertNotNull(Core.timeline())
    private fun times(layer: Int = 0) = timeline().tracks.single { it.layer == layer }.frames.map { it.time }
    private fun expect(time: Int, color: Int, layer: Int = 0) {
        val actual = IntArray(3)
        assertTrue(Core.readTimelineKey(layer, time, actual))
        assertContentEquals(solid(color), actual)
    }

    private fun expectTrack(vararg times: Int, hold: Int = 4) {
        val result = timeline().tracks.single()
        assertEquals(times.toList(), result.frames.map { it.time })
        assertEquals(hold, result.lastHold)
        assertTrue(result.onion)
        assertEquals(frames.map { it.tag }, result.frames.map { it.tag })
        times.forEachIndexed { i, t -> expect(t, colors.getValue(frames[i].time)) }
    }

    private fun singleStep(change: () -> Boolean) {
        val before = Core.info()
        val original = timeline()
        assertTrue(change())
        val after = Core.info()
        val result = timeline()
        assertEquals(before.undoCount + 1, after.undoCount)
        assertNotEquals(before.revision, after.revision)
        assertTrue(Core.undo())
        assertEquals(original, timeline())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(result, timeline())
        assertEquals(after, Core.info())
    }

    @Test fun clearProtectsTheFollowingHoldButNeverExtendsTheLastKey() {
        install()
        singleStep { batch(Clear, 5) }
        assertEquals(listOf(2, 5, 6, 9, 14), times())
        expect(5, 0)
        expect(6, blue)
        assertEquals(0, Core.pick(0, 0))
        assertTrue(Core.seekTimeline(8))
        assertEquals(blue, Core.pick(0, 0))
        singleStep { batch(Clear, 11) }
        expect(9, green)
        expect(11, 0)
        expect(12, green)
        singleStep { batch(Clear, 14) }
        expect(14, 0)
        assertEquals(14, times().last())
        assertEquals(17, timeline().last)
        val unchanged = Core.info()
        assertTrue(batch(Clear, 14))
        assertEquals(unchanged, Core.info())
    }

    @Test fun clipboardSurvivesSourceEditsDeletionAndUndoAndCanEnableOrReplaceAnotherTrack() {
        install(second = true)
        assertFalse(Core.hasTimelineClipboard())
        assertTrue(Core.renameLayer(0, "Future"))
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(batch(Copy, 5))
        assertTrue(Core.hasTimelineClipboard())
        assertEquals(before, Core.info())
        assertTrue(Core.fill(0, 0, yellow))
        expect(5, yellow)
        singleStep { batch(Paste, 7, layer = 1) }
        assertEquals(listOf(0, 7), times(1))
        assertEquals(2, timeline().tracks.last().frames.last().tag)
        expect(0, black, layer = 1)
        expect(7, blue, layer = 1)
        assertTrue(Core.removeLayer(0))
        assertTrue(Core.hasTimelineClipboard())
        singleStep { batch(Paste, 0) }
        expect(0, blue)
        assertTrue(Core.undo())
        expect(0, black)
        assertTrue(Core.redo())
        assertTrue(Core.fill(0, 0, green))
        expect(0, green)
        expect(7, blue)
        singleStep { batch(Paste, 8) }
        expect(8, blue)
    }

    @Test fun clipboardIsDocumentLocalAndRefusesIncompatibleCanvasDimensions() {
        install()
        assertTrue(batch(Copy, 2))
        assertTrue(Core.resizeCanvas(4, 1, 0, 0))
        val resized = Core.info()
        assertFalse(Core.hasTimelineClipboard())
        assertFalse(batch(Paste, 5))
        assertEquals(resized, Core.info())
        assertTrue(Core.undo())
        assertTrue(Core.hasTimelineClipboard())
        assertFalse(Core.replaceTimeline(
            3, 1, listOf(ink), arrayOf(solid(red)), 0, arrayOfNulls(1), emptyList(), emptyArray(), animation,
            read = { intArrayOf(red) },
        ))
        assertTrue(batch(Paste, 6))
        expect(6, red)
        install()
        assertFalse(Core.hasTimelineClipboard())
        assertFalse(batch(Paste, 6))
        assertTrue(batch(Copy, 9))
        Core.closeDocument()
        assertFalse(Core.hasTimelineClipboard())
    }

    @Test fun cutAndDeleteAllLeaveAnUndoableBlankAtTheFirstKey() {
        install()
        singleStep { batch(Cut, 5) }
        assertEquals(listOf(2, 9, 14), times())
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.hasTimelineClipboard())
        singleStep { batch(Delete, 2, 9, 14) }
        assertEquals(listOf(2), times())
        assertEquals(1, timeline().tracks.single().lastHold)
        assertEquals(2, timeline().current)
        expect(2, 0)
        singleStep { batch(Paste, 2) }
        expect(2, blue)
        singleStep { batch(Cut, 2) }
        assertEquals(listOf(2), times())
        expect(2, 0)
        assertTrue(batch(Paste, 4))
        expect(4, blue)
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        expect(2, blue)
        assertTrue(Core.hasTimelineClipboard())
    }

    @Test fun shiftingPastNeighboursPushesThemInOrderAndRetainsTagsAndImages() {
        install()
        singleStep { batch(Shift, 2, 9, value = 5) }
        expectTrack(7, 8, 14, 15)
        assertEquals(0, Core.pick(0, 0))
        singleStep { batch(Shift, 8, 15, value = -7) }
        expectTrack(0, 1, 7, 8)
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(animation, timeline())
        expectTrack(2, 5, 9, 14)
    }

    @Test fun duplicateInsertsTheSelectedSpacingAndMovesTheTailWithoutSharingFutureEdits() {
        install()
        singleStep { batch(Duplicate, 2, 9) }
        assertEquals(listOf(2, 5, 9, 14, 21, 26), times())
        assertEquals(listOf(1, 2, 3, 1, 3, 0), timeline().tracks.single().frames.map { it.tag })
        expect(14, red)
        expect(21, green)
        expect(26, yellow)
        assertTrue(Core.seekTimeline(14))
        assertTrue(Core.fill(0, 0, blue))
        expect(14, blue)
        expect(2, red)
        singleStep { batch(Duplicate, 26) }
        expect(27, yellow)
        assertEquals(30, timeline().last)
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        expect(14, red)
        assertTrue(Core.undo())
        expect(14, yellow)
    }

    @Test fun exposureAdjustmentsAccumulateIncludingTheLastHoldAndNeverShrinkBelowOne() {
        install()
        singleStep { batch(AdjustExposure, 2, 9, 14, value = 2) }
        expectTrack(2, 7, 11, 18, hold = 6)
        assertEquals(23, timeline().last)
        singleStep { batch(AdjustExposure, 2, 11, 18, value = -50) }
        expectTrack(2, 3, 7, 8, hold = 1)
        assertEquals(8, timeline().last)
        val saturated = Core.info()
        assertTrue(batch(AdjustExposure, 2, 7, 8, value = -1))
        assertEquals(saturated, Core.info())
    }

    @Test fun fixedSpacingRejectsAnOccupiedDestinationAndPreservesCustomPlayback() {
        val custom = animation.copy(first = 4, last = 6, customRange = true)
        install(timeline = custom)
        val original = Core.info()
        assertFalse(batch(SetDuration, 2, 9, value = 12))
        assertEquals(original, Core.info())
        assertEquals(custom, timeline())
        singleStep { batch(SetDuration, 2, 9, value = 10) }
        expectTrack(2, 8, 12, 14)
        singleStep { batch(SetDuration, 2, 8, 12, 14, value = 3) }
        expectTrack(2, 5, 8, 11)
        assertEquals(4..6, timeline().let { it.first..it.last })
        assertTrue(timeline().customRange)
    }

    @Test fun rippleDeletionClosesTheGapAndRippleDurationMovesOnlyLaterKeys() {
        install()
        singleStep { batch(RippleDelete, 5) }
        assertEquals(listOf(2, 5, 10), times())
        expect(5, green)
        expect(10, yellow)
        assertEquals(green, Core.pick(0, 0))
        singleStep { batch(RippleDuration, 5, value = 2) }
        assertEquals(listOf(2, 5, 7), times())
        expect(7, yellow)
        singleStep { batch(RippleDuration, 7, value = 6) }
        assertEquals(12, timeline().last)
        assertTrue(Core.seekTimeline(13))
        singleStep { batch(RippleDelete, 7) }
        assertEquals(listOf(2, 5), times())
        assertEquals(5, timeline().current)
        assertEquals(1, timeline().tracks.single().lastHold)
        assertTrue(Core.undo())
        assertEquals(6, timeline().tracks.single().lastHold)
        assertEquals(13, timeline().current)
    }

    @Test fun staleIdsBadSelectionsOverflowAndLockedTargetsLeaveDocumentAndClipboardUntouched() {
        install(second = true)
        assertTrue(batch(Copy, 2))
        val before = Core.info()
        val id = before.layers.first().id
        assertFalse(Core.editTimelineKeys(before.revision - 1, id, Cut.code, intArrayOf(5), 0))
        assertFalse(Core.editTimelineKeys(before.revision, -1, Clear.code, intArrayOf(5), 0))
        assertFalse(Core.editTimelineKeys(before.revision, id, 99, intArrayOf(5), 0))
        assertFalse(Core.editTimelineKeys(before.revision, id, Delete.code, IntArray(4097) { it }, 0))
        assertFalse(batch(Copy, 6))
        assertFalse(batch(Cut, 5, 9))
        assertFalse(batch(Delete))
        assertFalse(batch(Delete, 2, 9, 5))
        assertFalse(batch(Delete, 5, 5))
        assertFalse(batch(Delete, 2, 6, 9))
        assertFalse(batch(Shift, 2, value = -3))
        assertFalse(batch(Shift, 14, value = Int.MAX_VALUE))
        assertFalse(batch(AdjustExposure, 2, value = Int.MIN_VALUE))
        assertFalse(batch(AdjustExposure, 14, value = 10_000))
        assertFalse(batch(SetDuration, 2, value = 1))
        assertFalse(batch(SetDuration, 2, 5, 9, 14, value = 10_000))
        assertFalse(batch(RippleDuration, 9, value = 0))
        assertFalse(batch(Paste, 1_000_001))
        assertFalse(batch(Paste, 10_001))
        assertEquals(before, Core.info())
        assertEquals(animation, timeline())
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(batch(Cut, 5))
        assertFalse(batch(Paste, 9))
        assertTrue(batch(Paste, 0, layer = 1))
        expect(0, red, layer = 1)
        assertTrue(batch(Copy, 5))
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        assertFalse(batch(Clear, 2))
        assertTrue(Core.setLayerVisible(0, true))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertFalse(batch(Copy, 9))
        assertFalse(batch(Clear, 2))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.seekTimeline(2))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, blue, 1f, Core.ROUND))
        assertFalse(batch(Cut, 2))
        Core.cancelStroke()
        assertTrue(batch(Paste, 1, layer = 1))
        expect(1, blue, layer = 1)
    }
}
