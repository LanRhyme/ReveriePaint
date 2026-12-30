// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.RasterSelection
import com.reverie.paint.document.readEntry
import com.reverie.paint.document.revpFramePath
import com.reverie.paint.document.selectionPath
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode
import java.nio.file.Files
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.*

/** Real Android archive -> editable native copy -> desktop REVP -> native document and recovery. */
class RevpAnimationProjectTest {
    private val root = Files.createTempDirectory("动画工程-").toFile()
    private val android = root.resolve("原件.revp")
    private val desktop = root.resolve("副本.revp")
    private val metadata = RasterMetadata(254, 1700000000000L, 13, 42L, pigmentMixing = true)
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()
    private val yellow = 0xffffff00.toInt()
    private val mask = intArrayOf(-1, 0xff000000.toInt())

    @AfterTest fun cleanup() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun preview(): TimelineSource {
        writeAndroidTimeline(android)
        return assertIs<TimelineSource>(openForDisplay(FileVersion.observe(android)))
    }

    private fun edit(source: TimelineSource = preview()) {
        assertTrue(source.canEditCopy)
        val result = assertIs<OpenedDocument>(openForDisplay(source.version, editCopy = source))
        assertFalse(result.writable)
    }

    private fun reopen(version: FileVersion, recovery: Boolean = false): OpenedDocument {
        val result = assertIs<OpenedDocument>(openForDisplay(version, recovery = recovery))
        assertTrue(result.writable)
        return result
    }

    private fun layer(index: Int, mask: Boolean = false) =
        IntArray(2).also { assertTrue(Core.readLayer(index, it, mask)) }

    private fun key(index: Int, time: Int) =
        IntArray(2).also { assertTrue(Core.readTimelineKey(index, time, it)) }

    private fun projection(time: Int) =
        IntArray(2).also { assertTrue(Core.renderTimelineAt(time, it, 2, 1)) }

    private fun storeSelections() {
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.saveSelection("left", "Local", Core.info().layers[1].id))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        assertTrue(Core.saveSelection("right", "Global"))
    }

    private fun checkSelections() {
        assertEquals(
            listOf(RasterSelection("left", "Local", 1), RasterSelection("right", "Global")), Core.storedSelections(),
        )
        assertContentEquals(byteArrayOf(-1, 0), Core.storedSelectionMask("left"))
        assertContentEquals(byteArrayOf(0, -1), Core.storedSelectionMask("right"))
    }

    @Test fun editableCopyBindsEveryTrackAndRetainsThePlayheadProjectionAcrossTwoSaves() {
        assertTrue(Core.newDocument(5, 3))
        val before = Core.info()
        val source = preview()
        val originalBytes = android.readBytes()
        assertEquals(before, Core.info())
        edit(source)
        val initial = assertNotNull(Core.timeline())
        assertEquals(listOf(1, 2, 3), initial.tracks.map { it.layer })
        assertEquals(3, initial.current)
        assertEquals(2, initial.tracks.first().frames[1].tag)
        assertEquals(2, initial.tracks.first().lastHold)
        assertEquals(listOf("Paper", "Ink", "Ink", "Hidden"), Core.info().layers.map { it.name })
        assertEquals(1, Core.info().active)
        assertContentEquals(mask, layer(1, mask = true))
        assertContentEquals(intArrayOf(green, green), layer(1))
        assertContentEquals(intArrayOf(0, blue), layer(2))
        // The input contains a white snapshot for this hidden channel, whose first key is at 8.
        assertContentEquals(intArrayOf(0, 0), layer(3))
        assertContentEquals(intArrayOf(-1, -1), key(3, 8))
        assertContentEquals(intArrayOf(red, blue), projection(2))

        assertTrue(Core.fillLayerForeground(1, yellow, 1f))
        assertTrue(Core.seekTimeline(4))
        assertTrue(Core.setTimelineSettings(Core.info().revision, 24, 0, 100, true))
        storeSelections()
        val edited = assertNotNull(Core.timeline())
        val first = DocumentFiles.saveProject(desktop, null, metadata)
        assertEquals(edited, Core.timeline())
        assertContentEquals(intArrayOf(yellow, 0), projection(4))
        checkGalleryDocument(desktop)
        archiveCodec.openRevp(desktop).use { zip ->
            val (project, timeline) = archiveCodec.readRevpProject(zip)
            val doc = project.document
            assertTrue(project.editable)
            assertTrue(doc.layers.first().isBackground)
            assertFalse(doc.layers.first().visible)
            assertFalse(doc.layers[3].visible)
            assertEquals(1, doc.selections.first().hostIndex)
            val saved = assertNotNull(timeline)
            assertTrue(saved.customRange)
            assertEquals(0..100, saved.first..saved.last)
            assertEquals(4, saved.current)
            fun png(name: String): IntArray = zip.getInputStream(zip.getEntry(name)).use {
                ImageIO.read(it).getRGB(0, 0, 2, 1, null, 0, 2)
            }
            for (track in saved.tracks) {
                for (frame in track.frames) {
                    val path = doc.revpFramePath(!project.syntheticPaper, track.layer, frame.time)
                    assertEquals(path, frame.path)
                    assertContentEquals(key(track.layer, frame.time), png(path))
                }
                assertContentEquals(layer(track.layer), png(project.sources[track.layer].path))
            }
            assertContentEquals(mask, png(assertNotNull(project.sources[1].maskPath)))
            assertContentEquals(intArrayOf(yellow, 0), png("preview.png"))
        }

        Core.closeDocument()
        assertEquals(metadata, reopen(first).metadata)
        assertEquals(edited, Core.timeline())
        checkSelections()
        assertContentEquals(mask, layer(1, mask = true))
        assertContentEquals(intArrayOf(yellow, yellow), key(1, 3))
        assertContentEquals(intArrayOf(0, 0), key(1, 5))
        assertContentEquals(intArrayOf(yellow, blue), projection(3))
        assertContentEquals(intArrayOf(-1, -1), key(3, 8))
        assertTrue(Core.seekTimeline(0))
        assertTrue(Core.clearLayerAt(1))
        val updated = metadata.copy(strokeCount = 14)
        val second = DocumentFiles.saveProject(desktop, first, updated)
        Core.closeDocument()
        assertEquals(updated, reopen(second).metadata)
        assertEquals(edited.copy(current = 0), Core.timeline())
        assertContentEquals(intArrayOf(0, 0), key(1, 0))
        assertContentEquals(intArrayOf(yellow, yellow), key(1, 3))
        assertContentEquals(intArrayOf(0, blue), key(2, 2))
        checkSelections()
        assertContentEquals(originalBytes, android.readBytes())
    }

    @Test fun onlyTheOwningAnimatedEditorMayReplaceItsOwnDesktopTimeline() {
        edit()
        val source = FileVersion.observe(android)
        val original = android.readBytes()
        assertFailsWith<FileFailure> { DocumentFiles.saveProject(android, source) }
        assertFailsWith<FileFailure> { DocumentFiles.save(android) }
        assertContentEquals(original, android.readBytes())

        val saved = DocumentFiles.saveProject(desktop, null)
        val bytes = desktop.readBytes()
        val live = Core.info()
        assertFailsWith<FileFailure> { DocumentFiles.open(desktop) }
        assertFailsWith<FileFailure> { DocumentFiles.save(desktop) }
        assertEquals(live, Core.info())
        for (ext in listOf("ora", "psd", "kra")) {
            val wrong = root.resolve("wrong.$ext")
            val failure = assertFailsWith<FileFailure> {
                if (ext == "ora") DocumentFiles.save(wrong) else DocumentFiles.export(wrong)
            }
            assertEquals(FileError.ANIMATION_REVP, failure.issue)
            assertFalse(wrong.exists())
        }
        assertTrue(Core.newDocument(4, 2))
        assertNull(Core.timeline())
        assertFailsWith<FileFailure> { DocumentFiles.saveProject(desktop, saved) }
        assertContentEquals(bytes, desktop.readBytes())
        reopen(saved)
        desktop.appendText("changed")
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            DocumentFiles.saveProject(desktop, saved)
        }.issue)
        assertContentEquals(bytes + "changed".encodeToByteArray(), desktop.readBytes())
    }

    @Test fun damagedHiddenKeysAndInconsistentVisibleOrPreKeySnapshotsCannotBeInstalledOrOverwritten() {
        edit()
        storeSelections()
        DocumentFiles.saveProject(desktop, null, metadata)
        val original = archiveCodec.openRevp(desktop).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val contents = archiveCodec.openRevp(desktop).use { archiveCodec.readRevpProject(it) }
        val rows = contents.project.sources
        val tracks = assertNotNull(contents.timeline).tracks
        val hiddenKey = tracks.last().frames.single().path
        val firstKey = tracks.first().frames.first().path
        val snapshots = listOf(
            original - hiddenKey,
            original + (hiddenKey to byteArrayOf(1, 2, 3)),
            original - assertNotNull(rows[1].maskPath),
            original - selectionPath(0),
            original + (rows[1].path to original.getValue(firstKey)),
            original + (rows[3].path to original.getValue(hiddenKey)),
            original + ("unknown/future.bin" to byteArrayOf(1)),
        )
        val live = Core.info()
        val timeline = Core.timeline()
        for (entries in snapshots) {
            ZipOutputStream(desktop.outputStream()).use { zip ->
                for ((path, bytes) in entries) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            val bad = FileVersion.observe(desktop)
            val bytes = desktop.readBytes()
            assertFailsWith<FileFailure> { openForDisplay(bad) }
            assertFailsWith<FileFailure> { DocumentFiles.saveProject(desktop, bad) }
            assertContentEquals(bytes, desktop.readBytes())
            assertEquals(live, Core.info())
            assertEquals(timeline, Core.timeline())
            checkSelections()
        }
        // A staging failure must release the isolated native transfer before the next import.
        val fresh = root.resolve("fresh.revp")
        reopen(DocumentFiles.saveProject(fresh, null, metadata))
        checkSelections()
    }

    @Test fun cancelledOrChangedSourceDuringEditCopyKeepsTheOpenDocumentAndUndoHistory() {
        assertTrue(Core.newDocument(3, 4))
        assertTrue(Core.addLayer("Active"))
        val before = Core.info()
        val source = preview()
        lateinit var task: TimelineTask
        task = TimelineTask { done, _ -> if (done == 2) task.cancel() }
        val failure = assertFailsWith<FileFailure> { openForDisplay(source.version, task, editCopy = source) }
        assertIs<TimelineCancelled>(failure.cause)
        assertEquals(before, Core.info())
        assertNull(Core.timeline())
        writeAndroidTimeline(android, width = 57)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            openForDisplay(source.version, editCopy = source)
        }.issue)
        assertEquals(before, Core.info())
        assertTrue(Core.undo())
        edit()
        assertEquals(2, Core.info().width)
    }

    @Test fun cyclesRoundTripAndExportRepeatedExposuresWithoutChangingThePlayhead() {
        edit()
        val cycles = listOf(AnimationCycle(0, 2, 2), AnimationCycle(3, 4, 3), AnimationCycle(8, 12, 4))
        assertTrue(Core.setTimelineCycles(Core.info().revision, cycles))
        val forward = listOf(1, 2, 1, 2, 3, 4, 3, 4, 3, 4, 5, 6)
        val original = assertNotNull(Core.timeline())
        assertEquals(forward, original.playbackTimes().toList())
        val saved = DocumentFiles.saveProject(desktop, null, metadata)
        Core.closeDocument()
        reopen(saved)
        assertEquals(original, Core.timeline())
        val before = Core.info()
        val preview = previewProjectTimeline(TimelineTask())
        assertEquals(6, preview.preview.frames.size)
        assertEquals(forward.size, preview.preview.timeline.playbackCount)
        for (mode in listOf(AnimationPlaybackMode.ONCE, AnimationPlaybackMode.PING_PONG)) {
            val file = root.resolve("${mode.name}.zip")
            exportProjectTimeline(preview, FileVersion.observe(file), mode, 24, TimelineTask())
            val expected = if (mode == AnimationPlaybackMode.ONCE) forward
                else forward + forward.drop(1).dropLast(1).asReversed()
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().toList().sortedBy { it.name }
                assertEquals(expected.size, entries.size)
                expected.forEachIndexed { i, time ->
                    val image = zip.getInputStream(entries[i]).use { ImageIO.read(it) }
                    assertContentEquals(projection(time), image.getRGB(0, 0, 2, 1, null, 0, 2))
                }
            }
        }
        assertEquals(before, Core.info())
        assertEquals(original, Core.timeline())
    }

    @Test fun realTimelineCheckpointsRotateRestoreAndCopyWithoutFlattening() {
        edit()
        storeSelections()
        val recovery = root.resolve("recovery")
        val exported = root.resolve("restored.revp")
        val latest = RecoveryStore(recovery).use { writer ->
            writer.checkpoint(metadata)
            val first = writer.snapshots().single()
            assertEquals("work.revp", first.path.fileName.toString())
            assertTrue(Core.seekTimeline(2))
            assertTrue(Core.setTimelineSettings(Core.info().revision, 25, 1, 6, true))
            writer.checkpoint(metadata.copy(strokeCount = 16))
            val next = writer.snapshots().single()
            assertEquals(first.path, next.path)
            assertFailsWith<FileFailure> { writer.requireSnapshot(first) }
            writer.requireSnapshot(next)
            assertEquals(16, readRecoveryPreview(next)?.strokes)
            assertFailsWith<FileFailure> { writer.checkpoint(metadata, animated = false) }
            writer.requireSnapshot(next)
            RecoveryStore(recovery).use { assertTrue(it.history().isEmpty()) }
            next
        }
        val timeline = Core.timeline()
        Core.closeDocument()
        RecoveryStore(recovery).use { reader ->
            assertEquals(latest.path, reader.startupDraft()?.file?.toPath())
            val draft = reader.history().single()
            reader.requireOffered(draft)
            val result = reopen(draft, recovery = true)
            assertEquals(metadata.copy(strokeCount = 16), result.metadata)
            assertEquals(timeline, Core.timeline())
            checkSelections()
            assertContentEquals(mask, layer(1, mask = true))
            assertContentEquals(intArrayOf(red, blue), projection(2))
            val copy = reader.copySnapshot(draft, FileVersion.observe(exported))
            assertContentEquals(Files.readAllBytes(latest.path), exported.readBytes())
            reader.discard(draft.path.toFile())
            assertFalse(Files.exists(latest.path))
            Core.closeDocument()
            reopen(copy)
            assertEquals(timeline, Core.timeline())
            assertContentEquals(intArrayOf(-1, -1), key(3, 8))
            checkSelections()
        }
    }
}
