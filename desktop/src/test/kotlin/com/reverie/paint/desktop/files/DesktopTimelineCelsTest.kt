// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterStoryboard
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.TimelineAction
import com.reverie.paint.studio.TimelineBatch
import kotlin.test.*

class DesktopTimelineCelsTest {
    private val info get() = Core.info()
    private val timeline get() = assertNotNull(Core.timeline())
    private val id get() = info.layers[info.active].id
    private val ink = 0xff00aaff.toInt()
    private val dark = 0xff220033.toInt()
    private fun times(row: Int) = timeline.tracks.single { it.layer == row }.frames.map { it.time }
    private fun key(row: Int, time: Int) = IntArray(100).also { assertTrue(Core.readTimelineKey(row, time, it)) }

    @AfterTest fun close() {
        Core.closeDocument()
        Core.setAutoKeyframes(false)
    }

    private fun start(x: Float = 3f, color: Int = ink) = Core.beginStroke(x, 3f, 1f, color, 4f, Core.ROUND)
    private fun paint(x: Float = 3f, color: Int = ink) {
        assertTrue(start(x, color))
        assertTrue(Core.endStroke())
    }

    private fun setup() {
        assertTrue(Core.newDocument(10, 10, 0))
        paint(7f, dark)
        val cues = SrtStoryboard.parseImport("A\nB\nC")
        assertTrue(Core.importStoryboard(info.revision, "Cues", cues))
        assertTrue(Core.editTimelineKeys(info.revision, id, TimelineBatch.SetDuration.code, intArrayOf(0, 1, 2), 3))
        assertEquals(listOf(0, 3, 6), times(1))
        assertTrue(Core.seekTimeline(4))
    }

    @Test fun auxiliaryStrokeSplitsAroundTheEntireShotWithoutLeakingOrDestroyingHeldArt() {
        setup()
        val story = timeline.storyboard
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setAutoKeyframes(false))
        val before = info.revision
        assertTrue(start())
        Core.cancelStroke()
        assertEquals(before, info.revision)
        assertEquals(1, timeline.tracks.size)
        paint()
        assertEquals(listOf(0, 3, 6), times(0))
        assertContentEquals(key(0, 0), key(0, 6))
        assertEquals(dark, key(0, 3)[37])
        assertEquals(ink, key(0, 3)[33])
        assertEquals(0, key(0, 6)[33])
        assertEquals(story, timeline.storyboard)
        assertTrue(Core.undo())
        assertEquals(1, timeline.tracks.size)
        assertTrue(Core.redo())
        assertEquals(ink, key(0, 3)[33])
        assertTrue(Core.setAutoKeyframes(true))
        paint(5f)
        assertEquals(listOf(0, 3, 6), times(0))
        assertContentEquals(key(0, 0), key(0, 6))
    }

    @Test fun fittedFallbackCommitsAStagedCellOnlyOnceAndThePrimaryStillOwnsItsTiming() {
        setup()
        paint()
        val before = timeline
        val marked = key(1, 3)
        assertTrue(Core.selectLayer(0))
        assertTrue(start())
        assertTrue(Core.stashFreehand())
        assertTrue(Core.restoreFreehand())
        assertEquals(ink, key(0, 3)[33])
        assertTrue(Core.undo())
        assertEquals(before, timeline)
        assertContentEquals(marked, key(1, 3))
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.deleteExposure(info.revision, id))
        assertEquals(before, timeline)
        assertTrue(key(1, 3).all { it == 0 })
        assertEquals(2, info.layers.size)
        assertTrue(Core.undo())
        assertContentEquals(marked, key(1, 3))
    }

    @Test fun thePanelDeletesAHeldKeyAndResetsTheFormerTailButNeverDropsTheOnlyTrack() {
        assertTrue(Core.newDocument(10, 10, 0))
        assertTrue(Core.editTimeline(info.revision, id, TimelineAction.Enable.code, 0, 0))
        paint()
        val first = key(0, 0)
        assertTrue(Core.editTimeline(info.revision, id, TimelineAction.Blank.code, 3, 0))
        paint(7f)
        val tail = key(0, 3)
        assertTrue(Core.editTimeline(info.revision, id, TimelineAction.Hold.code, 3, 7))
        assertTrue(Core.seekTimeline(6))
        assertTrue(Core.deleteExposure(info.revision, id))
        assertEquals(listOf(0), times(0))
        assertEquals(0, timeline.current)
        assertEquals(1, timeline.tracks.single().lastHold)
        assertContentEquals(first, key(0, 0))
        assertTrue(Core.undo())
        assertContentEquals(tail, key(0, 3))
        assertEquals(7, timeline.tracks.single().lastHold)
        assertEquals(6, timeline.current)
        assertTrue(Core.redo())
        assertTrue(Core.deleteExposure(info.revision, id))
        assertTrue(key(0, 0).all { it == 0 })
        assertEquals(1, info.layers.size)
        assertTrue(Core.undo())
        assertContentEquals(first, key(0, 0))
    }

    @Test fun ordinaryNewLayersImportsAndStaticMarkersFollowTheCurrentShot() {
        setup()
        assertTrue(Core.addLayer("Foreground"))
        assertEquals(listOf(3), times(2))
        assertTrue(Core.setTimelineStatic(info.revision, id, true, true))
        paint()
        assertEquals(listOf(3), times(2))
        assertFalse(Core.deleteExposure(info.revision, id))
        val foreground = id
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.addLayer("Middle"))
        assertEquals(listOf(3), times(2))
        paint()
        assertEquals(listOf(3, 6), times(2))
        assertTrue(key(2, 6).all { it == 0 })
        assertEquals(foreground, info.layers[timeline.foregroundLayer!!].id)
        val original = timeline
        assertTrue(Core.importLayer("Picture", IntArray(100) { dark }, 10, 10, 0, 0))
        assertEquals(listOf(3, 6), times(3))
        assertTrue(key(3, 3).all { it == dark })
        assertTrue(key(3, 6).all { it == 0 })
        assertTrue(Core.undo())
        assertEquals(original, timeline)
    }

    @Test fun insertingAboveACollapsedGroupInitializesASiblingAtTheShotStart() {
        setup()
        assertTrue(Core.editBranches(1, intArrayOf(), NodeAction.Group, name = "Empty"))
        assertFalse(Core.editNode(1, NodeAction.AddPaintAbove, name = "Not a group"))
        assertTrue(Core.editNode(2, NodeAction.AddPaintAbove, name = "Outside"))
        assertEquals(0, info.layers[3].node.depth)
        assertEquals(listOf(3), times(3))
        paint()
        assertEquals(listOf(3, 6), times(3))
        assertTrue(key(3, 6).all { it == 0 })
        assertTrue(Core.undo())
        assertEquals(listOf(3), times(3))
        assertTrue(Core.undo())
        assertEquals(3, info.layers.size)
    }

    @Test fun legacyMillisecondsUseTheirImportedRateAndDoNotBleedIntoTheNextShot() {
        val cues = listOf(SrtCue(0, 500, "A"), SrtCue(500, 1250, "B"))
        val board = RasterStoryboard(cues, emptyList(), 8, 0, false)
        val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(4)), 6)
        val rows = listOf(LayerInfo(0, "Shots", true, 255), LayerInfo(0, "Notes", true, 255))
        assertTrue(Core.replaceTimeline(
            10, 10, rows, Array(2) { IntArray(100) }, 1, arrayOfNulls(2), emptyList(), emptyArray(),
            RasterTimeline(24, 0, 9, 6, listOf(track), storyboard = board), { IntArray(100) },
        ))
        paint()
        assertEquals(listOf(0, 4, 10), times(1))
        assertEquals(board, timeline.storyboard)
        assertEquals(ink, key(1, 4)[33])
        assertEquals(0, key(1, 10)[33])
    }

    @Test fun lockedMissingAndStaleSourcesNeverFallBackToAnEntireLayerDeletion() {
        setup()
        val old = info.revision
        assertTrue(Core.addLayer("Temporary"))
        assertFalse(Core.deleteExposure(old, id))
        assertFalse(Core.deleteExposure(info.revision, Long.MAX_VALUE))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.deleteExposure(info.revision, id))
        assertEquals(3, info.layers.size)
        assertTrue(Core.setLayerLocked(2, false))
        assertTrue(Core.seekTimeline(1))
        assertTrue(Core.setAutoKeyframes(false))
        paint()
        assertEquals(listOf(0, 3), times(2))
        assertTrue(key(2, 3).all { it == 0 })
        assertEquals(ink, key(2, 0)[33])
    }
}
