// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.checkGalleryRename
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.studio.home.HomeArtwork
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.*
import java.util.zip.ZipEntry
import kotlin.test.*

class ProjectArchiveCapacityTest {
    private val directory = Files.createTempDirectory("large project ").toFile()
    private val oldLimit = 384L shl 20
    private val limit = archiveCodec.limits.projectArchiveBytes()

    @AfterTest fun cleanup() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    /** Leave holes on disk. A full size fixture would exceed the test worker's heap. */
    private fun sparse(file: File, length: Long, tail: ByteArray, start: ByteArray = byteArrayOf()) {
        FileChannel.open(file.toPath(), CREATE_NEW, WRITE, SPARSE).use { output ->
            fun write(bytes: ByteArray) {
                val data = ByteBuffer.wrap(bytes)
                while (data.hasRemaining()) check(output.write(data) > 0)
            }
            write(start)
            output.position(length - tail.size)
            write(tail)
        }
        assertEquals(length, file.length())
    }

    /** Insert a gap before the directory. The PNGs, entry offsets and checksums stay untouched. */
    private fun paddedProject(format: RasterFormat): File {
        val seed = directory.resolve("seed.${format.extension}")
        DocumentFiles.save(seed)
        val bytes = seed.readBytes()
        val record = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        val end = bytes.size - 22
        assertEquals(0x06054b50, record.getInt(end))
        val oldOffset = record.getInt(end + 16)
        val length = minOf(limit, oldLimit + 4096)
        record.putInt(end + 16, (length - bytes.size + oldOffset).toInt())
        val file = directory.resolve("large.${format.extension.uppercase()}")
        sparse(file, length, bytes.copyOfRange(oldOffset, bytes.size), bytes.copyOf(oldOffset))
        return file
    }

    private fun rejects(issue: FileError, block: () -> Unit) {
        assertEquals(issue, assertFailsWith<FileFailure>(block = block).issue)
    }

    @Test fun pixelBudgetDoesNotOverflowOrRaiseUnrelatedImportLimits() {
        val tiny = archiveCodec.limits.copy(maxTotalPixels = 1024, maxPixels = 512)
        val medium = tiny.copy(maxTotalPixels = 64 shl 20, maxPixels = 16 shl 20)
        assertEquals(oldLimit, tiny.projectArchiveBytes())
        assertTrue(medium.projectArchiveBytes() > oldLimit)
        assertTrue(medium.copy(maxPixels = 32 shl 20).projectArchiveBytes() > medium.projectArchiveBytes())
        assertTrue(medium.copy(maxTotalPixels = 80 shl 20).projectArchiveBytes() > medium.projectArchiveBytes())
        assertEquals(0xffff_ffffL, medium.copy(maxTotalPixels = Int.MAX_VALUE, maxPixels = Int.MAX_VALUE)
            .projectArchiveBytes())
        for (ext in listOf("png", "psd", "kra", "gbr", "revp", "ora")) {
            val file = directory.resolve("asset.$ext")
            sparse(file, oldLimit + 1, byteArrayOf(0))
            rejects(FileError.LIMIT) { checkFileSize(file) }
            if (ext !in DocumentFiles.projectExtensions) rejects(FileError.LIMIT) { checkDocumentSize(file) }
            assertTrue(file.delete())
        }
    }

    @Test fun galleryRecoveryAndSaveAcceptTheSameLargeArchives() {
        for (format in RasterFormat.entries) {
            assertTrue(Core.newDocument(7, 5))
            val file = paddedProject(format)
            assertEquals(file.length(), checkDocumentSize(file))
            assertEquals(7, readRecentPreview(file, metadataOnly = true)?.width)
            val version = FileVersion.recoveryFile(file.toPath())
            assertEquals(5, readRecoveryPreview(version)?.height)
            val item = HomeArtwork(file.path, "large", file.lastModified(), fileSize = file.length())
            assertNotNull(checkGalleryRename(item, "valid").file)
            checkGalleryDocument(file)
            assertTrue(Core.newDocument(3, 3))
            assertTrue(assertIs<OpenedDocument>(openForDisplay(version, recovery = true)).writable)
            assertEquals(7, Core.info().width)
            val newVersion = DocumentFiles.saveProject(file, previous = version, destination = version)
            newVersion.checkCurrent()
            assertTrue(file.length() < 1024 * 1024)
            assertTrue(DocumentFiles.open(file))
        }
    }

    @Test fun sizeAndCentralDirectoryChecksPrecedeLayerDecodingAndOverwrite() {
        assertTrue(Core.newDocument(5, 4))
        val before = Core.info()
        for (format in RasterFormat.entries) {
            val file = directory.resolve("denied.${format.extension}")
            sparse(file, limit + 1, byteArrayOf(0))
            rejects(FileError.LIMIT) { DocumentFiles.open(file) }
            rejects(FileError.LIMIT) { DocumentFiles.save(file) }
            assertEquals(limit + 1, file.length())
            assertNull(readRecentPreview(file))
            assertTrue(file.delete())

            // A huge untrusted CEN size must be rejected by openBoundedZip before ZipFile allocates it.
            val end = ByteBuffer.allocate(22).order(LITTLE_ENDIAN).putInt(0, 0x06054b50)
                .putShort(8, 1).putShort(10, 1).putInt(12, 300 shl 20).array()
            sparse(file, (300L shl 20) + end.size, end)
            rejects(FileError.LIMIT) { checkGalleryDocument(file) }
            rejects(FileError.LIMIT) { openForDisplay(FileVersion.observe(file)) }
            rejects(FileError.LIMIT) { DocumentFiles.save(file) }
            assertEquals(before, Core.info())
        }
    }

    @Test fun failedPublicationKeepsTheDestinationAndRemovesTheTemporaryFile() {
        val file = directory.resolve("kept.ora").apply { writeText("previous") }
        val target = FileVersion.observe(file)
        rejects(FileError.LIMIT) {
            publishProjectArchive(target, RasterFormat.ORA, maxBytes = 64) { zip ->
                zip.putNextEntry(ZipEntry("mimetype"))
                zip.write(1)
                zip.closeEntry()
            }
        }
        target.checkCurrent()
        rejects(FileError.LIMIT) {
            fileIO(FileError.WRITE) {
                publishProjectArchive(target, RasterFormat.ORA) { zip ->
                    repeat(500) {
                        zip.putNextEntry(ZipEntry("extra/$it"))
                        zip.closeEntry()
                    }
                }
            }
        }
        assertEquals("previous", file.readText())
        target.checkCurrent()
        assertEquals(listOf(file), directory.listFiles()!!.toList())
    }

    @Test fun staticExportsRespectTheirOwnImportLimitsBeforeReplacingFiles() {
        val file = directory.resolve("kept.kra").apply { writeText("previous") }
        val target = FileVersion.observe(file)
        rejects(FileError.LIMIT) {
            publishKra(target, maxBytes = 64) { zip ->
                zip.putNextEntry(ZipEntry("mimetype"))
                zip.write(1)
                zip.closeEntry()
            }
        }
        target.checkCurrent()
        assertEquals("previous", file.readText())
        assertEquals(listOf(file), directory.listFiles()!!.toList())
        val maxWebp = minOf(RASTER_BYTES, Runtime.getRuntime().maxMemory() / 4)
        checkWebpSize(maxWebp)
        rejects(FileError.LIMIT) { checkWebpSize(maxWebp + 1) }
    }

    @Test fun evenAValidDirectoryCannotOverwriteALateReplacement() {
        val file = directory.resolve("working.revp").apply { writeText("saved") }
        val target = FileVersion.observe(file)
        rejects(FileError.CHANGED) {
            publishProjectArchive(target, RasterFormat.REVP) { zip ->
                zip.putNextEntry(ZipEntry("mimetype"))
                zip.write(1)
                zip.closeEntry()
                file.writeText("external replacement")
            }
        }
        assertEquals("external replacement", file.readText())
        assertEquals(listOf(file), directory.listFiles()!!.toList())
    }

    @Test fun boundedCopiesRequireExactlyTheCapturedSize() {
        val bytes = ByteArray(131073) { it.toByte() }
        val target = ByteArrayOutputStream()
        bytes.inputStream().copyDocumentTo(target, bytes.size.toLong())
        assertContentEquals(bytes, target.toByteArray())
        for (delta in listOf(-1L, 1L)) {
            target.reset()
            val size = bytes.size + delta
            rejects(FileError.CHANGED) { bytes.inputStream().copyDocumentTo(target, size) }
            assertTrue(target.size() <= size)
        }
    }
}
