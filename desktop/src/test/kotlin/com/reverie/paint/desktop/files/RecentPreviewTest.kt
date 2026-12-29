// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.RasterDocument
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterLayer
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Run without the painting JNI library to catch unintended engine initialization. */
class RecentPreviewTest {
    private val created = 1_700_000_000_000L
    private val directory = Files.createTempDirectory("作品🪷").toFile()

    @AfterTest
    fun clean() {
        directory.deleteRecursively()
    }

    @Test
    fun `prefer the embedded thumbnail and count only real layers without decoding any layer data`() {
        for (format in RasterFormat.entries) {
            val file = project(format, png(4, 2, Color.RED), png(8, 4, Color.BLUE))
            val before = file.readBytes()
            val result = assertNotNull(readRecentPreview(file))
            assertEquals(result.copy(image = null), readRecentPreview(file, metadataOnly = true))
            assertEquals(1280, result.width)
            assertEquals(640, result.height)
            assertEquals(2, result.layers)
            val image = assertNotNull(result.image)
            assertEquals(4, image.width)
            val pixels = IntArray(8)
            image.readPixels(pixels)
            assertTrue(pixels.all { it == Color.RED.rgb })
            assertContentEquals(before, file.readBytes())
        }
    }

    @Test
    fun `ignore missing corrupt and oversized previews while keeping valid document metadata`() {
        val broken = png(2, 1, Color.BLACK).apply { this[lastIndex]++ }
        val tooWide = png(2049, 1, Color.BLUE)
        val huge = ByteArray(4 * 1024 * 1024 + 1)
        for (format in RasterFormat.entries) {
            val fallback = project(format, broken, png(1024, 512, Color.GREEN))
            val image = assertNotNull(readRecentPreview(fallback)?.image)
            assertEquals(384, image.width)
            assertEquals(192, image.height)
            for (bad in listOf(null, broken, tooWide, huge)) {
                val input = project(format, bad, bad)
                assertEquals(RecentPreview(null, 1280, 640, 2, created = created), readRecentPreview(input))
            }
        }
    }

    @Test
    fun historyKeepsLayerCountsEvenWhenBothPreviewImagesAreDamaged() {
        val corrupt = byteArrayOf(1, 2, 3)
        val file = project(RasterFormat.ORA, corrupt, corrupt)
        val version = FileVersion.recoveryFile(file.toPath())
        assertEquals(RecentPreview(null, 1280, 640, 2, created = created), readRecoveryPreview(version))
        assertTrue(file.delete())
        assertNull(readRecoveryPreview(version))
    }

    @Test
    fun `raster thumbnails keep alpha and report original EXIF oriented dimensions`() {
        val file = File(directory, "透明.PNG").apply { writeBytes(png(2, 1, Color(2, 4, 8, 121))) }
        val result = assertNotNull(readRecentPreview(file))
        val pixels = IntArray(2)
        assertNotNull(result.image).readPixels(pixels)
        assertEquals(121, pixels.first() ushr 24)
        assertEquals(1, result.layers)

        val photo = File(directory, "相片.jpeg")
        val source = BufferedImage(3072, 192, BufferedImage.TYPE_INT_RGB)
        source.createGraphics().run {
            color = Color.RED
            fillRect(0, 0, 1536, source.height)
            dispose()
        }
        ImageIO.write(source, "jpg", photo)
        photo.writeBytes(photo.readBytes().withOrientation(6))
        val rotated = assertNotNull(readRecentPreview(photo))
        assertEquals(rotated.copy(image = null), readRecentPreview(photo, metadataOnly = true))
        assertEquals(192, rotated.width)
        assertEquals(3072, rotated.height)
        val thumbnail = assertNotNull(rotated.image)
        assertEquals(24, thumbnail.width)
        assertEquals(384, thumbnail.height)
        val colors = IntArray(24 * 384)
        thumbnail.readPixels(colors)
        assertTrue((colors.first() ushr 16 and 255) > 245)
        assertTrue((colors.last() ushr 16 and 255) < 10)
    }

    @Test
    fun `PSD reads only bounded RGB8 version one header dimensions`() {
        val file = File(directory, "图层.PSD")
        val header = ByteBuffer.allocate(26).apply {
            putInt(0x38425053).putShort(1).put(ByteArray(6)).putShort(4)
            putInt(720).putInt(1280).putShort(8).putShort(3)
        }.array()
        file.writeBytes(header)
        assertEquals(RecentPreview(null, 1280, 720, null), readRecentPreview(file))
        for (bad in listOf(
            header.copyOf(25),
            header.copyOf().apply { this[0] = 0 },
            header.copyOf().apply { this[5] = 2 },
            header.copyOf().apply { this[23] = 16 },
            header.copyOf().apply { ByteBuffer.wrap(this).putInt(14, 8193) },
        )) {
            file.writeBytes(bad)
            assertNull(readRecentPreview(file))
        }
    }

    @Test
    fun `missing unsupported oversized and corrupt files do not interrupt the recent list`() {
        val file = File(directory, "损坏.png")
        assertNull(readRecentPreview(file))
        assertNull(readRecentPreview(directory))
        file.writeBytes(png(2, 1, Color.RED).apply { this[lastIndex]++ })
        assertNull(readRecentPreview(file))
        file.writeBytes(png(8193, 1, Color.RED))
        assertNull(readRecentPreview(file))
        val unsupported = File(directory, "测试.bmp").apply { writeBytes(png(2, 1, Color.RED)) }
        assertNull(readRecentPreview(unsupported))
        val damaged = File(directory, "缺失清单.ora")
        ZipOutputStream(damaged.outputStream()).use {
            it.entry("mimetype", "image/openraster".toByteArray())
            it.entry("Thumbnails/thumbnail.png", png(2, 1, Color.BLUE))
        }
        assertNull(readRecentPreview(damaged))
    }

    private fun project(format: RasterFormat, thumbnail: ByteArray?, merged: ByteArray?): File {
        val file = File(directory, "分层." + format.extension)
        val layers = listOf(RasterLayer("底", true, 255), RasterLayer("墨", true, 128))
        ZipOutputStream(file.outputStream()).use { zip ->
            archiveCodec.writeManifest(zip, format, RasterDocument(1280, 640, layers, 1), createdTime = created)
            val count = if (format == RasterFormat.REVP) layers.size + 1 else layers.size
            repeat(count) { zip.entry(format.layerPath(it), byteArrayOf(0)) } // Intentionally undecodable.
            if (thumbnail != null) zip.entry(format.thumbnail, thumbnail)
            if (merged != null) zip.entry(format.preview, merged)
        }
        return file
    }

    private fun ZipOutputStream.entry(name: String, data: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(data)
        closeEntry()
    }

    private fun png(width: Int, height: Int, color: Color): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().run {
            this.color = color
            fillRect(0, 0, width, height)
            dispose()
        }
        return ByteArrayOutputStream().apply { ImageIO.write(image, "png", this) }.toByteArray()
    }
}
