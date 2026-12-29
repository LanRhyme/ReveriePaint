// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readBrushRaster
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopIndexedBrushBitmapTest {
    private val root = createTempDirectory("brush-indexed-bmp").toFile()
    private val source = root.resolve("墨色.BMP")
    private val palette = intArrayOf(0xff0000, 0x00ff00, 0x0000ff, 0xffffff, 0, 0x808080)

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    private fun store(pattern: Boolean) =
        DesktopBrushAssetStore(root, if (pattern) "patterns" else "brushes", pattern) { null }

    // Supply packed bytes directly, including unused bits at the right edge.
    private fun bitmap(
        bits: Int,
        width: Int,
        colors: IntArray,
        rows: List<ByteArray>,
        topDown: Boolean = false,
    ): ByteArray {
        val stride = (rows.first().size + 3) and -4
        val offset = 54 + 4 * colors.size
        val data = ByteBuffer.allocate(offset + rows.size * stride).order(LITTLE_ENDIAN)
        data.putShort(0x4d42).putInt(data.capacity()).putInt(0).putInt(offset)
        data.putInt(40).putInt(width).putInt(if (topDown) -rows.size else rows.size)
        data.putShort(1).putShort(bits.toShort())
        data.position(46)
        data.putInt(if (colors.size == (1 shl bits)) 0 else colors.size).putInt(0)
        for (color in colors) data.putInt(0x44000000 or color)
        for (row in if (topDown) rows else rows.asReversed()) {
            data.put(row)
            repeat(stride - row.size) { data.put(0x77) }
        }
        return data.array()
    }

    @Test fun oneBitUsesTheHighBitFirstAndHonorsThePalettePolarity() {
        val rows = listOf(byteArrayOf(0x81.toByte(), -1), byteArrayOf(0x40, 0x7f))
        source.writeBytes(bitmap(1, 9, intArrayOf(0xffffff, 0), rows))
        val mask = byteArrayOf(-1, 0, 0, 0, 0, 0, 0, -1, -1, 0, -1, 0, 0, 0, 0, 0, 0, 0)
        assertContentEquals(mask, readTips(source).single().mask)
    }

    @Test fun fourAndEightBitColorTablesYieldTheSameTextureAndMaskAfterReplacingAGrayTip() {
        val gray = IntArray(256) { it * 0x010101 }
        val original = bitmap(8, 3, gray, listOf(byteArrayOf(0, -128, -1)))
        val packed = bitmap(4, 3, palette, listOf(byteArrayOf(0x01, 0x2f), byteArrayOf(0x34, 0x5f)))
        val unpacked = bitmap(8, 3, palette, listOf(byteArrayOf(0, 1, 2), byteArrayOf(3, 4, 5)), topDown = true)
        val expected = palette.map { it or 0xff000000.toInt() }.toIntArray()
        val mask = byteArrayOf(179.toByte(), 105, 226.toByte(), 0, -1, 127)
        for (pattern in listOf(false, true)) {
            val library = store(pattern)
            source.writeBytes(original)
            val first = library.install(source)
            assertContentEquals(byteArrayOf(-1, 127, 0), readTips(source).single().mask)
            source.writeBytes(packed)
            val second = library.install(source)
            assertNotEquals(first.filename, second.filename)
            assertContentEquals(mask, readTips(source).single().mask)
            source.writeBytes(unpacked)
            assertEquals(second, library.install(source))
            assertTrue(source.delete())

            val restored = store(pattern)
            assertEquals(mapOf(first.filename to first.label, second.filename to second.label), restored.restore())
            val image = restored.image(second.filename)
            assertContentEquals(expected, image.getRGB(0, 0, 3, 2, null, 0, 3))
            if (!pattern) assertContentEquals(mask, readImageTip(image, second.label).mask)
        }
    }

    @Test fun samplingValidatesEvenSkippedIndicesAndKeepsTheLastOddColumn() {
        val rows = List(3) { ByteArray(2049) }
        rows.last()[2048] = 2
        source.writeBytes(bitmap(8, 2049, palette, rows))
        val image = readBrushRaster(source)
        assertEquals(1025 to 2, image.width to image.height)
        assertEquals(0xff0000ff.toInt(), image.getRGB(1024, 1))
        rows[1][1] = 6
        source.writeBytes(bitmap(8, 2049, palette, rows))
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { readTips(source) }.issue)
    }

    @Test fun invalidPaletteCountsOffsetsAndIndicesLeaveThePreviousAssetIntact() {
        val rows = listOf(byteArrayOf(0x01, 0x2f))
        val bytes = bitmap(4, 3, palette, rows)
        fun changed(offset: Int, value: Int) =
            ByteBuffer.wrap(bytes.copyOf()).order(LITTLE_ENDIAN).putInt(offset, value).array()
        for (pattern in listOf(false, true)) {
            val library = store(pattern)
            source.writeBytes(bytes)
            val first = library.install(source)
            for (bad in listOf(
                changed(46, 0), changed(46, -1), changed(46, 2), changed(10, 54),
                changed(30, 2), changed(2, bytes.size - 1).copyOf(bytes.size - 1),
                bitmap(4, 3, palette.copyOf(17), rows),
            )) {
                source.writeBytes(bad)
                assertFailsWith<FileFailure> { library.install(source) }
                assertFailsWith<FileFailure> { readTips(source) }
            }
            assertEquals(mapOf(first.filename to first.label), store(pattern).restore())
        }
    }
}
