// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopBrushPngOrientationTest {
    private val directory = createTempDirectory("brush-orientation-").toFile()
    private val source = directory.resolve("Stencil.png")
    private val pixels = intArrayOf(0, 0x01020304, 0x40112233, 0x7f223344, 0xc0abcdef.toInt(), -1)

    @AfterTest fun close() {
        directory.deleteRecursively()
    }

    private fun library(pattern: Boolean) =
        DesktopBrushAssetStore(directory, if (pattern) "patterns" else "brushes", pattern) { null }

    private fun png(width: Int, height: Int, colors: IntArray): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, width, height, colors, 0, width)
        return ByteArrayOutputStream().apply { assertTrue(ImageIO.write(image, "png", this)) }.toByteArray()
    }

    private fun exif(orientation: Int, offset: Int = 8): ByteArray {
        val little = orientation % 2 == 0
        val tiff = ByteBuffer.allocate(offset + 18).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        tiff.putShort(if (little) 0x4949 else 0x4d4d).putShort(42).putInt(offset)
        tiff.position(offset)
        tiff.putShort(1).putShort(0x112).putShort(3).putInt(1).putShort(orientation.toShort())
        return tiff.array()
    }

    private fun ByteArray.tagged(payload: ByteArray, afterPixels: Boolean = false): ByteArray {
        val body = "eXIf".encodeToByteArray() + payload
        val crc = CRC32().apply { update(body) }
        val chunk = ByteBuffer.allocate(body.size + 8).putInt(payload.size).put(body).putInt(crc.value.toInt())
        val split = if (afterPixels) size - 12 else 33 // Before IEND or immediately after IHDR.
        return copyOf(split) + chunk.array() + copyOfRange(split, size)
    }

    @Test fun pngOrientationIsAppliedOnceBeforeHashingPreviewingAndRestoringTextureAndTips() = runBlocking {
        val original = png(3, 2, pixels)
        val upright = directory.resolve("Upright.png")
        val orders = listOf("012345", "210543", "543210", "345012", "031425", "304152", "524130", "251403")
        for ((index, order) in orders.withIndex()) {
            val orientation = index + 1
            val w = if (orientation >= 5) 2 else 3
            val h = 6 / w
            val expected = IntArray(6) { pixels[order[it].digitToInt()] }
            val coverage = ByteArray(6) { (expected[it] ushr 24).toByte() }
            val tag = exif(orientation, offset = if (orientation == 6) 32772 else 8)
            source.writeBytes(original.tagged(tag, afterPixels = orientation > 4))
            upright.writeBytes(png(w, h, expected))
            assertContentEquals(coverage, readTips(source).single().mask)
            for (pattern in listOf(true, false)) {
                val store = library(pattern)
                val asset = store.install(source)
                assertEquals(asset, store.install(upright))
                val restored = library(pattern)
                // Each orientation produces different pixels from the same original filename.
                val digest = asset.filename.substringAfterLast('_').take(8)
                val expectedLabel = if (index == 0) "Stencil" else "Stencil_$digest"
                assertEquals(expectedLabel, asset.label)
                assertEquals(expectedLabel, restored.restore()[asset.filename])
                val image = restored.image(asset.filename)
                assertEquals(w to h, image.width to image.height)
                assertContentEquals(expected, image.getRGB(0, 0, w, h, null, 0, w))
                if (!pattern) assertContentEquals(coverage, readImageTip(image, "Mask").mask)
                val thumb = assertNotNull(restored.thumbnail(asset.filename))
                assertEquals(w to h, thumb.width to thumb.height)
                val preview = IntArray(6)
                thumb.readPixels(preview)
                assertContentEquals(coverage, ByteArray(6) { (preview[it] ushr 24).toByte() })
            }
        }
    }

    @Test fun unreadableOrientationUsesTheRawRasterButCorruptOrDuplicateChunksCannotReplaceIt() {
        val original = png(3, 2, pixels)
        val store = library(true)
        source.writeBytes(original)
        val initial = store.install(source)
        for (tag in listOf(byteArrayOf(0x49, 0x49), exif(9), exif(6).copyOf(10))) {
            source.writeBytes(original.tagged(tag))
            assertEquals(initial, store.install(source))
        }
        val rotated = original.tagged(exif(6))
        val badCrc = rotated.copyOf().also { it[41] = 0 }
        for (corrupt in listOf(badCrc, rotated.tagged(exif(2), afterPixels = true))) {
            source.writeBytes(corrupt)
            assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { store.install(source) }.issue)
        }
        assertEquals(mapOf(initial.filename to initial.label), store.restore())
    }
}
