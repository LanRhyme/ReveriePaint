// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.files.DesktopTimelapseStore
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.GalleryFolderError
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_duplicate_full
import com.reverie.paint.studio.resources.gallery_recent_only
import com.reverie.paint.studio.resources.gallery_timelapse_warning
import org.jetbrains.compose.resources.StringResource
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.*

class DesktopGalleryFilesTest {
    private val directory = Files.createTempDirectory("gallery-files").toFile()
    private val file = directory.resolve("imagine.ora").apply { writeText("original") }
    private fun item(source: File = file) =
        HomeArtwork(source.path, source.nameWithoutExtension, source.lastModified(), fileSize = source.length())

    @AfterTest fun cleanup() {
        directory.deleteRecursively()
    }

    @Test fun copyingFilesExposesOnlyAnOrderedSnapshotOfTheEntireSelection() {
        val nested = directory.resolve("more").apply { mkdir() }.resolve("雪 2.png").apply { writeText("second") }
        val clipboard = Clipboard("gallery")
        val selected = listOf(item(nested), item())
        val indexed = setOf(file, nested)
        val transfer = galleryFileTransfer(selected, indexed)
        clipboard.setContents(transfer, null)
        assertContentEquals(arrayOf(DataFlavor.javaFileListFlavor), clipboard.availableDataFlavors)
        assertFailsWith<UnsupportedFlavorException> { clipboard.getData(DataFlavor.stringFlavor) }
        val files = clipboard.getData(DataFlavor.javaFileListFlavor) as List<*>
        assertEquals(listOf(nested, file), files)
        assertNotSame(files, clipboard.getData(DataFlavor.javaFileListFlavor))
        assertFails { galleryFileTransfer(emptyList(), indexed) }
        assertFails { galleryFileTransfer(selected, setOf(nested)) }
        assertFails { galleryFileTransfer(selected + item(), indexed) }
        file.appendText("changed")
        assertFails { galleryFileTransfer(selected, indexed) }
        assertEquals("second", nested.readText())
        assertEquals(2, directory.listFiles()?.size)
    }

    @Test fun renamingKeepsExtensionRecentEntryAndCoverAcrossRestarts() {
        val prefs = DesktopPreferences(directory)
        val old = file.path
        prefs.rememberProject(file)
        prefs.galleryFolders.restore(listOf("projects"), mapOf(old to "projects"), mapOf("projects" to old))
        val renamed = assertNotNull(renameGalleryFile(item(), "雪 🎨").file)
        prefs.renamedGalleryFile(file, renamed)
        assertEquals("雪 🎨.ora", renamed.name)
        assertEquals("original", renamed.readText())
        assertFalse(file.exists())
        prefs.save(StudioState())
        val restored = DesktopPreferences(directory)
        restored.restore(StudioState())
        assertEquals(listOf(renamed), restored.gallery)
        assertEquals(listOf(renamed), restored.recent)
        assertEquals("projects", restored.galleryFolders.membership[renamed.path])
        assertEquals(renamed.path, restored.galleryFolders.covers["projects"])
    }

    @Test fun renameChecksAreReadOnlyAndSubmissionRechecksBothPaths() {
        val original = item()
        assertEquals(file, checkGalleryRename(original, original.name).file)
        assertEquals(GalleryFolderError.Invalid, checkGalleryRename(original, "雪".repeat(84)).error)
        val target = assertNotNull(checkGalleryRename(original, "Snow").file)
        assertEquals("Snow.ora", target.name)
        assertFalse(target.exists())
        assertEquals("original", file.readText())
        target.writeText("created after validation")
        assertEquals(GalleryFolderError.Exists, checkGalleryRename(original, "Snow").error)
        assertEquals(GalleryFolderError.Exists, renameGalleryFile(original, "Snow").error)
        assertEquals("created after validation", target.readText())
        assertEquals("original", file.readText())

        val next = assertNotNull(checkGalleryRename(original, "Rain").file)
        file.appendText(" modified")
        assertEquals(GalleryFolderError.Failed, renameGalleryFile(original, "Rain").error)
        assertFalse(next.exists())
        assertEquals("original modified", file.readText())
    }

    @Test fun unsafeNamesDuplicatesAndChangedSourcesNeverReplaceFiles() {
        val existing = directory.resolve("old.ora").apply { writeText("previous") }
        val original = item()
        for (name in listOf(" ", "../bad", "a/b", "a\\b", ".hidden", "bad.", "aux", "COM1.txt", "a".repeat(300))) {
            assertEquals(GalleryFolderError.Invalid, checkGalleryRename(original, name).error, name)
            assertEquals(GalleryFolderError.Invalid, renameGalleryFile(original, name).error, name)
        }
        assertEquals(GalleryFolderError.Exists, renameGalleryFile(original, "old").error)
        assertEquals("previous", existing.readText())
        assertEquals("original", file.readText())
        file.appendText(" changed")
        assertEquals(GalleryFolderError.Failed, renameGalleryFile(original, "new").error)
        assertFails { duplicateGalleryFile(original, " Copy") }
        assertFalse(directory.resolve("new.ora").exists())
        assertEquals("original changed", file.readText())
    }

    @Test fun duplicatePreservesEarlierCopiesAndNeverFollowsSymbolicLinks() {
        val first = duplicateGalleryFile(item(), " Copy")
        first.writeText("existing")
        val second = duplicateGalleryFile(item(), " Copy")
        assertEquals("imagine Copy 2.ora", second.name)
        assertEquals("existing", first.readText())
        assertEquals("original", second.readText())
        val link = directory.resolve("linked.ora")
        runCatching { Files.createSymbolicLink(link.toPath(), file.toPath()) }.getOrNull() ?: return
        assertFails { duplicateGalleryFile(item(link), " Copy") }
        assertFails { galleryFileTransfer(listOf(item(link)), setOf(link)) }
        assertEquals(GalleryFolderError.Failed, renameGalleryFile(item(link), "renamed").error)
        assertEquals("original", file.readText())
    }

    @Test fun missingIndexedPathsRemainReservedDuringCopyAndRename() {
        val reserved = directory.resolve("imagine Copy.ora")
        assertFalse(reserved.exists())
        val indexed = setOf(file, reserved)
        assertEquals(GalleryFolderError.Exists, checkGalleryRename(item(), "imagine Copy", indexed).error)
        assertEquals(GalleryFolderError.Exists, renameGalleryFile(item(), "imagine Copy", reserved = indexed).error)
        val copy = duplicateGalleryFile(item(), " Copy", reserved = indexed)
        assertEquals("imagine Copy 2.ora", copy.name)
        assertFalse(reserved.exists())
        assertEquals("original", file.readText())
        assertEquals("original", copy.readText())
    }

    private val recordingRoot = directory.resolve("timelapse")

    private fun record(artwork: File, vararg widths: Int) {
        DesktopTimelapseStore(recordingRoot).use { store ->
            store.begin()
            for (width in widths) {
                store.append(BufferedImage(width, 6, BufferedImage.TYPE_INT_RGB), quality = 85, maxFrames = 100)
            }
            store.publish(FileVersion.observe(artwork))
        }
    }

    private fun widths(artwork: File): List<Int> = DesktopTimelapseStore(recordingRoot).use { store ->
        val stats = store.begin(FileVersion.observe(artwork))
        List(stats.count) { store.read(it).width }
    }

    @Test fun renamingThenDuplicatingPreservesBothProjectFormatsAndKeepsTheirFramesIndependent() {
        for (suffix in listOf("ReVP", "ora")) {
            val source = directory.resolve("Ink.$suffix").apply { writeText("layers $suffix") }
            val transfers = GalleryRecordings(recordingRoot)
            record(source, 19, 22)
            assertEquals(source, renameGalleryFile(item(source), "Ink", transfers).file)
            val renamed = assertNotNull(renameGalleryFile(item(source), "春雪", transfers).file)
            assertFalse(source.exists())
            assertEquals(listOf(19, 22), widths(renamed))
            val previous = directory.resolve("春雪 Copy.$suffix").apply { writeText("unrelated") }
            record(previous, 13)
            val copy = duplicateGalleryFile(item(renamed), " Copy", transfers)
            assertEquals("春雪 Copy 2.$suffix", copy.name)
            assertEquals("layers $suffix", copy.readText())
            assertEquals(listOf(19, 22), widths(copy))
            assertFalse(transfers.failed)
            DesktopTimelapseStore(recordingRoot).use {
                it.begin(FileVersion.observe(copy))
                it.clear(persist = true)
            }
            assertTrue(widths(copy).isEmpty())
            assertEquals(listOf(19, 22), widths(renamed))
            assertEquals(listOf(13), widths(previous))
        }
    }

    @Test fun failedPreflightAndFlatImportsNeverOpenTheRecordingStore() {
        val unavailable = recordingRoot.apply { writeText("not a directory") }
        val transfers = GalleryRecordings(unavailable)
        val occupied = file.resolveSibling("existing.ora").apply { writeText("previous") }
        assertEquals(GalleryFolderError.Exists, renameGalleryFile(item(), "existing", transfers).error)
        assertEquals("previous", occupied.readText())
        val stale = item()
        file.appendText(" updated")
        assertFails { duplicateGalleryFile(stale, " Copy", transfers) }
        assertEquals(GalleryFolderError.Failed, renameGalleryFile(stale, "Something", transfers).error)
        val image = directory.resolve("image.png").apply { writeText("picture") }
        val moved = assertNotNull(renameGalleryFile(item(image), "Picture", transfers).file)
        val copy = duplicateGalleryFile(item(moved), " Copy", transfers)
        assertEquals("picture", copy.readText())
        assertFalse(transfers.failed)
        assertEquals("not a directory", unavailable.readText())
    }

    @Test fun unrecordedProjectsNeedNoStorageAndDoNotReportAnError() {
        val transfers = GalleryRecordings(recordingRoot)
        val moved = assertNotNull(renameGalleryFile(item(), "Sky", transfers).file)
        val copy = duplicateGalleryFile(item(moved), " Copy", transfers)
        assertEquals("original", copy.readText())
        assertFalse(transfers.failed)
        assertFalse(recordingRoot.exists())
    }

    @Test fun aRecordingCollisionCannotUndoTheArtworkRenameOrConsumeEitherRecording() {
        record(file, 14)
        val target = directory.resolve("Sky.ora").apply { writeText("other project") }
        record(target, 23)
        val parked = directory.resolve("backup.ora")
        Files.move(target.toPath(), parked.toPath())
        val transfers = GalleryRecordings(recordingRoot)
        val result = renameGalleryFile(item(), "Sky", transfers)
        assertEquals(target, result.file)
        assertNull(result.error)
        assertTrue(transfers.failed)
        assertFalse(file.exists())
        assertEquals("original", target.readText())
        assertTrue(widths(target).isEmpty())
        Files.move(target.toPath(), file.toPath())
        Files.move(parked.toPath(), target.toPath())
        assertEquals(listOf(14), widths(file))
        assertEquals(listOf(23), widths(target))
    }

    @Test fun aRecordingCopyFailureLeavesExactlyOneCompletedProjectAndTheOriginalFrames() {
        record(file, 21)
        val target = directory.resolve("imagine Copy.ora").apply { writeText("other project") }
        record(target, 27)
        val parked = directory.resolve("backup.ora")
        Files.move(target.toPath(), parked.toPath())
        val transfers = GalleryRecordings(recordingRoot)
        val copy = duplicateGalleryFile(item(), " Copy", transfers)
        assertTrue(transfers.failed)
        assertEquals(target, copy)
        assertEquals("original", copy.readText())
        assertFalse(directory.resolve("imagine Copy 2.ora").exists())
        assertTrue(widths(copy).isEmpty())
        assertEquals(listOf(21), widths(file))
        Files.move(copy.toPath(), directory.resolve("kept.ora").toPath())
        Files.move(parked.toPath(), target.toPath())
        assertEquals(listOf(27), widths(target))
    }

    @Test fun anExternallyReplacedCopyCannotInheritFramesEvenWhenItsContentsMatch() {
        record(file, 28)
        val destination = duplicateGalleryFile(item(), " Copy")
        val expected = FileVersion.observe(destination)
        Files.move(destination.toPath(), directory.resolve("parked.ora").toPath())
        destination.writeText(file.readText())
        assertTrue(destination.setLastModified(destination.lastModified() - 60_000))
        val transfers = GalleryRecordings(recordingRoot)
        transfers.transfer(FileVersion.observe(file), destination, move = false, expected = expected)
        assertTrue(transfers.failed)
        assertTrue(widths(destination).isEmpty())
        assertEquals(listOf(28), widths(file))
    }

    @Test fun fullGalleryStillAllowsRealProjectSavesReopensAndSaveAsWithoutLosingTheLastCover() {
        val project = directory.resolve("painting.revp")
        val copy = directory.resolve("painting 2.revp")
        val prefs = DesktopPreferences(directory)
        val state = StudioState()
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            prefs.addGalleryFiles(List(MAX_GALLERY - 1) { directory.resolve("work-$it.revp") }, "")
            session = DesktopSession(
                state, "Layer", "Paper", "Copy", recovery = RecoveryStore(directory.resolve("copies")),
                rememberFile = prefs::rememberProject,
            )
        }
        fun edit(action: DesktopSession.() -> Unit) {
            EventQueue.invokeAndWait { session.action() }
            state.awaitDocumentIo()
            assertNull(session.error)
        }
        try {
            edit { create(24, 16, transparent = true) }
            edit { save(project) }
            assertEquals(0, prefs.gallerySpace)
            val last = prefs.gallery.last()
            EventQueue.invokeAndWait {
                prefs.galleryFolders.restore(
                    listOf("Book", "Book/Art"), mapOf(last.path to "Book/Art"), mapOf("Book" to last.path),
                )
            }
            edit { save(copy) }
            assertEquals(Res.string.gallery_recent_only, prefs.galleryNotice)
            assertTrue(project.length() > 0 && copy.length() > 0)
            EventQueue.invokeAndWait { prefs.dismissGalleryNotice() }
            edit { open(project) }
            edit { save(project) }
            edit { open(copy) }
            assertNull(prefs.galleryNotice)
            assertEquals(copy, session.source)
            assertEquals(listOf(copy, project), prefs.recent)
            assertFalse(copy in prefs.gallery)
            prefs.save(state)
            val restored = DesktopPreferences(directory).also { it.restore(StudioState()) }
            assertEquals(prefs.gallery, restored.gallery)
            assertEquals(prefs.recent, restored.recent)
            assertEquals(last.path, restored.galleryFolders.covers["Book"])
        } finally {
            EventQueue.invokeAndWait { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }

    @Test fun transfersReturnToTheUiAndReportOneWarningForAnEntireBatch() {
        val other = directory.resolve("Glow.revp").apply { writeText("night") }
        val original = item()
        val prefs = DesktopPreferences(directory)
        record(file, 16)
        val state = StudioState()
        lateinit var session: DesktopSession
        lateinit var controller: DesktopController
        EventQueue.invokeAndWait {
            prefs.rememberProject(other)
            prefs.rememberProject(file)
            session = DesktopSession(
                state, "Layer", "Paper", "Copy", recovery = RecoveryStore(directory.resolve("copies")),
            )
            controller = DesktopController(
                session, prefs, WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) {}
        }
        try {
            val notices = mutableListOf<StringResource>()
            var renamed = false
            var notifiedOnUi = false
            val actions = controller.galleryFileActions(" Copy") {
                notifiedOnUi = EventQueue.isDispatchThread()
                notices += it
            }
            EventQueue.invokeAndWait {
                actions.rename(original, "Sky") { renamed = it == null && EventQueue.isDispatchThread() }
                assertTrue(state.busy)
                assertFalse(renamed)
            }
            state.awaitDocumentIo()
            assertNull(session.error)
            assertTrue(renamed)
            assertTrue(notices.isEmpty())
            val target = directory.resolve("Sky.ora")
            assertEquals(listOf(target, other), prefs.gallery)
            assertEquals(listOf(16), widths(target))

            // Both copies succeed even if storage becomes inaccessible between gallery operations.
            Files.move(recordingRoot.toPath(), directory.resolve("parked").toPath())
            recordingRoot.writeText("not a directory")
            val batch = listOf(item(target), item(other))
            EventQueue.invokeAndWait {
                actions.duplicate(batch)
                assertTrue(state.busy)
                assertTrue(notices.isEmpty())
            }
            state.awaitDocumentIo()
            assertNull(session.error)
            assertTrue(notifiedOnUi)
            assertEquals(listOf(Res.string.gallery_timelapse_warning), notices)
            val names = listOf("Sky Copy.ora", "Glow Copy.revp", "Sky.ora", "Glow.revp")
            assertEquals(names, prefs.gallery.map { it.name })
            assertEquals(listOf("original", "night"), prefs.gallery.take(2).map { it.readText() })
            assertEquals(prefs.gallery, prefs.recent)

            // One slot cannot hold two copies. Reject the entire batch before creating anything on disk.
            val before = directory.listFiles().orEmpty().toSet()
            val filler = List(prefs.gallerySpace - 1) { directory.resolve("old-$it.ora") }
            EventQueue.invokeAndWait {
                notices.clear()
                prefs.addGalleryFiles(filler, "")
                prefs.galleryFolders.restore(
                    listOf("Book", "Book/Child"), mapOf(other.path to "Book/Child"), mapOf("Book" to other.path),
                )
                actions.duplicate(batch)
                assertFalse(state.busy)
            }
            assertEquals(listOf(Res.string.gallery_duplicate_full), notices)
            assertEquals(before, directory.listFiles().orEmpty().toSet())
            assertEquals(1, prefs.gallerySpace)
            assertEquals(other.path, prefs.galleryFolders.covers["Book"])
            assertEquals(other, prefs.gallery.last())
        } finally {
            EventQueue.invokeAndWait {
                controller.dispose()
                session.close()
            }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }
}
