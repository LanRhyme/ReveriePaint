// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TipFilesTest {
    private val directory = Files.createTempDirectory("笔尖🪶").toFile()
    private val file = File(directory, "石墨.GBR")
    private val png = File(directory, "纸纹.png")

    @AfterTest
    fun close() {
        directory.deleteRecursively()
    }

    @Test
    fun `PNG chooses alpha only if the image actually contains transparency`() {
        val source = BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(0, 0, -1)
        source.setRGB(1, 0, 0xff000000.toInt())
        source.setRGB(2, 0, 0xffff0000.toInt())
        ImageIO.write(source, "png", png)
        val opaque = readTips(png).single()
        assertEquals("纸纹", opaque.name)
        assertContentEquals(byteArrayOf(0, -1, 179.toByte()), opaque.mask)

        source.setRGB(1, 0, 0)
        source.setRGB(2, 0, 0x7000ff00)
        ImageIO.write(source, "png", png)
        assertContentEquals(byteArrayOf(-1, 0, 0x70), readTips(png).single().mask)
    }

    @Test
    fun `opaque grayscale PNG retains intermediate densities and downsamples by coverage`() {
        val source = BufferedImage(1024, 4, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until 4) for (x in 0 until 1024) {
            val gray = if (x < 2) 128 else if (x % 2 == 0) 255 else 0
            source.raster.setSample(x, y, 0, gray)
        }
        ImageIO.write(source, "png", png)
        val tip = readTips(png).single()
        assertEquals(512 to 2, tip.width to tip.height)
        assertEquals(127, tip.mask[0].toInt())
        assertTrue(tip.mask.indices.all { it % 512 == 0 || tip.mask[it] == 128.toByte() })
    }

    @Test
    fun `16-bit gray PNG rounds raw samples before inverting coverage`() {
        val samples = intArrayOf(0, 128, 129, 32767, 32768, 65406, 65407, 65535)
        val gray = BufferedImage(samples.size, 1, BufferedImage.TYPE_USHORT_GRAY)
        gray.raster.setSamples(0, 0, samples.size, 1, 0, samples)
        assertTrue(ImageIO.write(gray, "png", png))
        assertEquals(16, png.readBytes()[24].toInt())
        val tip = readTips(png).single()
        assertContentEquals(byteArrayOf(-1, -1, -2, -128, 127, 1, 0, 0), tip.mask)
        writeTip(file, tip)
        assertContentEquals(tip.mask, readTips(file).single().mask)
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { readRaster(png, png = true) }.issue)
    }

    @Test
    fun `JPEG tips use raw gray coverage and require the declared image format`() {
        // Each uniform 8x8 block survives JPEG quantization without ringing at the boundary.
        val source = BufferedImage(16, 8, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until 8) for (x in 0 until 16) source.raster.setSample(x, y, 0, if (x < 8) 64 else 192)
        val expected = ByteArray(16 * 8) { if (it % 16 < 8) 191.toByte() else 63 }
        for (extension in listOf("JPG", "jpeg")) {
            val jpeg = directory.resolve("炭笔.$extension")
            assertTrue(ImageIO.write(source, "jpeg", jpeg))
            val tip = readTips(jpeg).single()
            assertEquals("炭笔", tip.name)
            assertContentEquals(expected, tip.mask)
            png.writeBytes(jpeg.readBytes())
            assertFailsWith<FileFailure> { readTips(png) }
            assertTrue(ImageIO.write(source, "png", jpeg))
            assertFailsWith<FileFailure> { readTips(jpeg) }
        }
    }

    @Test
    fun `GBR v1 grayscale and v2 RGBA use different channel layouts`() {
        writeBrush(1, 1, byteArrayOf(0, 1, -1))
        val old = readTips(file).single()
        assertEquals("灰铅🎨", old.name)
        assertEquals(.25f, old.spacing)
        assertContentEquals(byteArrayOf(0, 1, -1), old.mask)

        writeBrush(2, 4, byteArrayOf(17, 34, 51, 0, 51, 68, 85, 99, 0, 0, 0, -1), spacing = 500)
        val rgba = readTips(file).single()
        assertEquals(2f, rgba.spacing)
        assertContentEquals(byteArrayOf(0, 99, -1), rgba.mask)
        writeBrush(2, 1, byteArrayOf(-1, 1, 5), spacing = 1)
        assertEquals(.05f, readTips(file).single().spacing)
    }

    @Test
    fun `GBR round trip preserves the mask and stores spacing in whole percent`() {
        val tip = ImportedTip("石墨🌲", 2, 2, byteArrayOf(1, 2, -128, -1), .257f, 90f)
        writeTip(file, tip)
        val restored = readTips(file).single()
        assertEquals(tip.name, restored.name)
        assertEquals(2 to 2, restored.width to restored.height)
        assertEquals(.26f, restored.spacing)
        assertEquals(0f, restored.angle)
        assertContentEquals(tip.mask, restored.mask)
        val bytes = file.readBytes()
        for (bad in listOf(
            tip.copy(width = 513), tip.copy(height = -1), tip.copy(mask = ByteArray(3)),
            tip.copy(mask = ByteArray(4)), tip.copy(spacing = Float.NaN), tip.copy(angle = -181f),
            tip.copy(name = "bad\u0000"), tip.copy(name = "\udc00"), tip.copy(name = "x".repeat(81)),
        )) {
            assertFailsWith<FileFailure> { writeTip(file, bad) }
        }
        assertFailsWith<FileFailure> { writeTip(png, tip) }
        assertEquals(listOf(file), directory.listFiles()?.toList())
        assertContentEquals(bytes, file.readBytes())
    }

    @Test
    fun `reject empty or oversized masks corrupt headers and trailing data`() {
        ImageIO.write(BufferedImage(5, 1, BufferedImage.TYPE_INT_ARGB), "png", png)
        assertFailsWith<FileFailure> { readTips(png) }
        ImageIO.write(BufferedImage(8193, 1, BufferedImage.TYPE_INT_RGB), "png", png)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readTips(png) }.issue)

        val data = byteArrayOf(1, 2, 3)
        writeBrush(2, 1, data)
        val bytes = file.readBytes()
        for (index in listOf(0, 7, 8, 15, 19, 20, 28, bytes.lastIndex - 3)) {
            val broken = bytes.copyOf()
            broken[index] = 0xff.toByte()
            file.writeBytes(broken)
            assertFailsWith<FileFailure> { readTips(file) }
        }
        for (payload in listOf(data + 0, data.copyOf(2), ByteArray(3))) {
            writeBrush(2, 1, payload)
            assertFailsWith<FileFailure> { readTips(file) }
        }
        writeBrush(1, 4, ByteArray(12) { 1 })
        assertFailsWith<FileFailure> { readTips(file) }
    }

    private fun writeBrush(version: Int, channels: Int, pixels: ByteArray, spacing: Int = 25) {
        val name = "灰铅🎨\u0000".encodeToByteArray()
        DataOutputStream(file.outputStream()).use { out ->
            out.writeInt((if (version == 1) 20 else 28) + name.size)
            out.writeInt(version)
            out.writeInt(3)
            out.writeInt(1)
            out.writeInt(channels)
            if (version == 2) {
                out.writeBytes("GIMP")
                out.writeInt(spacing)
            }
            out.write(name)
            out.write(pixels)
        }
    }
}
