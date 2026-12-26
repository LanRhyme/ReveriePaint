// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.roundToInt
import kotlin.test.*

class ImageDpiTest {
    private val directory = Files.createTempDirectory("reverie-dpi").toFile()
    private val image = BufferedImage(24, 8, BufferedImage.TYPE_INT_ARGB).apply {
        for (y in 0 until height) for (x in 0 until 16) setRGB(x, y, 0x80102030.toInt() + x)
    }

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun bytes(png: Boolean, dpi: Int? = null) = ByteArrayOutputStream().apply {
        if (png) writePng(this, image, dpi) else writeJpeg(this, image, dpi)
    }.toByteArray()

    private fun load(data: ByteArray, png: Boolean): Int? {
        val file = File(directory, if (png) "像素图.png" else "照片.jpg")
        file.writeBytes(data)
        return importImage(file, png)
    }

    private fun ByteArray.dpi(png: Boolean): Int? = MemoryCacheImageInputStream(inputStream()).use { input ->
        val dpi = input.physicalDpi(png)
        assertEquals(0L, input.streamPosition)
        dpi
    }

    private fun ByteArray.physicalChunk(): ByteBuffer? {
        val input = ByteBuffer.wrap(this)
        input.position(8)
        while (input.remaining() >= 12) {
            val size = input.int
            when (input.int) {
                0x70485973 -> {
                    assertEquals(9, size)
                    return input
                }
                0x49444154 -> return null
            }
            input.position(input.position() + size + 4)
        }
        return null
    }

    @Test
    fun pngPhysicalPixelsAndJfifDensityRoundTripAtTheBounds() {
        for (dpi in listOf(72, 73, 96, 144, 300, 600, 1199, 1200)) {
            val png = bytes(true, dpi)
            val physical = assertNotNull(png.physicalChunk())
            val perMeter = (dpi / .0254).roundToInt()
            assertEquals(perMeter, physical.int)
            assertEquals(perMeter, physical.int)
            assertEquals(1, physical.get().toInt())
            assertEquals(dpi, load(png, true))
            assertEquals(image.getRGB(0, 0), Core.pick(0, 0))
            assertEquals(0, Core.pick(23, 7))

            val jpeg = bytes(false, dpi)
            assertEquals("JFIF\u0000", jpeg.decodeToString(6, 11))
            assertEquals(1, jpeg[13].toInt())
            assertEquals(dpi, ByteBuffer.wrap(jpeg).getShort(14).toInt())
            assertEquals(dpi, ByteBuffer.wrap(jpeg).getShort(16).toInt())
            assertEquals(dpi, load(jpeg, false))
            assertEquals(-1, Core.pick(23, 7))
        }
    }

    @Test
    fun noPhysicalUnitsStillImportsTheRasterAndLeavesTheDefaultToTheHost() {
        val png = bytes(true)
        assertNull(png.physicalChunk())
        assertNull(load(png, true))
        assertEquals(image.width, Core.info().width)
        assertEquals(image.getRGB(0, 0), Core.pick(0, 0))
        val jpeg = bytes(false)
        assertEquals(0, jpeg[13].toInt())
        assertNull(load(jpeg, false))
        assertEquals("照片", Core.info().layers.single().name)
        assertEquals(-1, Core.pick(23, 7))
    }

    private fun chunk(x: Int, y: Int = x, unit: Int = 1): ByteArray {
        val data = ByteBuffer.allocate(21).putInt(9).putInt(0x70485973).putInt(x).putInt(y).put(unit.toByte())
        val crc = CRC32().apply { update(data.array(), 4, 13) }
        return data.putInt(crc.value.toInt()).array()
    }

    @Test
    fun pngAcceptsOnlyIsotropicMetricValuesAndHandlesUnsignedFieldsWithoutOverflow() {
        val png = bytes(true)
        fun inserted(data: ByteArray) = png.copyOfRange(0, 33) + data + png.copyOfRange(33, png.size)
        assertEquals(300, load(inserted(chunk(11811)), true))
        assertEquals(72, load(inserted(chunk(2834)), true))
        for (invalid in listOf(
            chunk(11811, 11810), chunk(11811, unit = 0), chunk(0), chunk(2795), chunk(47283), chunk(-1),
        )) {
            assertNull(load(inserted(invalid), true))
            assertEquals(image.getRGB(3, 1), Core.pick(3, 1))
        }
        assertNull(inserted(chunk(3780) + chunk(11811)).dpi(true))
        val late = png.copyOfRange(0, png.size - 12) + chunk(11811) + png.copyOfRange(png.size - 12, png.size)
        assertNull(late.dpi(true))
    }

    @Test
    fun jpegSupportsCentimetersAndPreservesExifOrientation() {
        val jpeg = bytes(false, 144)
        fun patch(x: Int, y: Int = x, unit: Int = 1) = ByteBuffer.wrap(jpeg.copyOf())
            .put(13, unit.toByte()).putShort(14, x.toShort()).putShort(16, y.toShort()).array()
        val decoded = ImageIO.read(jpeg.inputStream())
        val rotated = patch(118, unit = 2).withOrientation(6)
        assertEquals(300, load(rotated, false))
        assertEquals(image.height, Core.info().width)
        assertEquals(image.width, Core.info().height)
        assertEquals(decoded.getRGB(0, image.height - 1), Core.pick(0, 0))
        for (invalid in listOf(
            patch(72, 73), patch(0), patch(71), patch(1201), patch(65535), patch(300, unit = 0),
            patch(28, unit = 2), patch(473, unit = 2),
        )) {
            assertNull(load(invalid, false))
            assertEquals(decoded.getRGB(0, 0), Core.pick(0, 0))
        }
    }

    @Test
    fun metadataProbeSkipsUnrelatedPayloadsAndStopsAtItsBounds() {
        val jpeg = bytes(false, 300)
        val soi = jpeg.copyOfRange(0, 2)
        val rest = jpeg.copyOfRange(2, jpeg.size)
        val comment = byteArrayOf(-1, -2, 0, 6, 1, 2, 3, 4)
        assertEquals(300, (soi + comment + rest).dpi(false))
        assertEquals(300, (soi + byteArrayOf(-1) + rest).dpi(false))
        assertNull((soi + ByteArray(64) { -1 } + rest).dpi(false))
        val tooMany = ByteArray(256 * comment.size) { comment[it % comment.size] }
        assertNull((soi + tooMany + rest).dpi(false))
        assertNull((soi + byteArrayOf(-1, -38) + rest).dpi(false))
        assertNull((soi + byteArrayOf(-1, -32, 0, 1)).dpi(false))
        assertNull(jpeg.copyOf(15).dpi(false))
        assertNull((ByteArray(8) + ByteBuffer.allocate(8).putInt(-1).putInt(0x74455874).array()).dpi(true))
    }

    @Test
    fun brokenImagesAndInvalidExportDpiDoNotWriteOrReplaceAValidDrawing() {
        assertTrue(Core.newDocument(3, 1))
        val before = Core.info()
        val png = bytes(true, 300)
        val offset = assertNotNull(png.physicalChunk()).position()
        png[offset] = (png[offset].toInt() xor 1).toByte()
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { load(png, true) }.issue)
        val jpeg = bytes(false, 300).also { it[0] = 0 }
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { load(jpeg, false) }.issue)
        assertEquals(before, Core.info())
        for (dpi in listOf(Int.MIN_VALUE, 0, 71, 1201, Int.MAX_VALUE)) {
            val out = ByteArrayOutputStream()
            assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { writePng(out, image, dpi) }.issue)
            assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { writeJpeg(out, image, dpi) }.issue)
            assertEquals(0, out.size())
        }
    }

    @Test
    fun projectLayerPngsStayFreeOfDensityMetadataAndEditable() {
        assertEquals(600, load(bytes(true, 600), true))
        assertTrue(Core.addLayer("Sketch"))
        for (extension in listOf("ora", "revp")) {
            val file = File(directory, "drawing.$extension")
            DocumentFiles.save(file)
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().filter { it.name.endsWith(".png") }.toList()
                assertTrue(entries.size >= 2)
                for (entry in entries) {
                    val data = zip.getInputStream(entry).use { it.readBytes() }
                    assertNull(data.physicalChunk(), entry.name)
                }
            }
            assertTrue(DocumentFiles.open(file))
            assertEquals(2, Core.info().layers.size)
            DocumentFiles.save(file)
        }
    }
}
