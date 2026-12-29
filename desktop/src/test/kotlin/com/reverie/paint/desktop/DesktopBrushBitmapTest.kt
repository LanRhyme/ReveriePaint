// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopBrushBitmapTest {
    private val root = createTempDirectory("brush-bmp").toFile()
    private val source = root.resolve("颜料.BmP")
    private val colors = intArrayOf(0xff0000, 0x00ff00, 0x0000ff, 0xffffff, 0, 0x808080)

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    private fun store(pattern: Boolean) =
        DesktopBrushAssetStore(root, if (pattern) "patterns" else "brushes", pattern) { null }

    // Write BI_RGB directly so reserved bytes and row padding are deliberately nonzero.
    private fun bitmap(width: Int = 3, height: Int = 2, bits: Int = 24, topDown: Boolean = false): ByteArray {
        val stride = (width * (bits / 8) + 3) and -4
        val data = ByteBuffer.allocate(54 + height * stride).order(LITTLE_ENDIAN)
        data.putShort(0x4d42).putInt(data.capacity()).putInt(0).putInt(54)
        data.putInt(40).putInt(width).putInt(if (topDown) -height else height)
        data.putShort(1).putShort(bits.toShort()).putInt(0).putInt(height * stride)
        data.position(54)
        for (row in 0 until height) {
            val y = if (topDown) row else height - 1 - row
            for (x in 0 until width) {
                val rgb = colors[(3 * y + x) % colors.size]
                data.put(rgb.toByte()).put((rgb ushr 8).toByte()).put((rgb ushr 16).toByte())
                if (bits == 32) data.put((x * 61).toByte())
            }
            while (data.position() < 54 + (row + 1) * stride) data.put(0x66)
        }
        return data.array()
    }

    @Test fun paddedBgrAndTopDownBgrxProduceTheSameOpaqueTextureAndInverseLuminanceTips() {
        val argb = colors.map { it or 0xff000000.toInt() }.toIntArray()
        val mask = byteArrayOf(179.toByte(), 105, 226.toByte(), 0, -1, 127)
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            assertContains(library.extensions, "bmp")
            source.writeBytes(bitmap())
            assertContentEquals(mask, readTips(source).single().mask)
            val asset = library.install(source)
            assertTrue(asset.filename.endsWith(".png"))
            source.writeBytes(bitmap(bits = 32, topDown = true))
            assertContentEquals(mask, readTips(source).single().mask)
            assertEquals(asset, library.install(source))
            assertTrue(source.delete())

            val restored = store(pattern)
            assertEquals(mapOf(asset.filename to "颜料"), restored.restore())
            val image = restored.image(asset.filename)
            assertEquals(3 to 2, image.width to image.height)
            assertContentEquals(argb, image.getRGB(0, 0, 3, 2, null, 0, 3))
            if (!pattern) assertContentEquals(mask, readImageTip(image, asset.label).mask)
            val runtime = root.resolve("runtime-$pattern").also { it.mkdir() }
            val kind = if (pattern) "patterns" else "brushes"
            DesktopBrushAssetStore(root, kind, pattern) { runtime.toPath() }.restore()
            val staged = ImageIO.read(runtime.resolve(asset.filename))
            assertContentEquals(argb, staged.getRGB(0, 0, 3, 2, null, 0, 3))
        }
    }

    @Test fun samplingStartsAtTheLogicalTopLeftAndIncludesTheLastOddColumn() {
        source.writeBytes(bitmap(width = 2049, height = 4))
        val library = store(true)
        val sampled = library.image(library.install(source).filename)
        assertEquals(1025 to 2, sampled.width to sampled.height)
        assertEquals(0xffff0000.toInt(), sampled.getRGB(0, 0))
        assertEquals(0xff0000ff.toInt(), sampled.getRGB(1, 0))
        assertEquals(0xff0000ff.toInt(), sampled.getRGB(1024, 1))
        source.writeBytes(bitmap(width = 8193))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { library.install(source) }.issue)
    }

    @Test fun malformedHeadersAndTruncatedPaddedRowsLeaveBothLibrariesIntact() {
        val bytes = bitmap()
        fun changed(offset: Int, value: Int) =
            ByteBuffer.wrap(bytes.copyOf()).order(LITTLE_ENDIAN).putInt(offset, value).array()
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            source.writeBytes(bytes)
            val asset = library.install(source)
            for (bad in listOf(
                bytes.copyOf(20), bytes.copyOf(bytes.size - 4), changed(0, 0),
                changed(10, 40), changed(10, -1), changed(18, 0), changed(22, Int.MIN_VALUE), changed(30, 1),
            )) {
                source.writeBytes(bad)
                assertFailsWith<FileFailure> { library.install(source) }
                assertFailsWith<FileFailure> { readTips(source) }
            }
            assertEquals(mapOf(asset.filename to asset.label), store(pattern).restore())
        }
    }
}
