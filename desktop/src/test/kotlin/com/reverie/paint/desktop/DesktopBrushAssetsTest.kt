// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.brushPatternItems
import java.awt.image.BufferedImage
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopBrushAssetsTest {
    private val directory = createTempDirectory("brush-assets").toFile()
    private val first = directory.resolve("first").also { it.mkdir() }
    private val next = directory.resolve("next").also { it.mkdir() }
    private val store = DesktopBrushAssetStore(directory, "patterns", true) { first.toPath() }

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun sample(name: String, inverse: Boolean = false) = directory.resolve(name).also { file ->
        val image = BufferedImage(36, 28, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until image.width) for (y in 0 until image.height) {
            image.setRGB(x, y, if (((x + y) % 8 < 4) xor inverse) 0 else -1)
        }
        assertTrue(ImageIO.write(image, file.extension, file))
    }

    @Test fun importedArtworkSurvivesRestartAndNeverReplacesAnotherPattern() {
        val name = "纹理 🎨.png"
        val asset = store.install(sample(name))
        assertEquals("纹理 🎨", asset.label)
        assertEquals(asset, store.install(sample("copy.png")))
        val other = store.install(sample(name, true))
        assertNotEquals(asset.filename, other.filename)
        val jpeg = store.install(sample("paper.jpg"))
        assertEquals("paper", jpeg.label)
        assertTrue(jpeg.filename.endsWith(".png"))
        val restored = DesktopBrushAssetStore(directory, "patterns", true) { next.toPath() }
        val assets = restored.restore()
        assertEquals(3, assets.size)
        assertEquals(asset.label, assets[asset.filename])
        assertContentEquals(first.resolve(asset.filename).readBytes(), next.resolve(asset.filename).readBytes())
        val items = brushPatternItems(listOf("stock.png", asset.filename, "stock.png"), assets)
        assertEquals(4, items.size)
        assertTrue(items.take(3).all { it.isCustom })
        assertFalse(items.last().isCustom)
        runBlocking { assertNotNull(restored.thumbnail(asset.filename)) }
    }

    @Test fun badInputsAndMissingLibraryItemsDoNotOverrideTheFactoryPreset() {
        val source = sample("a.png")
        val asset = store.install(source)
        val bad = source.also { it.writeText("invalid") }
        assertFailsWith<IOException> { store.install(bad) }
        assertEquals(1, store.restore().size)
        directory.resolve("patterns").listFiles()!!.single().writeText("invalid")
        assertTrue(store.restore().isEmpty())
        val config = "mask=-1\n@Pattern=01_canvas.png\n@MaskTip=auto\n@Texture=0"
        val edits = PresetDynamics.restore("mask=-1\n@Pattern=${asset.filename}\n@MaskTip=missing.png\n@Texture=1")
        assertEquals("mask=-1\n@Texture=1", PresetDynamics.load(config, edits, emptySet(), emptySet()).encoded)
        assertFailsWith<IOException> { store.install(sample("a.png")) }
        val path = directory.resolve("patterns").listFiles()!!.single().toPath()
        Files.delete(path)
        if (!System.getProperty("os.name").startsWith("Windows")) {
            Files.createSymbolicLink(path, source.toPath())
            assertTrue(store.restore().isEmpty())
        }
    }

    @Test fun losslessWebpExportsBecomePersistentPngTexturesAndMaskTipsWithStraightAlpha() {
        val layer = LayerInfo(1, "Ink", true, 255)
        val pixels = intArrayOf(0, 0x01020304, 0xff102030.toInt(), 0x407f4061, 0, -1)
        assertTrue(Core.replaceDocument(3, 2, listOf(layer), arrayOf(pixels), 0))
        assertTrue(Core.render(pixels))
        val source = directory.resolve("Stencil.WeBP")
        DocumentFiles.export(source)
        val bytes = source.readBytes()
        val main = readTips(source).single()
        assertEquals("Stencil", main.name)
        assertEquals(3 to 2, main.width to main.height)
        assertContentEquals(ByteArray(pixels.size) { (pixels[it] ushr 24).toByte() }, main.mask)
        for (pattern in listOf(true, false)) {
            val kind = if (pattern) "patterns" else "brushes"
            fun library() = DesktopBrushAssetStore(directory, kind, pattern) { null }
            val original = library()
            assertContains(original.extensions, "webp")
            source.writeBytes(bytes)
            val asset = original.install(source)
            assertTrue(asset.filename.endsWith(".png"))
            assertTrue(source.delete())
            val restored = library()
            assertEquals(mapOf(asset.filename to "Stencil"), restored.restore())
            val image = restored.image(asset.filename)
            assertEquals(3 to 2, image.width to image.height)
            assertContentEquals(pixels, image.getRGB(0, 0, 3, 2, null, 0, 3))
            if (!pattern) {
                val tip = readImageTip(image, asset.label)
                assertContentEquals(ByteArray(pixels.size) { (pixels[it] ushr 24).toByte() }, tip.mask)
            }
            source.writeBytes(bytes.copyOf().also { it[15] = 'X'.code.toByte() })
            assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { restored.install(source) }.issue)
            assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { readTips(source) }.issue)
            source.writeBytes(bytes.copyOf(bytes.size - 2))
            assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { readTips(source) }.issue)
            assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { restored.install(source) }.issue)
            assertEquals(mapOf(asset.filename to "Stencil"), restored.restore())
        }
    }

    @Test fun oversizedLosslessWebpUsesTheSamePowerOfTwoBrushSampleAsPng() {
        val layer = LayerInfo(1, "Ink", true, 255)
        val pixels = IntArray(3000 * 16) { 0xff102030.toInt() }
        assertTrue(Core.replaceDocument(3000, 16, listOf(layer), arrayOf(pixels), 0))
        val source = directory.resolve("Large.webp")
        DocumentFiles.export(source)
        val image = store.image(store.install(source).filename)
        assertEquals(1500 to 8, image.width to image.height)
        assertEquals(pixels.first(), image.getRGB(1499, 7))
        val main = readTips(source).single()
        assertEquals(512 to 3, main.width to main.height)
        assertContentEquals(readImageTip(image, "Large").mask, main.mask)
    }

    @Test fun largePngAndJpegUseTheSamePowerOfTwoSampleForTextureAndBothTips() {
        val tips = DesktopBrushAssetStore(directory, "brushes", false) { null }
        for (format in listOf("png", "jpeg")) {
            val source = directory.resolve("large.$format")
            val image = BufferedImage(3000, 1500, BufferedImage.TYPE_BYTE_GRAY)
            // The PNG's skipped pixels are white. Averaging before the 2x sample would dilute coverage.
            val row = IntArray(image.width) { if (format == "png" && it % 2 != 0) 255 else 128 }
            val white = IntArray(image.width) { 255 }
            for (y in 0 until image.height) {
                val samples = if (format == "png" && y % 2 != 0) white else row
                image.raster.setSamples(0, y, image.width, 1, 0, samples)
            }
            assertTrue(ImageIO.write(image, format, source))
            val main = readTips(source).single()
            assertEquals(512 to 256, main.width to main.height)
            assertTrue(main.mask.all { it == 127.toByte() })
            for (library in listOf(store, tips)) {
                val asset = library.install(source)
                val decoded = library.image(asset.filename)
                assertEquals(1500 to 750, decoded.width to decoded.height)
                assertEquals(0xff808080.toInt(), decoded.getRGB(1499, 749))
                if (library === tips) assertContentEquals(main.mask, readImageTip(decoded, asset.label).mask)
            }
        }
    }

    @Test fun thinTextureAndMaskLinesSurvivePreviewReductionAtEveryPhase() = runBlocking {
        val line = 0xff0066ff.toInt()
        for (pattern in listOf(true, false)) {
            val folder = if (pattern) "patterns" else "brushes"
            fun library() = DesktopBrushAssetStore(directory, folder, pattern) { null }
            val active = library()
            for (phase in 0..2) {
                val file = directory.resolve("stripe$phase.png")
                val image = BufferedImage(576, 96, BufferedImage.TYPE_INT_ARGB)
                for (x in 0 until image.width) for (y in 0 until image.height) {
                    image.setRGB(x, y, if (x % 3 == phase) line else 0x00ff0000)
                }
                assertTrue(ImageIO.write(image, "png", file))
                val name = active.install(file).filename
                val restarted = library()
                assertTrue(name in restarted.restore())
                for (assets in listOf(active, restarted)) {
                    val preview = assertNotNull(assets.thumbnail(name))
                    assertEquals(192 to 32, preview.width to preview.height)
                    val pixels = preview.toPixelMap()
                    for (x in 0 until preview.width) {
                        // One opaque blue stripe, two fully transparent red pixels. No red halo.
                        assertEquals(0x550066ff, pixels[x, 17].toArgb(), "pattern=$pattern phase=$phase x=$x")
                    }
                    val original = assets.image(name)
                    assertEquals(576 to 96, original.width to original.height)
                    assertEquals(line, original.getRGB(phase, 17))
                    assertEquals(0, original.getRGB((phase + 1) % 3, 17) ushr 24)
                }
            }
        }
    }

    @Test fun previewIncludesBothEndsOfAnOddOnePixelWideTexture() = runBlocking {
        val file = directory.resolve("thin.png")
        val image = BufferedImage(1, 577, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0xff00ff00.toInt())
        image.setRGB(0, 576, 0xff0000ff.toInt())
        assertTrue(ImageIO.write(image, "png", file))
        val preview = assertNotNull(store.thumbnail(store.install(file).filename))
        assertEquals(1 to 192, preview.width to preview.height)
        val pixels = preview.toPixelMap()
        assertEquals(0x5500ff00, pixels[0, 0].toArgb())
        assertEquals(0, pixels[0, 1].toArgb())
        assertEquals(0x550000ff, pixels[0, 191].toArgb())
    }

    @Test fun brushPixelBudgetAppliesAfterSamplingButSourceEdgesAreStillBounded() {
        val source = directory.resolve("large.png")
        // 8192 x 2049 exceeds the document pixel budget. A 4x sample includes the last partial row.
        assertTrue(ImageIO.write(BufferedImage(8192, 2049, BufferedImage.TYPE_BYTE_GRAY), "png", source))
        val asset = store.install(source)
        val sampled = store.image(asset.filename)
        assertEquals(2048 to 513, sampled.width to sampled.height)
        assertEquals(512, readTips(source).single().width)
        assertTrue(ImageIO.write(BufferedImage(8193, 1, BufferedImage.TYPE_BYTE_GRAY), "png", source))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { store.install(source) }.issue)
        assertEquals(mapOf(asset.filename to asset.label), store.restore())
    }

    @Test fun gimpPatternIncludesStraightAlphaAndRejectsTruncatedPayloads() {
        val file = directory.resolve("test.pat")
        DataOutputStream(file.outputStream()).use { data ->
            listOf(26, 1, 2, 1, 2, 0x47504154).forEach { data.writeInt(it) }
            data.write(byteArrayOf(65, 0, 32, 64, -1, -1))
        }
        val name = store.install(file).filename
        val decoded = ImageIO.read(first.resolve(name))
        assertEquals(0x40202020, decoded.getRGB(0, 0))
        assertEquals(-1, decoded.getRGB(1, 0))
        file.writeBytes(file.readBytes().copyOf(29))
        assertFailsWith<IOException> { store.install(file) }
    }

    @Test fun kritaResolvesLateImportsInTheActiveDocumentAndIsolatedPreviews() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        val name = "b)_Basic-6_Details.kpp"
        assertNotNull(Core.loadKritaPreset(name))
        val assets = DesktopBrushAssets(directory)
        val source = sample("stripe.png")
        val texture = assets.patterns.install(source)
        val tip = assets.tips.install(source)
        val base = assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), ""))
        for (config in listOf(
            "mask=0\n@Texture=1\n@Pattern=${texture.filename}\n@TextureMode=0",
            "mask=1\n@MaskTip=${tip.filename}\n@MaskMode=multiply",
            "mask=0\n@Tip=${tip.filename}",
        )) {
            val restored = PresetDynamics.load(
                Core.presetDynamics(), PresetDynamics.restore(config),
                assets.patterns.restore().keys, assets.tips.restore().keys,
            )
            assertContains(restored.encoded, "rp_")
            assertTrue(Core.setPresetDynamics(restored.encoded), config)
            val pixels = assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), restored.encoded), config)
            assertFalse(base.contentEquals(pixels), config)
            assertTrue(Core.beginPresetStroke(26f, 32f, 1f, -1, 28f, 1f, 0f, .16f, false, floatArrayOf()))
            assertTrue(Core.moveStroke(floatArrayOf(48f, 32f, 1f, 90f, 32f, 1f), 2))
            assertTrue(Core.endStroke())
            assertTrue(Core.undo(), config)
        }
    }
}
