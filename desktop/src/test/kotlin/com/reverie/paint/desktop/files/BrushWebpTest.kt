// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopBrushAssetStore
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BrushWebpTest {
    private val directory = createTempDirectory("brush-webp").toFile()
    private val source = directory.resolve("Stencil.WeBp")
    private val decoder = Base64.getDecoder()

    @AfterTest fun close() {
        directory.deleteRecursively()
    }

    @Test fun opaqueLossyTextureUsesLuminanceAndStaysOutsideTheDocumentProfile() {
        source.writeBytes(decoder.decode("UklGRiYAAABXRUJQVlA4IBoAAAAwAQCdASoDAAIAAIAIJaQAA3AA/v+rUIAAAA=="))
        val tip = readTips(source).single()
        assertEquals(3 to 2, tip.width to tip.height)
        assertTrue(tip.mask.all { (it.toInt() and 255) >= 250 })
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { readFlatExport(source, null) }.issue)
        val library = DesktopBrushAssetStore(directory, "patterns", true) { null }
        val asset = library.install(source)
        assertTrue(asset.filename.endsWith(".png"))
        assertEquals(255, library.image(asset.filename).getRGB(1, 1) ushr 24)
    }

    @Test fun separateAlphaAndEmbeddedAlphaAreOrientedBeforeMaskingAndPersisting() {
        // 3x2 black with coverage [0, 1, 127, 128, 254, 255] and EXIF orientation 6.
        val expected = byteArrayOf(-128, 0, -2, 1, -1, 127)
        for (encoded in listOf(lossyAlpha, losslessAlpha)) {
            source.writeBytes(decoder.decode(encoded))
            val tip = readTips(source).single()
            assertEquals(2 to 3, tip.width to tip.height)
            assertContentEquals(expected, tip.mask)
            assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { readFlatExport(source, 8) }.issue)
            for (kind in listOf("patterns", "brushes")) {
                fun store() = DesktopBrushAssetStore(directory, kind, kind == "patterns") { null }
                val asset = store().install(source)
                val restored = store()
                assertTrue(asset.filename in restored.restore())
                val image = restored.image(asset.filename)
                assertEquals(2 to 3, image.width to image.height)
                assertContentEquals(expected, ByteArray(6) { (image.getRGB(it % 2, it / 2) ushr 24).toByte() })
            }
        }
    }

    @Test fun invalidExtendedImagesCannotReplaceAStoredMask() {
        val store = DesktopBrushAssetStore(directory, "brushes", false) { null }
        val bytes = decoder.decode(lossyAlpha)
        source.writeBytes(bytes)
        val asset = store.install(source)
        fun rejected(data: ByteArray, issue: FileError) {
            source.writeBytes(data)
            assertEquals(issue, assertFailsWith<FileFailure> { store.install(source) }.issue)
            assertEquals(issue, assertFailsWith<FileFailure> { readTips(source) }.issue)
            assertEquals(mapOf(asset.filename to asset.label), store.restore())
        }
        rejected(bytes.copyOf().apply { this[20] = 0x1a }, FileError.FEATURES) // animation
        rejected(bytes.copyOf().apply { this[24] = 8 }, FileError.DAMAGED) // canvas/frame mismatch
        rejected(bytes.copyOf().apply { this[34] = 127 }, FileError.DAMAGED) // incomplete alpha
        rejected(bytes.copyOf(bytes.size - 2), FileError.DAMAGED)
    }

    // Static synthetic WebP fixtures from libwebp, with ALPH + VP8 and VP8L respectively.
    private val lossyAlpha = "UklGRmoAAABXRUJQVlA4WAoAAAAYAAAAAgAAAQAAQUxQSAcAAAAAAAF/gP7/AFZQOCAaAAAAMAEAnQEqAwACAACACCWkAANwAP7/q1CAAABFWElGGgAAAE1NACoAAAAIAAEBEgADAAAAAQAGAAAAAAAA"
    private val losslessAlpha = "UklGRl4AAABXRUJQVlA4WAoAAAAYAAAAAgAAAQAAVlA4TB0AAAAvAkAAEC8QEQKCQsdtj2xQ07YBG+r8y6kR/Y/pBQBFWElGGgAAAE1NACoAAAAIAAEBEgADAAAAAQAGAAAAAAAA"
}
