// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopTemplateStore
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class StaticImageImportTest {
    private val folder = createTempDirectory("still-import").toFile()
    private val gif = folder.resolve("Badge.GiF")
    private val bmp = folder.resolve("Paper.BMP")

    @AfterTest fun cleanup() {
        Core.closeDocument()
        folder.deleteRecursively()
    }

    private fun pixels(index: Int, size: Int) = IntArray(size).also { assertTrue(Core.readLayer(index, it)) }

    @Test fun documentsPreserveEveryPixelBeyondBrushSizeWhileThumbnailsStaySmall() {
        val image = BufferedImage(4097, 15, BufferedImage.TYPE_BYTE_BINARY)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            image.setRGB(x, y, if ((x + y) % 3 == 0) -1 else -0x1000000)
        }
        val expected = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        for (file in listOf(bmp, gif)) {
            assertTrue(ImageIO.write(image, file.extension.lowercase(), file))
            val source = file.readBytes()
            val preview = assertNotNull(readRecentPreview(file))
            assertEquals(preview.copy(image = null), readRecentPreview(file, metadataOnly = true))
            assertEquals(4097 to 15, preview.width to preview.height)
            assertEquals(384, assertNotNull(preview.image).width)
            assertEquals(2048, readReference(file).width)
            assertFalse(DocumentFiles.open(file))
            assertContentEquals(expected, pixels(0, expected.size))
            assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { DocumentFiles.export(file) }.issue)
            assertContentEquals(source, file.readBytes())
        }
    }

    // A 2×1 local palette inside a 4×3 transparent logical screen, with (1,1) opaque.
    private val frame = "GIF89a".encodeToByteArray() + byteArrayOf(
        4, 0, 3, 0, 0, 0, 0,
        0x21, -7, 4, 1, 0, 0, 1, 0,
        0x2c, 1, 0, 1, 0, 2, 0, 1, 0, -128, 0, 0, 0, -1, 0, -1,
        2, 2, 0x44, 0x0a, 0, 0x3b,
    )

    @Test fun offsetGifIsCenteredByLogicalScreenAndRemainsAnIndependentUndoableLayer() {
        gif.writeBytes(frame)
        assertTrue(Core.newDocument(8, 7, 0))
        val count = Core.info().layers.size
        importImageLayer(gif, fit = true)
        assertEquals("Badge", Core.info().layers.last().name)
        val alpha = IntArray(8 * 7) { if (it == 3 * 8 + 3) 255 else 0 }
        assertEquals(alpha.toList(), pixels(count, alpha.size).map { it ushr 24 })
        assertTrue(Core.undo())
        assertEquals(count, Core.info().layers.size)
        assertTrue(Core.redo())
        assertEquals(alpha.toList(), pixels(count, alpha.size).map { it ushr 24 })
        assertContentEquals(frame, gif.readBytes())
    }

    @Test fun bmpPhysicalResolutionUsesSquarePixelsAndFollowsTheTemplateAndSavedDocument() {
        val image = BufferedImage(13, 5, BufferedImage.TYPE_3BYTE_BGR)
        image.setRGB(2, 4, 0xff332211.toInt())
        assertTrue(ImageIO.write(image, "bmp", bmp))
        val bytes = bmp.readBytes()
        val header = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        header.putInt(38, 23622).putInt(42, 23622)
        bmp.writeBytes(bytes)
        checkGalleryDocument(bmp)
        assertEquals(600, readRecentPreview(bmp, metadataOnly = true)?.dpi)
        assertEquals(600, DesktopTemplateStore(folder).importFile(bmp, "Paper").templates.single().dpi)
        val opened = DocumentFiles.load(bmp)
        assertEquals(600, opened.metadata.dpi)
        assertEquals(0xff332211.toInt(), pixels(0, 65)[54])
        val saved = folder.resolve("drawing.ora")
        DocumentFiles.saveProject(saved, null, opened.metadata)
        assertEquals(600, DocumentFiles.load(saved).metadata.dpi)
        header.putInt(42, 11811)
        bmp.writeBytes(bytes)
        assertNull(DocumentFiles.load(bmp).metadata.dpi)
    }

    @Test fun damagedOrAnimatedInputNeverReplacesTheDocumentOrPublishesATemplate() {
        assertTrue(Core.newDocument(13, 17))
        val before = Core.info()
        val store = DesktopTemplateStore(folder)
        fun reject(file: File, bytes: ByteArray, issue: FileError) {
            file.writeBytes(bytes)
            assertEquals(issue, assertFailsWith<FileFailure> { DocumentFiles.open(file) }.issue)
            assertEquals(issue, assertFailsWith<FileFailure> { importImageLayer(file, fit = true) }.issue)
            assertNull(readRecentPreview(file))
            assertFailsWith<FileFailure> { checkGalleryDocument(file) }
            assertFailsWith<FileFailure> { store.importFile(file, "bad") }
            assertTrue(store.load().templates.isEmpty())
            assertEquals(before, Core.info())
            assertContentEquals(bytes, file.readBytes())
        }
        reject(gif, frame.copyOf(frame.lastIndex) + frame.copyOfRange(13, frame.size), FileError.FEATURES)
        reject(gif, frame.copyOf(frame.lastIndex), FileError.DAMAGED)
        reject(gif, frame.copyOf().apply { this[7] = 33 }, FileError.LIMIT)
        // A short palette with only one entry. The last pixel uses a missing second entry.
        val indexed = ByteBuffer.allocate(62).order(LITTLE_ENDIAN)
        indexed.putShort(0x4d42).putInt(62).putInt(0).putInt(58)
        indexed.putInt(40).putInt(2).putInt(1).putShort(1).putShort(8)
        indexed.putInt(46, 1).put(59, 1)
        reject(bmp, indexed.array(), FileError.DAMAGED)
        reject(bmp, indexed.putInt(30, 1).array(), FileError.FEATURES)
        reject(bmp, indexed.putInt(22, Int.MIN_VALUE).array(), FileError.LIMIT)
    }
}
