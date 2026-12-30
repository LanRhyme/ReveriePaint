// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.studio.StudioState
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopGalleryImportTest {
    private val root = Files.createTempDirectory("gallery-import").toFile()
    private val prefs = DesktopPreferences(root)

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun image(name: String): File = root.resolve(name).apply {
        assertTrue(ImageIO.write(BufferedImage(5, 3, BufferedImage.TYPE_INT_RGB), extension.lowercase(), this))
    }

    @Test fun multiImportKeepsOriginalsAndFolderMembershipAcrossRestartsWithoutOpeningFiles() {
        val old = image("old.png")
        prefs.rememberProject(old)
        val stack = "Studies"
        prefs.galleryFolders.restore(listOf("Original", stack), mapOf(old.path to "Original"))
        prefs.galleryFolders.enter(stack)
        assertTrue(Core.newDocument(8, 9, 0))
        val files = listOf("ora", "revp", "psd").map {
            root.resolve("project.$it").apply {
                if (it == "psd") DocumentFiles.export(this) else DocumentFiles.save(this)
            }
        } + listOf(image("图 🐈.PNG"), image("sample.jpeg"))
        val bytes = files.map { it.readBytes() }
        assertTrue(Core.newDocument(12, 10))
        assertTrue(Core.addLayer("Unsaved"))
        val current = Core.info()
        val batch = GalleryImport(files + old + root.resolve("./sample.jpeg"), prefs)
        prefs.galleryFolders.enter("")
        val result = batch.checkFiles()
        assertEquals(GalleryImportResult(files, 2, emptyList(), 0), result)
        assertEquals(listOf(old), prefs.gallery)
        assertEquals(result, batch.finish(prefs, result))
        assertEquals(current, Core.info())
        assertEquals(listOf(old), prefs.recent)
        assertEquals(files + old, prefs.gallery)
        prefs.save(StudioState())
        val restored = DesktopPreferences(root).also { it.restore(StudioState()) }
        assertEquals(prefs.gallery, restored.gallery)
        assertEquals(listOf(old), restored.recent)
        assertEquals("Original", restored.galleryFolders.membership[old.path])
        files.forEachIndexed { i, file ->
            assertContentEquals(bytes[i], file.readBytes())
            assertEquals(stack, restored.galleryFolders.membership[file.path])
        }
        assertEquals(files.size, GalleryImport(files, restored).checkFiles().duplicates)
    }

    @Test fun unsupportedDamagedAndMissingFilesDoNotBlockLaterImages() {
        val bad = root.resolve("truncated.psd")
        bad.writeBytes(ByteBuffer.allocate(26).apply {
            putInt(0x38425053).putShort(1).put(ByteArray(6)).putShort(4)
            putInt(8).putInt(8).putShort(8).putShort(3)
        }.array())
        // Preview metadata alone cannot prove that a file can be imported.
        assertNotNull(readRecentPreview(bad, metadataOnly = true))
        val broken = image("bad.png").apply { writeBytes(readBytes().copyOf(24)) }
        val text = root.resolve("text.jpg").apply { writeText("not a photo") }
        val unsupported = root.resolve("other.gif").apply { writeBytes(image("source.png").readBytes()) }
        val rejected = listOf(root, root.resolve("missing.revp"), broken, bad, text, unsupported)
        val valid = image("last.jpg")
        val batch = GalleryImport(rejected + valid, prefs)
        val result = batch.checkFiles()
        assertEquals(rejected.map { it.name }, result.invalid)
        assertEquals(listOf(valid), result.files)
        batch.finish(prefs, result)
        assertEquals(listOf(valid), prefs.gallery)
        assertTrue(prefs.recent.isEmpty())
    }

    @Test fun cancellingAndReachingTheLimitDoNotEvictPreviousArtwork() {
        val files = listOf(image("one.png"), image("two.png"))
        val cancelled = GalleryImport(files, prefs)
        val partial = cancelled.checkFiles { cancelled.cancelled = true }
        assertNull(cancelled.finish(prefs, partial))
        assertTrue(prefs.gallery.isEmpty())
        val old = List(prefs.gallerySpace - 1) { root.resolve("old-$it.ora") }
        prefs.addGalleryFiles(old, "")
        prefs.galleryFolders.restore(
            listOf("Book", "Book/Final"), mapOf(old.last().path to "Book/Final"), mapOf("Book" to old.last().path),
        )
        val before = prefs.gallery
        val batch = GalleryImport(files, prefs)
        val result = batch.checkFiles()
        assertEquals(1, result.overflow)
        batch.finish(prefs, result)
        assertEquals(listOf(files.first()) + before, prefs.gallery)
        assertEquals(0, prefs.gallerySpace)
        assertEquals(old.last().path, prefs.galleryFolders.covers["Book"])
        val full = GalleryImport(files, prefs).checkFiles()
        assertEquals(1, full.duplicates)
        assertEquals(1, full.overflow)
        assertTrue(full.files.isEmpty())
        assertTrue(prefs.recent.isEmpty())
    }

    @Test fun aCapacityOrMembershipChangeDuringValidationIsNotReportedAsFileCorruption() {
        val one = image("one.png")
        val two = image("two.png")
        val batch = GalleryImport(listOf(one, two), prefs)
        val checked = batch.checkFiles()
        assertEquals(listOf(one, two), checked.files)
        val other = List(MAX_GALLERY - 1) { root.resolve("other-$it.ora") }
        prefs.addGalleryFiles(other + one, "")
        val result = assertNotNull(batch.finish(prefs, checked))
        assertTrue(result.invalid.isEmpty())
        assertEquals(1, result.duplicates)
        assertEquals(1, result.overflow)
        assertTrue(result.files.isEmpty())
        assertEquals(other + one, prefs.gallery)
    }
}
