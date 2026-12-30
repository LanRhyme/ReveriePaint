// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import java.util.zip.CRC32
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class DesktopTimelapseStoreTest {
    private val directory = Files.createTempDirectory("timeline-🌸").toRealPath().toFile()
    private val root = directory.resolve("private/records")
    private val drawing = directory.resolve("原稿 🌱.revp").apply { writeText("original") }
    private val copy = drawing.resolveSibling("copy.revp")

    @AfterTest
    fun close() {
        directory.deleteRecursively()
    }

    private fun store() = DesktopTimelapseStore(root)
    private fun File.version() = FileVersion.observe(this)
    private fun File.recordings() = walkTopDown().filter { it.name == "record.rtl" }.toList()
    private fun File.frames() = walkTopDown().filter { it.extension == "jpg" }.toList()
    private fun drafts() = root.listFiles().orEmpty().filter { it.name.startsWith("draft-") }

    private fun shot(width: Int = 16, height: Int = 12, argb: Int = 0xff204080.toInt()): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, width, height, IntArray(width * height) { argb }, 0, width)
        return image
    }

    private fun DesktopTimelapseStore.add(width: Int, limit: Int = 100) = append(shot(width), 90, limit)
    private fun DesktopTimelapseStore.widths() = List(stats().count) { read(it).width }

    private fun DesktopTimelapseStore.record(width: Int, count: Int = 1, file: File = drawing) {
        begin()
        repeat(count) { add(width + it) }
        publish(file.version())
    }

    private fun rejected(issue: FileError = FileError.CHANGED, operation: () -> Unit) {
        assertEquals(issue, assertFailsWith<FileFailure>(block = operation).issue)
    }

    @Test
    fun noRecordingIsCreatedByReadingAnUnrecordedProjectOrPublishingNothing() {
        store().use {
            val empty = DesktopTimelapseStore.Stats()
            rejected { it.add(12) }
            rejected { it.savedStats(copy.version()) }
            rejected { it.savedStats(directory.version()) }
            assertEquals(empty, it.savedStats(drawing.version()))
            assertEquals(empty, it.begin(drawing.version()))
            assertEquals(empty, it.publish(drawing.version()))
            assertEquals(empty, it.clear(persist = true))
            assertEquals(empty, it.compress(persist = true))
            assertEquals(empty, it.transfer(drawing.version(), drawing.copyTo(copy).version(), false))
            assertFalse(root.exists())
        }
    }

    @Test
    fun capturesAreIndependentVariableSizeJpegsOnWhiteAndNeverWriteTheArtwork() {
        store().use { active ->
            active.begin()
            val image = shot(21, 15, 0x00123456)
            active.append(image, quality = -2, maxFrames = 30)
            image.setRGB(1, 1, 0xff000000.toInt())
            val stats = active.append(shot(37, 33, 0xffff0000.toInt()), quality = 110, maxFrames = 30)
            assertEquals(2, stats.count)
            assertTrue(stats.bytes > 0)
            assertEquals(root.frames().sumOf { it.length() }, stats.bytes)
            assertEquals(21 to 15, active.dimensions(0))
            assertEquals(37 to 33, active.dimensions(1))
            val white = active.read(0).getRGB(1, 1)
            assertTrue((white ushr 16 and 255) > 248 && (white ushr 8 and 255) > 248 && (white and 255) > 248)
            val color = active.read(1).getRGB(1, 1)
            assertTrue((color ushr 16 and 255) > 248 && (color and 255) < 7)
            active.checkCurrent()
            assertTrue(root.recordings().isEmpty())
            assertEquals(0, active.savedStats(drawing.version()).count)
            rejected { active.read(-1) }
            rejected { active.dimensions(2) }
            active.discard()
            assertEquals(0, active.stats().count)
            rejected { active.checkCurrent() }
        }
        assertEquals("original", drawing.readText())
        assertTrue(drafts().isEmpty())
        assertTrue(root.frames().isEmpty())
    }

    @Test
    fun invalidDimensionsAndFrameBudgetsAreRejectedBeforeCreatingAnyDraft() {
        store().use { active ->
            active.begin()
            rejected(FileError.LIMIT) { active.add(12, limit = 1) }
            rejected(FileError.LIMIT) { active.add(12, limit = 20_001) }
            rejected(FileError.LIMIT) { active.append(shot(3841, 1), 90, 10) }
            rejected(FileError.LIMIT) { active.append(shot(1, 3841), 90, 10) }
            assertFalse(root.exists())
        }
    }

    @Test
    fun loweringTheCapRetainsFirstAndLatestFramesAndImmediatelyReleasesSkippedDrafts() {
        store().use { active ->
            active.begin()
            repeat(12) { active.add(10 + it) }
            val stats = active.add(22, limit = 4)
            assertEquals(listOf(10, 14, 18, 22), active.widths())
            assertEquals(4, root.frames().size)
            assertEquals(root.frames().sumOf { it.length() }, stats.bytes)
            active.add(23, limit = 2)
            active.add(24, limit = 2)
            assertEquals(listOf(10, 24), active.widths())
            assertEquals(2, root.frames().size)
            assertEquals(active.stats(), active.compress())
        }
    }

    @Test
    fun anAtomicSaveRebindsTheVersionReusesOldFramesAndDiscardLeavesOnlySavedWork() {
        val old = drawing.version()
        store().use { active ->
            active.record(31, 2)
            val first = root.frames().map { it.version() }
            active.add(33)
            assertEquals(2, active.savedStats(old).count)
            atomicWrite(drawing, old) { it.write("the second revision".encodeToByteArray()) }
            rejected { active.checkCurrent() }
            rejected { active.read(0) }
            val saved = active.publish(drawing.version())
            assertEquals(3, saved.count)
            assertEquals(3, root.frames().size)
            assertEquals(root.frames().sumOf { it.length() }, saved.bytes)
            first.forEach { it.checkCurrent() }
            active.checkCurrent()
            active.add(34)
            assertEquals(saved, active.savedStats(drawing.version()))
            active.discard()
        }
        store().use { reopened ->
            reopened.begin(drawing.version())
            assertEquals(listOf(31, 32, 33), reopened.widths())
        }
        assertEquals("the second revision", drawing.readText())
        assertTrue(drafts().isEmpty())
    }

    @Test
    fun multipleSavesThenClearAndRebindDoNotDependOnTheEarlierArtwork() {
        store().use { active ->
            active.record(20, 2)
            val first = root.frames().map { it.version() }
            repeat(3) { i ->
                atomicWrite(drawing, drawing.version()) { it.write("revision $i".encodeToByteArray()) }
                assertEquals(2, active.publish(drawing.version()).count)
                first.forEach { it.checkCurrent() }
                active.checkCurrent()
            }
            active.clear(persist = true)
            assertEquals(0, active.clear(persist = true).count)
            assertTrue(root.frames().isEmpty())
            copy.writeText("blank recording")
            assertEquals(0, active.begin(copy.version()).count)
            store().use { other ->
                other.begin(drawing.version())
                other.add(50)
                other.publish(drawing.version())
            }
            active.add(25)
            active.checkCurrent()
            active.publish(copy.version())
            assertEquals(listOf(25), active.widths())
            active.begin(drawing.version())
            assertEquals(listOf(50), active.widths())
        }
    }

    @Test
    fun saveAsClonesTheSavedPrefixAndTheNewShotsWithoutAliasingTheSource() {
        copy.writeText("an independently encoded project")
        store().use { active ->
            active.record(17)
            val old = root.frames().single()
            active.add(18)
            active.publish(copy.version())
            assertEquals(3, root.frames().size)
            val originalCopy = root.frames().single { it != old && it.readBytes().contentEquals(old.readBytes()) }
            assertFalse(Files.isSameFile(old.toPath(), originalCopy.toPath()))
            assertEquals(listOf(17, 18), active.widths())
            assertEquals(1, active.savedStats(drawing.version()).count)
            active.clear(persist = true)
            assertEquals(listOf(old), root.frames())
            assertEquals(0, active.savedStats(copy.version()).count)
            active.begin(drawing.version())
            assertEquals(listOf(17), active.widths())
        }
    }

    @Test
    fun compactingASavedAndUnsavedMixNeverPublishesTheUnsavedTail() {
        store().use { active ->
            active.record(20, 4)
            active.add(24)
            active.add(25)
            active.compress(persist = true)
            assertEquals(listOf(20, 22, 24, 25), active.widths())
            store().use { viewer ->
                viewer.begin(drawing.version())
                assertEquals(listOf(20, 22, 23), viewer.widths())
            }
            active.clear()
            assertEquals(3, active.savedStats(drawing.version()).count)
            active.begin(drawing.version())
            active.add(30)
            active.clear(persist = true)
            assertEquals(0, active.savedStats(drawing.version()).count)
            assertTrue(root.frames().isEmpty())
            assertTrue(drafts().isEmpty())
        }
    }

    @Test
    fun aWriterThatStartedFromAnEmptySlotCannotReplaceANewRecordingInAnotherWindow() {
        store().use { late ->
            late.begin(drawing.version())
            late.add(19)
            store().use { first ->
                first.record(29)
                assertEquals(listOf(19), late.widths())
                rejected { late.publish(drawing.version()) }
                assertEquals(listOf(29), first.widths())
                assertEquals(1, late.stats().count)
                late.begin()
                late.add(21)
                rejected { late.publish(drawing.version()) }
            }
        }
        assertEquals(1, root.frames().size)
    }

    @Test
    fun aConcurrentIndexUpdateExpiresReadersExportsAndDestructiveCommands() {
        store().use { stale ->
            stale.record(10, 4)
            store().use { other ->
                other.begin(drawing.version())
                other.compress(persist = true)
                rejected { stale.checkCurrent() }
                rejected { stale.read(0) }
                rejected { stale.clear(persist = true) }
                rejected { stale.compress(persist = true) }
                rejected { stale.publish(drawing.version()) }
                assertEquals(listOf(10, 12, 13), other.widths())
            }
        }
    }

    @Test
    fun aDifferentArtworkAtTheSamePathNeverInheritsOrClearsTheOldRecording() {
        store().use { active ->
            active.record(27)
            val old = drawing.version()
            val original = drawing.resolveSibling("parked.revp")
            Files.move(drawing.toPath(), original.toPath())
            drawing.writeText("replacement file")
            rejected { active.savedStats(old) }
            assertEquals(0, active.begin(drawing.version()).count)
            active.clear(persist = true)
            Files.move(drawing.toPath(), copy.toPath())
            Files.move(original.toPath(), drawing.toPath())
            active.begin(drawing.version())
            assertEquals(listOf(27), active.widths())
        }
    }

    @Test
    fun galleryRenameChecksThePreMoveIdentityAndGalleryCopyOwnsIndependentFrames() {
        val renamed = directory.resolve("renamed.revp")
        val source = drawing.version()
        val missing = copy.version()
        assertFalse(missing.sameEntry(missing))
        assertFalse(directory.version().sameEntry(directory.version()))
        store().use { it.record(28, 2) }
        Files.move(drawing.toPath(), renamed.toPath())
        val target = renamed.version()
        assertTrue(source.sameEntry(target))
        store().use { gallery ->
            assertEquals(2, gallery.transfer(source, target, move = true).count)
            assertEquals(2, root.frames().size)
            val duplicate = renamed.copyTo(copy).version()
            assertEquals(2, gallery.transfer(target, duplicate, move = false).count)
            assertEquals(4, root.frames().size)
            gallery.begin(duplicate)
            assertEquals(listOf(28, 29), gallery.widths())
            gallery.clear(persist = true)
            gallery.begin(target)
            assertEquals(listOf(28, 29), gallery.widths())
            Files.move(renamed.toPath(), drawing.toPath())
            gallery.transfer(target, drawing.version(), move = true)
            assertEquals(listOf(28, 29), gallery.widths())
        }
    }

    @Test
    fun galleryTransfersRejectUnrelatedArtAndCannotReplaceAnotherRecording() {
        val old = drawing.version()
        store().use { it.record(30) }
        copy.writeText("unrelated")
        store().use { gallery ->
            rejected { gallery.transfer(old, copy.version(), move = false) }
            rejected { gallery.transfer(old, copy.version(), move = true) }
            copy.writeBytes(drawing.readBytes())
            store().use { it.record(40, file = copy) }
            rejected { gallery.transfer(old, copy.version(), move = false) }
            val parked = directory.resolve("parked.revp")
            Files.move(copy.toPath(), parked.toPath())
            Files.move(drawing.toPath(), copy.toPath())
            rejected { gallery.transfer(old, copy.version(), move = true) }
            Files.move(copy.toPath(), drawing.toPath())
            Files.move(parked.toPath(), copy.toPath())
            gallery.begin(drawing.version())
            assertEquals(listOf(30), gallery.widths())
            gallery.begin(copy.version())
            assertEquals(listOf(40), gallery.widths())
        }
    }

    @Test
    fun aStaleSourceAndAnEditedDestinationCannotBeClaimedByGalleryTransfer() {
        val old = drawing.version()
        store().use { it.record(23) }
        val target = drawing.copyTo(copy).version()
        copy.writeText("a different painting")
        store().use { gallery ->
            rejected { gallery.transfer(old, target, move = false) }
            drawing.writeText("newer content")
            rejected { gallery.transfer(old, copy.version(), move = false) }
            val updated = drawing.version()
            assertFalse(old.sameEntry(updated))
            val renamed = directory.resolve("renamed.revp")
            Files.move(drawing.toPath(), renamed.toPath())
            rejected { gallery.transfer(old, renamed.version(), move = true) }
            assertEquals(0, gallery.transfer(updated, renamed.version(), move = true).count)
            assertEquals(0, gallery.savedStats(renamed.version()).count)
        }
    }

    @Test
    fun aFailedCopyRollsBackStagedJpegsAndRetainsTheExistingSourceAndReplacedDraft() {
        copy.writeText("save as")
        val replaced = store().use { active ->
            active.record(31)
            active.add(32)
            val draft = drafts().single().frames().single()
            draft.writeText("new owner")
            rejected { active.publish(copy.version()) }
            assertEquals(2, root.frames().size)
            assertEquals(1, active.savedStats(drawing.version()).count)
            assertEquals(0, active.savedStats(copy.version()).count)
            assertEquals(31, active.read(0).width)
            draft
        }
        store().use {
            it.begin()
            it.add(34)
        }
        assertEquals("new owner", replaced.readText())
    }

    @Test
    fun corruptOrOversizedIndicesFailBeforeAnyFrameIsReadOrDeleted() {
        store().use { it.record(24, 2) }
        val index = root.recordings().single()
        val original = index.readBytes()
        val images = root.frames().associateWith { it.readBytes() }
        fun reject(bytes: ByteArray) {
            index.writeBytes(bytes)
            store().use { reader -> rejected(FileError.DAMAGED) { reader.begin(drawing.version()) } }
            images.forEach { (file, data) -> assertContentEquals(data, file.readBytes()) }
        }
        fun recalculate(bytes: ByteArray): ByteArray {
            val checksum = CRC32().apply { update(bytes, 0, bytes.size - 4) }
            ByteBuffer.wrap(bytes).putInt(bytes.size - 4, checksum.value.toInt())
            return bytes
        }
        reject(original.copyOf(8))
        reject(original + 0.toByte())
        reject(original.copyOf().also { it[6] = (it[6].toInt() xor 1).toByte() })
        reject(recalculate(original.copyOf().also { ByteBuffer.wrap(it).putInt(36, 20_001) }))
        reject(recalculate(original.copyOf().also { ByteBuffer.wrap(it).putInt(56, 3841) }))
        reject(recalculate(original.copyOf().also { ByteBuffer.wrap(it).putInt(64, 0) }))
        reject(recalculate(original.copyOf().also { original.copyInto(it, 104, 40, 56) }))
        // 65 individually valid 64 MiB entries exceed the aggregate budget without allocating any payload.
        val bloated = ByteBuffer.allocate(44 + 65 * 64).put(original, 0, 36).putInt(65)
        repeat(65) {
            bloated.putLong(0L).putLong(it.toLong()).putInt(1).putInt(1)
                .putInt(64 * 1024 * 1024).putInt(0).put(ByteArray(32))
        }
        reject(recalculate(bloated.array()))
        index.writeBytes(original)
        store().use { assertEquals(2, it.begin(drawing.version()).count) }
    }

    @Test
    fun damagedFramesCannotBeDecodedOrDeletedAsThoughTheyWereUnchanged() {
        store().use { active ->
            active.record(18)
            val frame = root.frames().single()
            val time = Files.getLastModifiedTime(frame.toPath())
            val damaged = frame.readBytes()
            val middle = damaged.size / 2
            damaged[middle] = (damaged[middle].toInt() xor 1).toByte()
            frame.writeBytes(damaged)
            Files.setLastModifiedTime(frame.toPath(), time)
            val issue = assertFailsWith<FileFailure> { active.read(0) }.issue
            assertTrue(issue == FileError.DAMAGED || issue == FileError.CHANGED)
            frame.writeText("external replacement")
            rejected { active.dimensions(0) }
            rejected { active.clear(persist = true) }
            rejected { active.publish(drawing.version()) }
            assertEquals("external replacement", frame.readText())
            assertEquals(1, active.stats().count)
        }
    }

    @Test
    fun aBusyWriterLeavesTheIndexUnchangedAndAllowsARetry() {
        store().use { active ->
            active.record(18)
            active.add(20)
            val lock = root.resolve("store.lock")
            FileChannel.open(lock.toPath(), WRITE).use { channel ->
                channel.lock().use {
                    rejected(FileError.WRITE) { active.publish(drawing.version()) }
                    assertEquals(1, active.savedStats(drawing.version()).count)
                    assertEquals(listOf(18, 20), active.widths())
                }
            }
            assertEquals(2, active.publish(drawing.version()).count)
        }
    }

    @Test
    fun recoveryOnlyCollectsUnleasedMarkedDraftFramesAndLeavesUnrelatedFilesAlone() {
        fun abandoned(number: Int, marker: String): File {
            val draft = root.resolve("draft-$number")
            assertTrue(draft.mkdirs())
            draft.resolve("draft.lock").writeText(marker)
            return draft.resolve("frame-${UUID.randomUUID()}.jpg").apply { writeText("draft") }
        }
        val token = "ReveriePaint timelapse draft 1"
        val orphan = abandoned(1234, token)
        val other = orphan.resolveSibling("notes.txt").apply { writeText("notes") }
        val locked = abandoned(1235, token)
        val foreign = abandoned(1236, "unrelated draft")
        FileChannel.open(locked.resolveSibling("draft.lock").toPath(), WRITE).use { channel ->
            channel.lock().use {
                store().use { first ->
                    first.begin()
                    first.add(24)
                    assertFalse(orphan.exists())
                    assertEquals("notes", other.readText())
                    assertTrue(foreign.exists())
                    assertTrue(locked.exists())
                    store().use { second ->
                        second.begin()
                        second.add(36)
                        assertEquals(listOf(24), first.widths())
                        assertEquals(listOf(36), second.widths())
                    }
                    assertEquals(listOf(24), first.widths())
                }
            }
        }
        store().use {
            it.begin()
            it.add(32)
        }
        assertFalse(locked.exists())
        assertTrue(foreign.exists())
    }

    @Test
    fun aSymlinkCannotRedirectRecordingWritesOrReplayToAnotherDirectory() {
        root.parentFile.mkdirs()
        val destination = directory.resolve("elsewhere").apply { mkdir() }
        try {
            try {
                Files.createSymbolicLink(root.toPath(), destination.toPath())
            } catch (error: java.io.IOException) {
                if (File.separatorChar != '\\') throw error
                assumeTrue("Directory symlink unavailable", false)
            }
            // Wine may report success without creating a filesystem entry.
            if (File.separatorChar == '\\') {
                assumeTrue("Directory symlink unavailable", !Files.notExists(root.toPath(), NOFOLLOW_LINKS))
            }
            assertTrue(Files.isSymbolicLink(root.toPath()))
            store().use { active ->
                rejected { active.begin(drawing.version()) }
                active.begin()
                rejected { active.add(25) }
            }
            assertTrue(destination.listFiles().orEmpty().isEmpty())
        } finally {
            if (Files.isSymbolicLink(root.toPath())) Files.delete(root.toPath())
        }
    }
}
