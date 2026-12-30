// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterStoryboard
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.TimelineAction
import com.reverie.paint.studio.TimelineBatch
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.*

class DesktopTimelineStoryboardTest {
    private val root = Files.createTempDirectory("timeline-storyboard").toFile()
    private val captions = SrtStoryboard.parseImport("One\nTwo\nThree")
    private val info get() = Core.info()
    private val timeline get() = assertNotNull(Core.timeline())
    private val story get() = assertNotNull(timeline.storyboard)
    private val id get() = info.layers[assertNotNull(story.layer)].id
    private val times get() = timeline.tracks.single { it.layer == story.layer }.frames.map { it.time }
    private val ink = 0xff00dd80.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        Core.setAutoKeyframes(false)
        root.deleteRecursively()
    }

    private fun setup(cues: List<SrtCue> = captions) {
        assertTrue(Core.newDocument(8, 8, 0, "Original"))
        assertTrue(Core.importStoryboard(info.revision, "Shots", cues))
    }

    private fun key(time: Int) = IntArray(64).also { assertTrue(Core.readTimelineKey(story.layer!!, time, it)) }
    private fun batch(action: TimelineBatch, value: Int, vararg keys: Int): Boolean =
        Core.editTimelineKeys(info.revision, id, action.code, keys, value)

    private fun paint() {
        assertTrue(Core.beginStroke(3.5f, 3.5f, 1f, ink, 5f, Core.ROUND))
        assertTrue(Core.endStroke())
    }

    private fun reopen() {
        val expected = timeline
        val file = root.resolve("copy.revp")
        val saved = DocumentFiles.saveProject(file, null)
        ZipFile(file).use { zip ->
            val asset = assertNotNull(zip.getEntry("assets/" + SrtStoryboard.ASSET))
            val text = zip.getInputStream(asset).bufferedReader().use { it.readText() }
            assertEquals(story.cues, SrtStoryboard.parseStored(text))
        }
        Core.closeDocument()
        assertTrue(assertIs<OpenedDocument>(openForDisplay(saved)).writable)
        assertEquals(expected, timeline)
    }

    @Test fun anImportOnAStaticCanvasIsOneEditAndNeverOverwritesExistingArt() {
        assertTrue(Core.newDocument(8, 8, 0, "Original"))
        paint()
        val original = info
        assertTrue(Core.importStoryboard(original.revision, "Shots", captions))
        assertEquals(1, info.active)
        assertEquals(listOf("Original", "Shots"), info.layers.map { it.name })
        assertEquals(1, story.layer)
        assertEquals(listOf(0, 1, 2), times)
        assertEquals(times, story.frames)
        assertEquals(2, timeline.last)
        assertTrue(times.all { t -> key(t).all { it == 0 } })
        assertTrue(Core.undo())
        assertNull(Core.timeline())
        assertEquals(original.layers, info.layers)
        assertTrue(Core.redo())
        assertEquals(captions, story.cues)
        val first = id
        paint()
        val marked = key(0)
        assertTrue(marked.any { it != 0 })
        assertTrue(Core.importStoryboard(info.revision, "Second", captions.take(1)))
        assertNotEquals(first, id)
        assertEquals(2, timeline.tracks.size)
        assertEquals(2, story.layer)
        assertTrue(Core.undo())
        assertEquals(first, id)
        assertContentEquals(marked, key(0))
    }

    @Test fun retimeHideAndSplitKeepExistingDrawingsWithTheirCaptionsAcrossRevp() {
        setup()
        assertTrue(Core.seekTimeline(2))
        paint()
        val last = key(2)
        assertTrue(batch(TimelineBatch.Shift, 3, 1, 2))
        assertEquals(listOf(0, 4, 5), story.frames)
        assertTrue(Core.removeCaption(info.revision, 1))
        assertEquals(listOf(0, -1, 5), story.frames)
        assertTrue(Core.editCaption(info.revision, 0, "左", "右"))
        val edited = story
        assertEquals(listOf("左", "右", "Two", "Three"), edited.cues.map { it.text })
        assertEquals(listOf(0, 5, -1, 6), edited.frames)
        assertEquals(listOf(0, 1, 3), edited.visibleIndices)
        assertEquals(5, timeline.current)
        assertContentEquals(last, key(6))
        assertTrue(key(5).all { it == 0 })
        assertTrue(Core.undo())
        assertEquals(listOf(0, -1, 5), story.frames)
        assertContentEquals(last, key(5))
        assertTrue(Core.redo())
        assertEquals(edited, story)
        assertTrue(Core.editCaption(info.revision, 1, "修订\n镜头 🖌"))
        reopen()
        assertEquals("修订\n镜头 🖌", story.cues[1].text)
        assertEquals(edited.frames, story.frames)
        assertContentEquals(last, key(6))
    }

    @Test fun manualDrawingOnHeldShotsCannotAccidentallySplitOrReorderTheScript() {
        setup()
        assertTrue(Core.setAutoKeyframes(true))
        assertTrue(batch(TimelineBatch.SetDuration, 3, 0, 1, 2))
        assertEquals(listOf(0, 3, 6), story.frames)
        assertTrue(Core.seekTimeline(1))
        paint()
        assertTrue(key(0).any { it != 0 })
        assertEquals(listOf(0, 3, 6), times)
        assertTrue(Core.editTimeline(info.revision, id, TimelineAction.Move.code, 3, 4))
        assertEquals(listOf(0, 4, 6), story.frames)
        val before = timeline
        assertFalse(Core.editTimeline(info.revision, id, TimelineAction.Move.code, 4, 7))
        assertFalse(batch(TimelineBatch.SetDuration, 8, 0, 4))
        assertFalse(batch(TimelineBatch.Clear, 0, 1))
        assertFalse(batch(TimelineBatch.Delete, 0, 4))
        assertFalse(Core.editTimeline(info.revision, id, TimelineAction.Blank.code, 2, 0))
        assertFalse(Core.editTimeline(info.revision, id, TimelineAction.Remove.code, 4, 0))
        assertEquals(-1, Core.beginTimelineMedia(info.revision, id, 1, timeline.fps))
        assertFalse(Core.generateInbetween(info.revision, id, 0, 4, 2, .5f, ink))
        assertEquals(before, timeline)
    }

    @Test fun aDetachedReferenceSurvivesDeletingItsLayerButNeverLosesTheLastTimeline() {
        setup()
        assertFalse(Core.removeLayer(1))
        assertEquals(1, story.layer)
        val other = info.layers.first().id
        assertTrue(Core.editTimeline(info.revision, other, TimelineAction.Enable.code, 0, 0))
        assertTrue(Core.moveLayer(1, 0))
        assertEquals(0, story.layer)
        assertTrue(Core.removeLayer(0))
        assertNull(story.layer)
        assertEquals(captions, story.cues)
        assertTrue(story.shots(timeline).isEmpty())
        assertFalse(Core.editCaption(info.revision, 1, "Lost"))
        assertTrue(Core.undo())
        assertEquals(0, story.layer)
        assertTrue(Core.redo())
        reopen()
        assertNull(story.layer)
    }

    @Test fun lastDeletionKeepsAHiddenRecordAndClearOnlyRemovesTheReference() {
        setup(captions.take(1))
        paint()
        val pixels = key(0)
        assertFalse(Core.setTimelineStatic(info.revision, id, true, true))
        assertTrue(Core.removeCaption(info.revision, 0))
        assertEquals(listOf(-1), story.frames)
        assertTrue(story.visibleIndices.isEmpty())
        assertTrue(key(0).all { it == 0 })
        assertFalse(Core.removeCaption(info.revision, 0))
        assertTrue(Core.undo())
        assertContentEquals(pixels, key(0))
        assertTrue(Core.clearStoryboard(info.revision))
        assertNull(timeline.storyboard)
        assertEquals(1, timeline.tracks.size)
        val actual = IntArray(64)
        assertTrue(Core.readTimelineKey(1, 0, actual))
        assertContentEquals(pixels, actual)
        assertTrue(Core.undo())
        assertEquals(listOf(0), story.frames)
    }

    @Test fun staleLockedAndInvalidCaptionsLeaveHistoryAndMappingsIntact() {
        setup()
        val stale = info.revision
        assertTrue(Core.editCaption(stale, 0, "Next"))
        assertFalse(Core.removeCaption(stale, 0))
        assertFalse(Core.editCaption(stale, 0, "Lost"))
        assertTrue(Core.setLayerLocked(1, true))
        assertFalse(Core.editCaption(info.revision, 1, "Lost"))
        assertFalse(Core.removeCaption(info.revision, 1))
        assertTrue(Core.undo())
        val previous = timeline
        assertFalse(Core.editCaption(info.revision, 0, "a\n\nb"))
        assertFalse(Core.importStoryboard(info.revision, "Shots", listOf(SrtCue(20, 10, "x"))))
        assertEquals(previous, timeline)
        assertTrue(Core.redo())
        assertTrue(info.layers[1].locked)
    }

    @Test fun stagedImportOwnsTheScriptBeforeCallbacksAndRejectsInvalidLayersAtomically() {
        val cues = captions.toMutableList()
        val times = mutableListOf(0, 1, 2)
        val original = RasterStoryboard(cues, times, 12, 0, true)
        val track = RasterTrack(0, times.map { RasterKeyframe(it) })
        fun install(script: RasterStoryboard, before: () -> Unit = {}) = Core.replaceTimeline(
            8, 8, listOf(LayerInfo(0, "Shots", true, 255)), arrayOf(IntArray(64)), 0, arrayOfNulls(1),
            emptyList(), emptyArray(), RasterTimeline(12, 0, 2, 0, listOf(track), storyboard = script),
            { IntArray(64) }, before,
        )
        assertTrue(install(original) { cues.clear(); times.clear() })
        assertEquals(captions, story.cues)
        assertEquals(listOf(0, 1, 2), story.frames)
        val before = timeline
        assertFalse(install(story.copy(layer = 1)))
        assertFalse(install(story.copy(frames = listOf(0, 1, 1))))
        assertEquals(before, timeline)
        assertTrue(install(story.copy(singleFrame = false, frames = emptyList())))
        assertTrue(Core.editCaption(info.revision, 0, "Timed"))
        assertFalse(Core.editCaption(info.revision, 0, "No", "Split"))
        assertFalse(Core.removeCaption(info.revision, 0))
        assertEquals("Timed", story.cues[0].text)
    }

    @Test fun fileAndClipboardDecodingShareLimitsAndDetectVersionChanges() {
        val file = root.resolve("短片 01.SRT")
        val srt = "1\r\n00:00:01,000 --> 00:00:02,000\r\n字幕"
        file.writeBytes(srt.toByteArray(Charsets.UTF_16))
        val source = FileVersion.observe(file)
        assertEquals(listOf(SrtCue(1000, 2000, "字幕")), readStoryboard(source, null))
        file.appendText("changed")
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> { readStoryboard(source, null) }.issue)
        assertEquals(captions, readStoryboard(null, "One\nTwo\nThree"))
        file.writeBytes(ByteArray(SrtStoryboard.MAX_BYTES + 1))
        val error = assertFailsWith<SrtImportException> { readStoryboard(FileVersion.observe(file), null) }
        assertEquals(SrtImportException.Reason.TOO_LARGE, error.reason)
    }
}
