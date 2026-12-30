// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.OpenedDocument
import com.reverie.paint.desktop.files.TimelineCancelled
import com.reverie.paint.desktop.files.TimelineSource
import com.reverie.paint.desktop.files.TimelineTask
import com.reverie.paint.desktop.files.archiveCodec
import com.reverie.paint.desktop.files.checkGalleryDocument
import com.reverie.paint.desktop.files.openForDisplay
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.desktop.files.writeAndroidTimeline
import com.reverie.paint.studio.home.ArtworkAnimation
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopGalleryAnimationTest {
    private val root = Files.createTempDirectory("gallery-animation-").toFile()
    private val android = root.resolve("安卓.REVP")
    private val desktop = root.resolve("Desktop.revp")
    private val prefs = DesktopPreferences(root)

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun preparePair() {
        writeAndroidTimeline(android, start = 2, end = 4)
        val source = assertIs<TimelineSource>(openForDisplay(FileVersion.observe(android)))
        val opened = assertIs<OpenedDocument>(openForDisplay(source.version, editCopy = source))
        assertFalse(opened.writable)
        DocumentFiles.saveProject(desktop, null)
    }

    @Test fun importingReferencesKeepsBothTimelinesAndTheCurrentEditorIntact() {
        preparePair()
        val animation = ArtworkAnimation(3, 60) // Playback range, not six keys and not the whole track.
        assertTrue(Core.newDocument(10, 9))
        val still = root.resolve("Still.revp")
        DocumentFiles.save(still)
        assertTrue(Core.addLayer("Unsaved"))
        val current = Core.info()
        val files = listOf(android, desktop, still)
        val originals = files.map { it.readBytes() }
        val batch = GalleryImport(files + android, prefs)
        val result = batch.checkFiles()
        assertEquals(GalleryImportResult(files, 1, emptyList(), 0), result)
        assertEquals(result, batch.finish(prefs, result))
        assertEquals(files, prefs.gallery)
        assertTrue(prefs.recent.isEmpty())
        for ((i, file) in files.withIndex()) {
            assertContentEquals(originals[i], file.readBytes())
            val expected = animation.takeIf { file != still }
            val metadata = assertNotNull(readRecentPreview(file, metadataOnly = true))
            assertNull(metadata.image)
            assertEquals(expected, metadata.animation)
            val full = assertNotNull(readRecentPreview(file))
            assertNotNull(full.image)
            assertEquals(metadata, full.copy(image = null))
            assertEquals(expected, assertNotNull(readGalleryEntry(file)).animation)
        }
        assertEquals(current, Core.info())
        assertNull(Core.timeline())
        assertIs<TimelineSource>(openForDisplay(FileVersion.observe(android)))
        assertEquals(current, Core.info())
        assertTrue(assertIs<OpenedDocument>(openForDisplay(FileVersion.observe(desktop))).writable)
        assertEquals(2..4, assertNotNull(Core.timeline()).let { it.first..it.last })
        assertEquals(3, Core.timeline()?.tracks?.size)
    }

    private fun replaceHiddenFrame(source: File, target: File, width: Int, height: Int, color: Int) {
        archiveCodec.openRevp(source).use { zip ->
            // Hidden paper adds a synthetic physical row when the Android example becomes a desktop copy.
            val hidden = assertNotNull(archiveCodec.readRevpProject(zip).timeline).tracks.last().frames.single()
            ZipOutputStream(target.outputStream()).use { out ->
                for (entry in zip.entries().asSequence()) {
                    out.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == hidden.path) {
                        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
                        image.setRGB(0, 0, color)
                        assertTrue(ImageIO.write(image, "png", out))
                    } else zip.getInputStream(entry).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
    }

    @Test fun manifestScansDoNotDecodeUnseenFramesButBatchValidationRejectsDamagedKeys() {
        preparePair()
        val corrupt = root.resolve("broken.revp")
        writeAndroidTimeline(corrupt, start = 2, end = 4, damaged = "frame_004_00008.png")
        val opaque = root.resolve("opaque.revp")
        replaceHiddenFrame(android, opaque, 1, 1, -1)
        val wrong = root.resolve("wrong.revp")
        replaceHiddenFrame(desktop, wrong, 1, 1, -1)
        val partial = root.resolve("partial.revp")
        replaceHiddenFrame(android, partial, 1, 2, 0)
        val bad = listOf(corrupt, opaque, wrong, partial)
        val current = Core.info()
        val timeline = Core.timeline()
        for (file in bad) {
            assertEquals(ArtworkAnimation(3, 60), readGalleryEntry(file)?.animation)
            assertNotNull(readRecentPreview(file)?.image)
            assertFailsWith<FileFailure> { checkGalleryDocument(file) }
            assertFailsWith<FileFailure> { openForDisplay(FileVersion.observe(file)) }
        }
        val batch = GalleryImport(bad + desktop, prefs)
        val result = batch.checkFiles()
        assertEquals(listOf(desktop), result.files)
        assertEquals(bad.map { it.name }, result.invalid)
        assertEquals(current, Core.info())
        assertEquals(timeline, Core.timeline())
    }

    @Test fun cancellingInsideAProjectStopsBothVerificationPathsWithoutInstallingAnything() {
        preparePair()
        assertTrue(Core.newDocument(12, 9))
        val current = Core.info()
        var checks = 0
        val androidTask = TimelineTask(stopRequested = { ++checks >= 7 })
        lateinit var desktopTask: TimelineTask
        desktopTask = TimelineTask { done, _ -> if (done == 2) desktopTask.cancel() }
        for ((file, task) in listOf(android to androidTask, desktop to desktopTask)) {
            val failure = assertFailsWith<FileFailure> { checkGalleryDocument(file, task) }
            assertIs<TimelineCancelled>(failure.cause)
            assertEquals(current, Core.info())
            checkGalleryDocument(file)
            assertEquals(current, Core.info())
        }
    }
}
