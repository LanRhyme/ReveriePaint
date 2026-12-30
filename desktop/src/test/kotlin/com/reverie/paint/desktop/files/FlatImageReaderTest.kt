// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopTemplateStore
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.*

class FlatImageReaderTest {
    private val directory = Files.createTempDirectory("paint-import-").toFile()

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun canvas(w: Int, h: Int): IntArray {
        val pixels = Random(12).run { IntArray(w * h) { nextInt() } }
        pixels[0] = 0x01020304
        val ink = LayerInfo(1, "Ink", true, 255)
        assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(pixels), 0))
        assertTrue(Core.render(pixels))
        return pixels
    }

    @Test fun reopensOneAndManyStripsAndLosslessWebpWithStraightAlphaAndOriginalDpi() {
        for ((w, h, ext) in listOf(Triple(1, 1, "tif"), Triple(227, 335, "TIFF"), Triple(119, 137, "WebP"))) {
            val expected = canvas(w, h)
            val dpi = if (ext == "WebP") null else 600
            val file = directory.resolve("插图.$ext")
            DocumentFiles.export(file, dpi = 600)
            val bytes = file.readBytes()
            canvas(3, 7)
            val before = Core.info()
            checkGalleryDocument(file)
            val metadata = assertNotNull(readRecentPreview(file, metadataOnly = true))
            assertEquals(RecentPreview(null, w, h, 1, dpi = dpi), metadata)
            val reference = readReference(file)
            assertEquals(w to h, reference.width to reference.height)
            assertEquals(before, Core.info())
            val loaded = DocumentFiles.load(file)
            assertFalse(loaded.writable)
            assertEquals(dpi, loaded.metadata.dpi)
            val actual = IntArray(w * h)
            assertTrue(Core.readLayer(0, actual))
            assertContentEquals(expected, actual)
            assertContentEquals(bytes, file.readBytes())
        }
    }

    @Test fun scaledGalleryAndTemplatePreviewsKeepFullDimensionsWithoutInstallingTheImage() {
        val store = DesktopTemplateStore(directory)
        for (ext in listOf("webp", "tiff")) {
            canvas(1536, 96)
            val file = directory.resolve("photo.$ext")
            DocumentFiles.export(file, dpi = 600)
            val before = Core.info()
            val preview = assertNotNull(readRecentPreview(file))
            assertEquals(preview.copy(image = null), readRecentPreview(file, metadataOnly = true))
            val image = assertNotNull(preview.image)
            assertEquals(384, image.width)
            assertEquals(24, image.height)
            val template = store.importFile(file, "Sketch").templates.first { it.filePath.endsWith(".$ext") }
            assertEquals(1536, template.width)
            assertEquals(96, template.height)
            assertEquals(if (ext == "webp") 300 else 600, template.dpi)
            assertEquals(before, Core.info())
        }
    }

    @Test fun previewsOfSinglePixelRowsAndColumnsKeepTransparentAndOpaqueAlpha() {
        for ((w, h, color) in listOf(Triple(1537, 1, 0), Triple(1, 1537, 0xff102030.toInt()))) {
            val pixels = IntArray(w * h) { color }
            val layer = LayerInfo(1, "Ink", true, 255)
            assertTrue(Core.replaceDocument(w, h, listOf(layer), arrayOf(pixels), 0))
            for (extension in listOf("webp", "tif")) {
                val file = directory.resolve("line.$extension")
                DocumentFiles.export(file)
                val thumb = assertNotNull(readRecentPreview(file)?.image)
                assertEquals(minOf(w, 384), thumb.width)
                assertEquals(minOf(h, 384), thumb.height)
                val sample = IntArray(thumb.width * thumb.height)
                thumb.readPixels(sample)
                assertTrue(sample.all { it == color })
            }
        }
    }

    private fun rejects(file: File, bytes: ByteArray, issue: FileError) {
        val before = Core.info()
        file.writeBytes(bytes)
        assertEquals(issue, assertFailsWith<FileFailure> { DocumentFiles.load(file) }.issue)
        assertEquals(issue, assertFailsWith<FileFailure> { importImageLayer(file, fit = true) }.issue)
        assertFailsWith<FileFailure> { checkGalleryDocument(file) }
        assertNull(readRecentPreview(file))
        assertEquals(before, Core.info())
        assertContentEquals(bytes, file.readBytes())
    }

    private fun ByteArray.changed(offset: Int, value: Int): ByteArray =
        copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value) }

    @Test fun rejectsTiffOverrunsExtraPagesAndUnsupportedPixelLayoutsBeforeChangingTheDocument() {
        canvas(256, 131)
        val file = directory.resolve("proof.tif")
        DocumentFiles.export(file)
        val good = file.readBytes()
        rejects(file, good.copyOf(good.size - 1), FileError.DAMAGED)
        rejects(file, good.changed(18, Core.MAX_SIDE + 1), FileError.LIMIT)
        if (!archiveCodec.limits.fits(8192, 8192, 1)) {
            rejects(file, good.changed(18, 8192).changed(30, 8192), FileError.LIMIT)
        }
        rejects(file, good.changed(54, 5), FileError.FEATURES) // LZW
        rejects(file, good.changed(74, Int.MAX_VALUE), FileError.DAMAGED) // strip count
        rejects(file, good.changed(174, 1), FileError.FEATURES) // associated alpha
        rejects(file, good.changed(178, 8), FileError.FEATURES) // next IFD
        rejects(file, good.changed(190, 0), FileError.DAMAGED) // DPI
        rejects(file, good.changed(206, 0), FileError.DAMAGED) // first strip offset
        rejects(file, good.changed(218, -1), FileError.DAMAGED) // first strip byte count
    }

    @Test fun rejectsBrokenExtendedWebpOversizeAndTruncatedBitstreamsEvenWithConsistentChunkLengths() {
        canvas(120, 90)
        val file = directory.resolve("proof.webp")
        DocumentFiles.export(file)
        val good = file.readBytes()
        rejects(file, good.copyOf(good.size - 2), FileError.DAMAGED)
        rejects(file, good.copyOf().also { it[15] = 'X'.code.toByte() }, FileError.FEATURES)
        rejects(file, good.changed(16, Int.MAX_VALUE), FileError.DAMAGED)
        rejects(file, good.changed(21, Core.MAX_SIDE), FileError.LIMIT)
        if (!archiveCodec.limits.fits(8192, 8192, 1)) {
            rejects(file, good.changed(21, (8191 shl 14) or 8191), FileError.LIMIT)
        }
        rejects(file, good.changed(21, -1), FileError.DAMAGED)
        val partial = good.copyOf(128).changed(4, 120).changed(16, 108)
        rejects(file, partial, FileError.DAMAGED)
        val store = DesktopTemplateStore(directory)
        assertFailsWith<FileFailure> { store.importFile(file, "Sketch") }
        assertTrue(store.load().templates.isEmpty())
    }
}
