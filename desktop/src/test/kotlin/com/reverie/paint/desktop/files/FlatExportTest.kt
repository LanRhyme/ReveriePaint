// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.writeTiff
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.imageio.plugins.tiff.TIFFDirectory
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.ImageInfo
import kotlin.random.Random
import kotlin.test.*

class FlatExportTest {
    private val directory = Files.createTempDirectory("paint-flat-").toFile()

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun canvas(w: Int, h: Int): IntArray {
        val pixels = Random(5).run { IntArray(w * h) { nextInt() } }
        val ink = LayerInfo(1, "Ink", true, 255)
        assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(pixels), 0))
        assertTrue(Core.render(pixels))
        return pixels
    }

    @Test fun webpUsesLosslessEncodingAndPreservesStraightAlpha() {
        val w = 117
        val h = 91
        val expected = canvas(w, h)
        val before = Core.info()
        val file = directory.resolve("画.webP")
        DocumentFiles.export(file)
        val bytes = file.readBytes()
        assertEquals("RIFF", bytes.decodeToString(0, 4))
        assertEquals("WEBPVP8L", bytes.decodeToString(8, 16))
        // An intermediate SkImage premultiplies the colors and loses precision at low alpha.
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        val decoded = IntArray(w * h)
        Data.makeFromBytes(bytes).use { encoded ->
            Codec.makeFromData(encoded).use { codec ->
                Bitmap().use { bitmap ->
                    assertTrue(bitmap.allocPixels(info))
                    codec.readPixels(bitmap)
                    val raw = assertNotNull(bitmap.readPixels(info, w * 4, 0, 0))
                    ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(decoded)
                }
            }
        }
        assertContentEquals(expected, decoded)
        assertEquals(before, Core.info())
    }

    @Test fun tiffStoresResolutionAndAlphaInBothOneAndManyStrips() {
        for ((w, h, ext) in listOf(Triple(1, 1, "tif"), Triple(227, 335, "TIFF"))) {
            val expected = canvas(w, h)
            val before = Core.info()
            val file = directory.resolve("画.$ext")
            DocumentFiles.export(file, dpi = 600)
            ImageIO.createImageInputStream(file).use { stream ->
                val reader = ImageIO.getImageReaders(stream).next()
                try {
                    assertTrue(reader.formatName.uppercase() in setOf("TIFF", "TIF"))
                    reader.input = stream
                    val tags = TIFFDirectory.createFromMetadata(reader.getImageMetadata(0))
                    assertEquals(2, tags.getTIFFField(296).getAsInt(0))
                    assertEquals(600.0, tags.getTIFFField(282).getAsDouble(0))
                    assertEquals(600.0, tags.getTIFFField(283).getAsDouble(0))
                    assertEquals(2, tags.getTIFFField(338).getAsInt(0))
                    val image = reader.read(0)
                    assertContentEquals(expected, image.getRGB(0, 0, w, h, null, 0, w))
                } finally {
                    reader.dispose()
                }
            }
            assertEquals(before, Core.info())
        }
    }

    @Test fun invalidSizesFailBeforeReadingAndFailedTiffPreservesPreviousFile() {
        for (size in listOf(-1, 0, 65535)) {
            val stream = ByteArrayOutputStream()
            assertFailsWith<IllegalArgumentException> {
                writeTiff(stream, size, size, 300) { _, _, _ -> fail("must reject dimensions first") }
            }
            assertEquals(0, stream.size())
        }
        canvas(3, 2)
        val file = directory.resolve("existing.tif")
        file.writeText("existing")
        assertFailsWith<FileFailure> { DocumentFiles.export(file, dpi = 0) }
        assertEquals("existing", file.readText())
        assertEquals(listOf(file), directory.listFiles()!!.toList())
    }
}
