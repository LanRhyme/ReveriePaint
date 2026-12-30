// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.brushImageExtensions
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopBrushGifTest {
    private val root = createTempDirectory("brush-gif").toFile()
    private val source = root.resolve("纸纹.GiF")
    private fun store(pattern: Boolean) =
        DesktopBrushAssetStore(root, if (pattern) "patterns" else "brushes", pattern) { null }

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    // One black and one white pixel at x=1. Codes are clear, 0, 1, end.
    private val opaque = "GIF87a".encodeToByteArray() + byteArrayOf(
        3, 0, 1, 0, -128, 1, 0, 0, 0, 0, -1, -1, -1,
        0x2c, 1, 0, 0, 0, 2, 0, 1, 0, 0,
        2, 2, 0x44, 0x0a, 0, 0x3b,
    )

    // A local palette with transparent index 1 and a frame offset by one in both directions.
    private val transparent = "GIF89a".encodeToByteArray() + byteArrayOf(
        4, 0, 3, 0, 0, 0, 0,
        0x21, -7, 4, 1, 0, 0, 1, 0,
        0x2c, 1, 0, 1, 0, 2, 0, 1, 0, -128, 0, 0, 0, -1, 0, -1,
        2, 2, 0x44, 0x0a, 0, 0x3b,
    )

    @Test fun globalBackgroundAndLocalTransparencySurviveReplacementAndRestart() {
        assertContains(brushImageExtensions, "gif")
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            assertContains(library.extensions, "gif")
            source.writeBytes(opaque)
            val first = library.install(source)
            val original = library.image(first.filename)
            assertContentEquals(intArrayOf(-1, -0x1000000, -1), original.getRGB(0, 0, 3, 1, null, 0, 3))

            source.writeBytes(transparent)
            assertContentEquals(ByteArray(12).also { it[5] = -1 }, readTips(source).single().mask)
            val replacement = library.install(source)
            assertNotEquals(first.filename, replacement.filename)
            assertTrue(replacement.filename.endsWith(".png"))
            assertEquals(replacement, library.install(source))
            assertContentEquals(transparent, source.readBytes())
            assertTrue(source.delete())
            val reopened = store(pattern)
            assertEquals(setOf(first.filename, replacement.filename), reopened.restore().keys)
            val image = reopened.image(replacement.filename)
            assertEquals(4 to 3, image.width to image.height)
            val coverage = ByteArray(12).also { it[5] = -1 }
            assertContentEquals(coverage, ByteArray(12) { (image.getRGB(it % 4, it / 4) ushr 24).toByte() })
            if (!pattern) assertContentEquals(coverage, readImageTip(image, replacement.label).mask)
        }
    }

    @Test fun imageIoInterlacedRowsAndPowerOfTwoSamplingUseScreenCoordinates() {
        val library = store(true)
        for ((width, height, step) in listOf(Triple(17, 3, 1), Triple(4095, 17, 2))) {
            val image = BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY)
            val random = kotlin.random.Random(78)
            for (y in 0 until height) for (x in 0 until width) {
                image.raster.setSample(x, y, 0, random.nextInt(2))
            }
            assertTrue(ImageIO.write(image, "gif", source))
            val restored = library.image(library.install(source).filename)
            assertEquals((width + step - 1) / step, restored.width)
            assertEquals((height + step - 1) / step, restored.height)
            for (y in 0 until restored.height) for (x in 0 until restored.width) {
                assertEquals(image.getRGB(x * step, y * step), restored.getRGB(x, y))
            }
        }
    }

    @Test fun fragmentedCodesAndOffsetSamplingPreserveTheTransparentIndex() {
        // First and second data bytes are in separate sub-blocks. Only the magenta pixel at
        // (2, 2) is on the sample grid of the 4095 x 3 logical screen.
        val split = transparent.copyOf(transparent.size - 5) + byteArrayOf(1, 0x44, 1, 0x0a, 0, 0x3b)
        split[6] = -1
        split[7] = 15
        split[19] = 0
        split[24] = 2
        source.writeBytes(split)
        val library = store(true)
        val image = library.image(library.install(source).filename)
        assertEquals(2048 to 2, image.width to image.height)
        assertEquals(0xffff00ff.toInt(), image.getRGB(1, 1))
        assertEquals(0, image.getRGB(0, 1))
        assertContentEquals(split, source.readBytes())
    }

    @Test fun damagedAnimatedOrOversizeInputCannotReplaceTheInstalledTileOrTip() {
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            source.writeBytes(opaque)
            val original = library.install(source)
            val png = library.archivePng(original.filename)
            fun rejected(bytes: ByteArray, expected: FileError = FileError.DAMAGED) {
                source.writeBytes(bytes)
                assertEquals(expected, assertFailsWith<FileFailure> { library.install(source) }.issue)
                assertEquals(expected, assertFailsWith<FileFailure> { readTips(source) }.issue)
            }
            rejected(opaque.copyOf(opaque.lastIndex) + opaque.copyOfRange(19, opaque.size), FileError.FEATURES)
            rejected(opaque.copyOf().apply { this[7] = 33 }, FileError.LIMIT)
            rejected(opaque.copyOf().apply { this[20] = 2 }) // Frame outside logical screen.
            rejected(transparent.copyOf().apply { this[19] = 2 }) // Undefined transparent index.
            rejected(opaque.copyOf().apply {
                this[6] = 4
                this[24] = 3
            }) // Early end code.
            rejected(opaque.copyOf().apply { this[31] = 0x54 }) // Undefined palette index.
            rejected(opaque.copyOf(opaque.lastIndex))
            rejected(opaque + byteArrayOf(0))
            assertEquals(mapOf(original.filename to original.label), library.restore())
            assertContentEquals(png, library.archivePng(original.filename))
        }
    }
}
