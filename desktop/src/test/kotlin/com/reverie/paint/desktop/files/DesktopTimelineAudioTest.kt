// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AudioClip
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.TimelineAction
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.*

/** Mono impulses with deliberately different content under the same filename. */
internal fun cueWave(level: Short = 27000, size: Int = 8001): ByteArray {
    val data = ByteBuffer.allocate(44 + size * 2).order(ByteOrder.LITTLE_ENDIAN)
    data.put("RIFF".encodeToByteArray()).putInt(data.capacity() - 8).put("WAVEfmt ".encodeToByteArray())
    data.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
    data.put("data".encodeToByteArray()).putInt(size * 2)
    data.putShort(44, level).putShort(44 + (size - 1) * 2, level)
    return data.array()
}

class DesktopTimelineAudioTest {
    private val root = Files.createTempDirectory("clip-").toFile()
    private val first = RasterAudioClip(AudioClip("Pulse.WAV", 0, 13), RasterAudioSource(cueWave()))
    private val second = RasterAudioClip(AudioClip("Rec.wav", 7, 5, 15, 4, true, .25f), RasterAudioSource(cueWave(5000)))
    private val current get() = assertNotNull(Core.timeline())
    private val revision get() = Core.info().revision

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun begin() {
        assertTrue(Core.newDocument(16, 16, 0))
        val id = Core.info().layers.single().id
        assertTrue(Core.editTimeline(revision, id, TimelineAction.Enable.code, 0, 0))
        assertTrue(Core.editTimeline(revision, id, TimelineAction.Hold.code, 0, 12))
    }

    @Test fun importUsesFrameZeroAndChecksBothFileIdentityAndTheSourceDuration() {
        begin()
        assertTrue(Core.seekTimeline(5))
        val file = root.resolve(first.clip.name)
        file.writeBytes(first.source.copyBytes())
        val version = FileVersion.observe(file)
        val before = revision
        val loaded = readTimelineRecording(version, current, TimelineTask())
        assertEquals(first.copy(clip = first.clip.copy(durationFrames = current.fps + 1,
            sourceDurationFrames = current.fps + 1)), loaded.asset)
        assertEquals(0, loaded.asset.clip.startFrame)
        assertTrue(Core.addTimelineAudio(before, loaded.asset))
        assertEquals(5, current.current)
        val other = readTimelineRecording(version, current, TimelineTask(), mapOf(first.source to loaded.decoded))
        assertSame(loaded.decoded, other.decoded)
        assertNotEquals(first.clip.name.lowercase(), other.asset.clip.name.lowercase())
        assertTrue(Core.addTimelineAudio(revision, other.asset))
        assertFalse(Core.addTimelineAudio(before, second))
        val snapshot = Core.info()
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            readTimelineRecording(version, current, TimelineTask())
        }.issue)
        assertFailsWith<FileFailure> { readTimelineRecording(FileVersion.observe(file), current, TimelineTask()) }
        file.writeBytes(cueWave())
        val task = TimelineTask { step, _ -> if (step == 1) throw TimelineCancelled() }
        assertIs<TimelineCancelled>(assertFailsWith<FileFailure> {
            readTimelineRecording(FileVersion.observe(file), current, task)
        }.cause)
        assertEquals(snapshot, Core.info())
    }

    @Test fun paintingSeekingAndUndoKeepIndependentSourceBytesAndTiming() {
        begin()
        assertTrue(Core.addTimelineAudio(revision, first))
        assertTrue(Core.addTimelineAudio(revision, second))
        val initial = current.audio
        val change = first.clip.copy(startFrame = 2, durationFrames = 7, trimOffsetFrames = 3, volume = .35f)
        assertTrue(Core.setTimelineAudio(revision, listOf(change, second.clip)))
        val edited = current.audio
        assertSame(initial[0].source, edited[0].source)
        assertSame(initial[1].source, edited[1].source)
        assertTrue(Core.seekTimeline(3))
        assertTrue(Core.beginStroke(3f, 3f, 1f, -1, 2f, Core.ROUND))
        assertFalse(Core.setTimelineAudio(revision, emptyList()))
        assertTrue(Core.endStroke())
        assertSame(edited, current.audio)
        assertTrue(Core.setTimelineAudio(revision, listOf(second.clip)))
        assertEquals(listOf(second), current.audio)
        assertTrue(Core.setTimelineAudio(revision, emptyList()))
        assertTrue(current.audio.isEmpty())
        assertTrue(Core.undo())
        assertEquals(listOf(second), current.audio)
        assertTrue(Core.undo())
        assertEquals(edited, current.audio)
        assertTrue(Core.undo())
        assertEquals(edited, current.audio)
        assertTrue(Core.undo())
        assertEquals(initial, current.audio)
        assertTrue(Core.redo())
        assertEquals(edited, current.audio)
        edited.first().source.copyBytes().fill(0)
        assertContentEquals(cueWave(), current.audio.first().source.copyBytes())
    }

    @Test fun editingCannotReorderRenameReplaceOrGrowTheSourceAndCannotDropTheLastTrack() {
        begin()
        assertTrue(Core.addLayer("B"))
        assertTrue(Core.addTimelineAudio(revision, first))
        val stale = revision
        assertTrue(Core.addTimelineAudio(revision, second))
        val snapshot = Core.info()
        assertFalse(Core.addTimelineAudio(revision, first.copy(clip = first.clip.copy(name = "pulse.wav"))))
        assertFalse(Core.setTimelineAudio(stale, listOf(first.clip)))
        assertFalse(Core.setTimelineAudio(revision, listOf(second.clip, first.clip)))
        assertFalse(Core.setTimelineAudio(revision, listOf(first.clip, first.clip)))
        for (invalid in listOf(first.clip.copy(name = "Lost.wav"), first.clip.copy(sourceDurationFrames = 14),
            first.clip.copy(trimOffsetFrames = 1), first.clip.copy(volume = Float.NaN))) {
            assertFalse(Core.setTimelineAudio(revision, listOf(invalid)))
        }
        assertEquals(snapshot, Core.info())
        assertTrue(Core.removeLayer(1))
        assertTrue(Core.editNode(0, NodeAction.AddFill, -1, "Fill"))
        assertFalse(Core.removeLayer(0))
        assertEquals(listOf(first, second), current.audio)
        assertTrue(Core.setTimelineAudio(revision, emptyList()))
        assertTrue(Core.removeLayer(0))
        assertNull(Core.timeline())
    }

    @Test fun storyboardAndAudioSurviveAnEditableArchiveAndASecondSave() {
        begin()
        assertTrue(Core.importStoryboard(revision, "Scenes", SrtStoryboard.parseImport("A\nB")))
        assertTrue(Core.addTimelineAudio(revision, first))
        assertTrue(Core.addTimelineAudio(revision, second))
        val expected = current
        repeat(2) { pass ->
            val file = root.resolve("saved-$pass.revp")
            val version = DocumentFiles.saveProject(file, null)
            ZipFile(file).use { archive ->
                fun asset(key: String) = archive.getInputStream(archive.getEntry("assets/$key")).use { it.readBytes() }
                assertContentEquals(first.source.copyBytes(), asset(first.clip.name))
                assertContentEquals(second.source.copyBytes(), asset(second.clip.name))
                assertEquals(expected.audio.map { it.clip },
                    AnimationAudioClips.decode(asset(AnimationAudioClips.ASSET).decodeToString()))
            }
            Core.closeDocument()
            assertTrue(assertIs<OpenedDocument>(openForDisplay(version)).writable)
            assertEquals(expected.audio, current.audio)
            assertEquals(expected.storyboard, current.storyboard)
        }
    }

    @Test fun stagedReplacementFreezesInputsAndTheCacheCannotCrossDocuments() {
        begin()
        assertTrue(Core.addTimelineAudio(revision, first))
        fun replace(clips: MutableList<RasterAudioClip>) = Core.replaceTimeline(
            16, 16, listOf(LayerInfo(0, "Track", true, 255)), arrayOf(IntArray(256)), 0, arrayOfNulls(1),
            emptyList(), emptyArray(), current.copy(audio = clips), { IntArray(256) },
        ) { clips.clear() }
        val original = Core.info()
        assertFalse(replace(mutableListOf(first, first)))
        assertEquals(original, Core.info())
        val alternative = first.copy(source = second.source)
        assertTrue(replace(mutableListOf(alternative)))
        assertEquals(listOf(alternative), current.audio)
        assertEquals(0, Core.info().undoCount)
        assertTrue(replace(mutableListOf(first)))
        assertEquals(listOf(first), current.audio)
    }
}
