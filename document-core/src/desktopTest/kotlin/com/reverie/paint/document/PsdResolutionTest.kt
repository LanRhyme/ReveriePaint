// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PsdResolutionTest {
    private val file = Files.createTempFile("分辨率", ".psd").toFile()
    private val limits = RasterLimits(8192, 16_777_216, 128, 67_108_864, 1024)
    private val layer = RasterLayer("云", true, 255)
    private val document = RasterDocument(2, 1, listOf(layer, layer.copy(name = "影")), 1)

    @AfterTest
    fun close() {
        file.delete()
    }

    @Test
    fun `only a requested DPI adds a 28 byte ResolutionInfo block`() {
        val legacy = encode(null)
        assertEquals(14, ByteBuffer.wrap(legacy).getInt(30))
        assertNull(read(legacy).dpi)
        for (dpi in listOf(72, 300, 1200)) {
            val bytes = encode(dpi)
            val header = ByteBuffer.wrap(bytes)
            assertEquals(42, header.getInt(30))
            assertEquals(0x3842494d, header.getInt(34))
            assertEquals(1005, header.getShort(38).toInt())
            assertEquals(16, header.getInt(42))
            for (axis in listOf(46, 54)) {
                assertEquals(dpi shl 16, header.getInt(axis))
                assertEquals(1, header.getShort(axis + 4).toInt())
                assertEquals(1, header.getShort(axis + 6).toInt())
            }
            assertContentEquals(legacy.copyOf(30), bytes.copyOf(30))
            assertContentEquals(legacy.copyOfRange(34, legacy.size), bytes.copyOfRange(62, bytes.size))
            val result = read(bytes)
            assertEquals(dpi, result.dpi)
            assertEquals(document, result.document)
            assertContentEquals(intArrayOf(1, 1), result.pixels[1])
        }
    }

    @Test
    fun `unit preferences do not change the fixed pixel density`() {
        val bytes = samplePsd(rle = true)
        assertEquals(72, read(bytes).dpi)
        ByteBuffer.wrap(bytes).apply {
            for (axis in listOf(46, 54)) {
                putInt(axis, 300 shl 16)
                putShort(axis + 4, 2) // Display pixels per centimeter.
                putShort(axis + 6, 2) // Display dimensions in centimeters.
            }
        }
        assertEquals(300, read(bytes).dpi)
    }

    @Test
    fun `allow a one bit fixed point error only when the raw axes are equal`() {
        val bytes = samplePsd(rle = true)
        for (dpi in listOf(72, 300, 1200)) {
            for (error in listOf(-1, 1)) {
                val fixed = (dpi shl 16) + error
                ByteBuffer.wrap(bytes).putInt(46, fixed).putInt(54, fixed)
                assertEquals(dpi, read(bytes).dpi)
            }
        }
    }

    @Test
    fun `ignore unsupported metadata without losing layers or the selected index`() {
        val bytes = samplePsd(rle = false)
        val source = read(bytes)
        val base = 300 shl 16
        for ((x, y) in listOf(
            base to (301 shl 16),
            base + 1 to base,
            base - 1 to base + 1,
            base + 2 to base + 2,
            base - 2 to base - 2,
            base + 32768 to base + 32768,
            0 to 0,
            -1 to -1,
            (71 shl 16) to (71 shl 16),
            (1201 shl 16) to (1201 shl 16),
        )) {
            val input = bytes.copyOf()
            ByteBuffer.wrap(input).putInt(46, x).putInt(54, y)
            val result = read(input)
            assertNull(result.dpi)
            assertEquals(source.document, result.document)
            for (index in source.pixels.indices) assertContentEquals(source.pixels[index], result.pixels[index])
        }
        for (offset in listOf(50, 52, 58, 60)) {
            val input = bytes.copyOf()
            ByteBuffer.wrap(input).putShort(offset, 99)
            assertNull(read(input).dpi)
        }
    }

    @Test
    fun `structural errors still reject the entire file and invalid output DPI fails before transfer`() {
        val bytes = samplePsd(rle = false)
        for (length in listOf(-1, 0, 15, 17)) {
            val input = bytes.copyOf()
            ByteBuffer.wrap(input).putInt(42, length)
            assertFailsWith<ProjectFormatException> { read(input) }
        }
        ByteBuffer.wrap(bytes).putShort(66, 1005) // Duplicate resource.
        assertFailsWith<ProjectFormatException> { read(bytes) }
        for (dpi in listOf(Int.MIN_VALUE, 0, 71, 1201, Int.MAX_VALUE)) {
            val out = ByteArrayOutputStream()
            val error = assertFailsWith<ProjectFormatException> {
                writePsd(out, limits, document, { _, _ -> error("read") }, { error("render") }, dpi)
            }
            assertEquals(ProjectIssue.LIMIT, error.issue)
            assertEquals(0, out.size())
        }
    }

    private fun encode(dpi: Int?): ByteArray {
        val out = ByteArrayOutputStream()
        writePsd(out, limits, document, { i, pixels -> pixels.fill(i) }, { it.fill(-1) }, dpi)
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray): PsdTransfer {
        file.writeBytes(bytes)
        return readPsd(file, limits) {}
    }
}
