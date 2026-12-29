// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.GalleryFolderError
import com.reverie.paint.studio.home.HomeArtwork
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.nio.file.Files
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
}
