// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.io.DataOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopGbrMaskTipTest {
    private val directory = createTempDirectory("gbr-mask").toFile()
    private val source = directory.resolve("石墨.GBR")
    private val tips = DesktopBrushAssetStore(directory, "brushes", false) { null }

    @AfterTest fun close() {
        directory.deleteRecursively()
    }

    private fun brush(data: ByteArray, channels: Int = 1, version: Int = 2) {
        DataOutputStream(source.outputStream()).use { out ->
            out.writeInt(if (version == 2) 30 else 22)
            out.writeInt(version)
            out.writeInt(data.size / channels)
            out.writeInt(1)
            out.writeInt(channels)
            if (version == 2) {
                out.writeInt(0x47494d50)
                out.writeInt(35)
            }
            out.write(byteArrayOf(65, 0))
            out.write(data)
        }
    }

    @Test fun grayscaleCoveragePersistsAcrossRestartAndMatchesTheStandaloneStamp() {
        val mask = byteArrayOf(0, 1, 64, 127, -128, -1)
        assertTrue("gbr" in tips.extensions)
        brush(mask, version = 1)
        val first = tips.install(source)
        assertEquals("石墨", first.label)
        assertTrue(first.filename.endsWith(".png"))
        brush(mask)
        assertEquals(first, tips.install(source))
        val stamp = readTips(source).single()
        assertEquals(.35f, stamp.spacing)
        assertTrue(source.delete())
        val restored = DesktopBrushAssetStore(directory, "brushes", false) { null }
        assertEquals(mapOf(first.filename to first.label), restored.restore())
        val image = restored.image(first.filename)
        assertContentEquals(mask, readImageTip(image, first.label).mask)
        assertContentEquals(mask, stamp.mask)
    }

    @Test fun opaqueRgbaMaskUsesBrightnessWhileAnIndependentStampUsesOnlyAlpha() {
        brush(byteArrayOf(0, 0, 0, -1, -1, -1, -1, -1), channels = 4)
        val tip = tips.install(source)
        val mask = readImageTip(tips.image(tip.filename), tip.label)
        assertContentEquals(byteArrayOf(-1, 0), mask.mask)
        assertContentEquals(byteArrayOf(-1, -1), readTips(source).single().mask)

        // A grayscale GBR uses direct coverage. Unlike opaque white RGBA, 255 means fully selected.
        brush(byteArrayOf(-1, -1))
        val full = tips.install(source)
        assertContentEquals(byteArrayOf(-1, -1), readImageTip(tips.image(full.filename), full.label).mask)
        brush(ByteArray(8) { -1 }, channels = 4)
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { tips.install(source) }.issue)
        assertEquals(setOf(full.filename, tip.filename), tips.restore().keys)
    }

    @Test fun rgbaKeepsStraightColorAndAlphaInTheNormalizedPresetAsset() {
        brush(byteArrayOf(1, 2, 3, 0, 17, 34, 51, 64, -1, 0, 0, -1), channels = 4)
        val tip = tips.install(source)
        val image = tips.image(tip.filename)
        assertEquals(0x40112233, image.getRGB(1, 0))
        assertEquals(0xffff0000.toInt(), image.getRGB(2, 0))
        assertContentEquals(byteArrayOf(0, 64, -1), readImageTip(image, tip.label).mask)
        val png = tips.archivePng(tip.filename)
        assertEquals(tip, tips.preparePng(tip.filename, png).install(tip.label))
    }

    @Test fun rejectsInvalidFramesAndKeepsTheMaskLibrarySeparateFromTextures() {
        fun rejected(error: FileError) {
            assertEquals(error, assertFailsWith<FileFailure> { tips.install(source) }.issue)
        }
        brush(byteArrayOf(1, 2, 3))
        val patterns = DesktopBrushAssetStore(directory, "patterns", true) { null }
        assertTrue("gbr" !in patterns.extensions)
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { patterns.install(source) }.issue)
        val frame = source.readBytes()
        for (bad in listOf(frame.copyOf(32), frame + frame, frame.copyOf().also { it[20] = 0 })) {
            source.writeBytes(bad)
            rejected(FileError.DAMAGED)
        }
        brush(ByteArray(4))
        rejected(FileError.FEATURES)
        brush(ByteArray(IMPORT_PATTERN_EDGE + 1) { -1 })
        rejected(FileError.LIMIT)
        assertTrue(tips.restore().isEmpty())
        brush(ByteArray(IMPORT_PATTERN_EDGE) { -1 })
        val tip = tips.install(source)
        assertEquals(IMPORT_PATTERN_EDGE, tips.image(tip.filename).width)
        assertEquals(512, readTips(source).single().width)
    }
}
