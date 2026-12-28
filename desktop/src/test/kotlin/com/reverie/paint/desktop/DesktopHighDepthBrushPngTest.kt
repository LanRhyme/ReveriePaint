// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import java.awt.Transparency
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.awt.image.ComponentColorModel
import java.awt.image.DataBuffer
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopHighDepthBrushPngTest {
    private val directory = createTempDirectory("brush-png16").toFile()
    private val source = directory.resolve("纸纹.png")

    @AfterTest fun close() {
        directory.deleteRecursively()
    }

    private fun store(pattern: Boolean, root: File = directory) =
        DesktopBrushAssetStore(root, if (pattern) "patterns" else "brushes", pattern) { null }

    private fun png16(channels: Int, vararg samples: Int) {
        val alpha = channels == 2 || channels == 4
        val space = ColorSpace.getInstance(if (channels <= 2) ColorSpace.CS_GRAY else ColorSpace.CS_sRGB)
        val model = ComponentColorModel(
            space, alpha, false, if (alpha) Transparency.TRANSLUCENT else Transparency.OPAQUE, DataBuffer.TYPE_USHORT,
        )
        val image = BufferedImage(model, model.createCompatibleWritableRaster(2, 2), false, null)
        image.raster.setPixels(0, 0, 2, 2, samples)
        assertTrue(ImageIO.write(image, "png", source))
        val header = source.readBytes()
        assertEquals(16, header[24].toInt())
        assertEquals(listOf(0, 4, 2, 6)[channels - 1], header[25].toInt())
    }

    private fun checkAssets(argb: IntArray, mask: ByteArray) {
        assertContentEquals(mask, readTips(source).single().mask)
        val equivalent = directory.resolve("equivalent.png")
        val image = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 2, 2, argb, 0, 2)
        assertTrue(ImageIO.write(image, "png", equivalent))
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            val asset = library.install(source)
            assertEquals(asset, library.install(equivalent))
            val reopened = store(pattern)
            assertEquals(mapOf(asset.filename to "纸纹"), reopened.restore())
            val bytes = reopened.archivePng(asset.filename)
            assertEquals(8, bytes[24].toInt())
            val imported = store(pattern, directory.resolve("copy"))
            assertEquals(asset, imported.preparePng(asset.filename, bytes).install(asset.label))
            val restored = imported.image(asset.filename)
            assertContentEquals(argb, restored.getRGB(0, 0, 2, 2, null, 0, 2))
            if (!pattern) assertContentEquals(mask, readImageTip(restored, asset.label).mask)
        }
    }

    @Test fun grayAlphaKeepsRawBrightnessAndIndependentCoverageAcrossImportAndArchive() {
        png16(2, 32768, 129, 32767, 65406, 0x2222, 65535, 65535, 0)
        checkAssets(
            intArrayOf(0x01808080, 0xfe7f7f7f.toInt(), 0xff222222.toInt(), 0x00ffffff),
            byteArrayOf(1, -2, -1, 0),
        )
    }

    @Test fun rgbaRoundsChannelsBeforeUsingAlphaAndKeepsStraightColorAtLowCoverage() {
        png16(4, 129, 128, 32768, 32767, 65535, 32767, 65406, 129, 0x2222, 0x3333, 0x4444, 65535, 0, 0, 0, 0)
        checkAssets(
            intArrayOf(0x7f010080, 0x01ff7ffe, 0xff223344.toInt(), 0),
            byteArrayOf(127, 1, -1, 0),
        )
    }

    @Test fun opaqueRgbUsesInverseLuminanceForBothTipsAndPreservesTheTextureColors() {
        png16(3, 65535, 0, 0, 0, 65535, 0, 0, 0, 65535, 65535, 65535, 65535)
        checkAssets(
            intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt(), 0xff0000ff.toInt(), -1),
            byteArrayOf(179.toByte(), 105, 226.toByte(), 0),
        )
    }

    @Test fun transparentGrayKeyIsMatchedBeforeRoundingTwoShadesToTheSameByte() {
        png16(1, 32768, 32769, 0, 65535)
        // The 16-bit key belongs directly after the signature and IHDR.
        val bytes = source.readBytes()
        val body = "tRNS".encodeToByteArray() + byteArrayOf(0x80.toByte(), 0)
        val crc = CRC32().apply { update(body) }
        val chunk = ByteBuffer.allocate(14).putInt(2).put(body).putInt(crc.value.toInt()).array()
        source.writeBytes(bytes.copyOf(33) + chunk + bytes.copyOfRange(33, bytes.size))
        checkAssets(
            intArrayOf(0x00808080, 0xff808080.toInt(), 0xff000000.toInt(), -1),
            byteArrayOf(0, -1, -1, -1),
        )
    }

    @Test fun emptyTipsAndCorruptPngsNeverReplaceInstalledAssets() {
        png16(1, 0, 32767, 32768, 65535)
        val bytes = source.readBytes()
        val tips = store(false)
        val patterns = store(true)
        val tip = tips.install(source)
        val texture = patterns.install(source)
        for (transparent in listOf(true, false)) {
            if (transparent) png16(2, 0, 0, 0, 128, 0, 0, 0, 0)
            else png16(1, 65535, 65535, 65535, 65535)
            assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { readTips(source) }.issue)
            assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { tips.install(source) }.issue)
        }
        val badCrc = bytes.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        for (broken in listOf(badCrc, bytes.copyOf(bytes.size - 12))) {
            source.writeBytes(broken)
            assertFailsWith<FileFailure> { readTips(source) }
            assertFailsWith<FileFailure> { tips.install(source) }
            assertFailsWith<FileFailure> { patterns.install(source) }
        }
        assertEquals(mapOf(tip.filename to tip.label), tips.restore())
        assertEquals(mapOf(texture.filename to texture.label), patterns.restore())
        assertContentEquals(byteArrayOf(-1, -128, 127, 0), readImageTip(tips.image(tip.filename), tip.label).mask)
    }
}
