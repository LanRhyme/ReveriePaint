// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.backup.ArtworkArchive
import com.reverie.paint.model.backup.BackupArchiveCodec
import com.reverie.paint.model.backup.BackupFileEntry
import com.reverie.paint.model.backup.BackupManifest
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class ArtworkBackupTest {
    private val temp = createTempDirectory("artwork-backup").toFile()
    private val archive = temp.resolve("selected.revpbak")
    private val destination = temp.resolve("restored").apply { mkdir() }

    @AfterTest fun close() {
        Core.closeDocument()
        temp.deleteRecursively()
    }

    private fun project(path: String = "sketch.revp", ink: Int = -1): File {
        val file = temp.resolve(path)
        file.parentFile.mkdirs()
        assertTrue(Core.replaceDocument(
            2, 1, listOf(LayerInfo(0, "Ink", true, 255)), arrayOf(intArrayOf(ink, 0)), 0,
        ))
        DocumentFiles.saveProject(file, null)
        return file
    }

    private fun File.empty() = listFiles()?.isEmpty() == true

    private fun export(vararg files: File): ArtworkBackupPlan {
        val selected = planArtworkBackup(files.toList(), TimelineTask())
        writeArtworkBackup(selected, archive, TimelineTask())
        return inspectArtworkBackup(archive, TimelineTask())
    }

    private fun rejected(issue: FileError, block: () -> Unit) {
        assertEquals(issue, assertFailsWith<FileFailure>(block = block).issue)
    }

    @Test fun originalsKeepBytesAndNamesWithoutDisclosingLocalDirectoriesOrInstallingLayers() {
        val first = project("client one/色稿.revp")
        val second = project("client two/色稿.revp", 0x8055aaff.toInt())
        val third = project("client three/色稿.REVP", 0xff4455bb.toInt())
        val revision = Core.info().revision
        val plan = export(first, second, third, first)
        assertEquals(3, plan.files)
        assertEquals(0, plan.autosaves)
        assertEquals(first.length() + second.length() + third.length(), plan.bytes)
        val names = listOf("色稿.revp", "2/色稿.revp", "3/色稿.REVP")
        ZipFile(archive).use { zip ->
            assertEquals(
                listOf("manifest.json") + names.map { "data/projects/$it" },
                zip.entries().asSequence().map { it.name }.toList(),
            )
            val json = zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().use { it.readText() }
            assertFalse("client" in json)
            assertEquals(plan.manifest, BackupArchiveCodec.decodeManifest(json))
        }
        val percentages = mutableListOf<Int>()
        val tree = restoreArtworkBackup(plan, destination, TimelineTask { done, total ->
            percentages.add(100 * done / total)
        })
        assertEquals(listOf(0, 16, 33, 50, 66, 83, 100), percentages)
        assertEquals(destination.resolve("ReveriePaint"), tree)
        for ((index, original) in listOf(first, second, third).withIndex()) {
            val restored = tree.resolve("projects/${names[index]}")
            assertContentEquals(original.readBytes(), restored.readBytes())
        }
        assertEquals(revision, Core.info().revision)
        assertTrue(DocumentFiles.open(tree.resolve("projects/2/色稿.revp")))
        assertTrue(DocumentFiles.open(tree.resolve("projects/3/色稿.REVP")))
    }

    @Test fun projectAndAutoSaveWithTheSameRelativeNameCanBeExtractedWithoutApplyingSettings() {
        val current = project("a.revp").readBytes()
        val auto = project("b.revp", 0xff00ff00.toInt()).readBytes()
        val manifest = BackupManifest(
            categories = listOf("projects", "autosave"), projects = listOf(entry("子集/1.revp", current)),
            autosaves = listOf(entry("子集/1.revp", auto)), totalFilesBytes = (current.size + auto.size).toLong(),
        )
        ArtworkArchive.write(archive.outputStream(), manifest, open = {
            (if (it === manifest.projects.first()) current else auto).inputStream()
        })
        val plan = inspectArtworkBackup(archive, TimelineTask())
        assertEquals(1, plan.autosaves)
        assertEquals(2, plan.files)
        val tree = restoreArtworkBackup(plan, destination, TimelineTask())
        assertContentEquals(current, tree.resolve("projects/子集/1.revp").readBytes())
        assertContentEquals(auto, tree.resolve("autosave/子集/1.revp").readBytes())
        assertEquals(2, tree.listFiles()?.size)
    }

    @Test fun invalidProjectsWrongKindsAndOversizedSelectionsNeverBeginAnExport() {
        val drawing = project()
        val bad = temp.resolve("bad.revp").apply { writeText("incorrect") }
        val other = temp.resolve("not.revp.zip").apply { writeBytes(drawing.readBytes()) }
        rejected(FileError.LIMIT) { planArtworkBackup(emptyList(), TimelineTask()) }
        rejected(FileError.LIMIT) {
            planArtworkBackup(List(ArtworkArchive.MAX_ARTWORKS + 1) { drawing }, TimelineTask())
        }
        rejected(FileError.EXTENSION) { planArtworkBackup(listOf(other), TimelineTask()) }
        assertFailsWith<FileFailure> { planArtworkBackup(listOf(drawing, bad), TimelineTask()) }
        val selected = planArtworkBackup(listOf(drawing), TimelineTask())
        rejected(FileError.EXTENSION) { writeArtworkBackup(selected, other, TimelineTask()) }
        assertFalse(archive.exists())
    }

    @Test fun aStaleSourceOrLateTargetNeverReplacesExistingFiles() {
        val drawing = project()
        val first = planArtworkBackup(listOf(drawing), TimelineTask())
        drawing.appendText("concurrent save")
        rejected(FileError.CHANGED) { writeArtworkBackup(first, archive, TimelineTask()) }
        assertFalse(archive.exists())
        val second = planArtworkBackup(listOf(project("b.revp")), TimelineTask())
        rejected(FileError.CHANGED) {
            writeArtworkBackup(second, archive, TimelineTask { n, total ->
                if (n == total) archive.writeText("keep me")
            })
        }
        assertEquals("keep me", archive.readText())
        assertTrue(temp.listFiles()!!.none { it.name.startsWith(".reverie-") })
    }

    @Test fun failureAfterCopyingAndCooperativeCancellationLeaveNoPublishedTree() {
        val drawing = project()
        val selected = planArtworkBackup(listOf(drawing), TimelineTask())
        lateinit var stop: TimelineTask
        stop = TimelineTask { done, _ -> if (done > 0) stop.cancel() }
        assertFailsWith<TimelineCancelled> { writeArtworkBackup(selected, archive, stop) }
        assertFalse(archive.exists())
        val plan = export(drawing, project("more.revp"))
        for (after in listOf(1, 3, 4)) {
            stop = TimelineTask { done, _ -> if (done == after) stop.cancel() }
            assertFailsWith<TimelineCancelled> { restoreArtworkBackup(plan, destination, stop) }
            assertTrue(destination.empty())
        }
        rejected(FileError.CHANGED) {
            restoreArtworkBackup(plan, destination, TimelineTask { done, total ->
                if (done == total) archive.appendText("new version")
            })
        }
        assertTrue(destination.empty())
        rejected(FileError.CHANGED) { restoreArtworkBackup(plan, destination, TimelineTask()) }
    }

    @Test fun userFilesArrivingBeforeOrDuringExtractionAreLeftAlone() {
        val plan = export(project())
        val foreign = destination.resolve("ReveriePaint")
        rejected(FileError.CHANGED) {
            restoreArtworkBackup(plan, destination, TimelineTask { done, _ ->
                if (done == 1) foreign.writeText("untouched")
            })
        }
        assertEquals(listOf(foreign), destination.listFiles()!!.toList())
        rejected(FileError.CHANGED) { restoreArtworkBackup(plan, destination, TimelineTask()) }
        assertEquals("untouched", foreign.readText())
    }

    @Test fun invalidSecondEntryNeverPublishesTheFirstOrChangesTheCurrentDocument() {
        val valid = project().readBytes()
        val revision = Core.info().revision
        for (badDigest in listOf(true, false)) {
            val extra = if (badDigest) valid else byteArrayOf(1, 2, 3)
            val second = entry("two.revp", extra)
            val manifest = BackupManifest(
                categories = listOf("projects"), projects = listOf(
                    entry("one.revp", valid), if (badDigest) second.copy(sha256 = "0".repeat(64)) else second,
                ), totalFilesBytes = (valid.size + extra.size).toLong(),
            )
            ZipOutputStream(archive.outputStream()).use { zip ->
                fun put(path: String, data: ByteArray) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(data)
                    zip.closeEntry()
                }
                put("manifest.json", BackupArchiveCodec.encodeManifest(manifest).encodeToByteArray())
                put("data/projects/one.revp", valid)
                put("data/projects/two.revp", extra)
            }
            val plan = inspectArtworkBackup(archive, TimelineTask())
            assertFailsWith<FileFailure> { restoreArtworkBackup(plan, destination, TimelineTask()) }
            assertTrue(destination.empty())
            assertEquals(revision, Core.info().revision)
        }
    }

    @Test fun linksToOtherFilesCannotBeUsedAsInputsOrRestoreDirectories() {
        val drawing = project()
        val plan = export(drawing)
        val linkedFile = temp.resolve("alias.revp")
        val linkedDirectory = temp.resolve("link")
        try {
            createTestSymbolicLink(linkedFile, drawing)
            createTestSymbolicLink(linkedDirectory, destination)
            rejected(FileError.CHANGED) { planArtworkBackup(listOf(linkedFile), TimelineTask()) }
            rejected(FileError.CHANGED) { restoreArtworkBackup(plan, linkedDirectory, TimelineTask()) }
            assertTrue(destination.empty())
        } finally {
            Files.deleteIfExists(linkedDirectory.toPath())
            Files.deleteIfExists(linkedFile.toPath())
        }
    }

    private fun entry(path: String, bytes: ByteArray) = BackupFileEntry(
        path, bytes.size.toLong(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
    )
}
