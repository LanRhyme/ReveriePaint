// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioState
import java.awt.Transparency
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.awt.image.ComponentColorModel
import java.awt.image.DataBuffer
import java.io.IOException
import java.util.Properties
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopRasterSurfaceTest {
    private val root = createTempDirectory("raster-surface").toFile()
    private val store = DesktopBrushAssets(root)

    private fun file(name: String, vararg colors: Int) = root.resolve("$name.png").also {
        val image = BufferedImage(colors.size, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, colors.size, 1, colors, 0, colors.size)
        assertTrue(ImageIO.write(image, "png", it))
    }

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    @Test fun allBundledBrushImagesWorkWithoutACustomLibraryOrQt() {
        if (Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(96, 96, 0))
        val renderer = DesktopRasterSurface(store)
        val pixels = IntArray(96 * 96)
        val empty = mutableListOf<String>()
        fun checkAsset(name: String, surface: RasterSurface) {
            val key = try {
                renderer.prepare(surface)
            } catch (e: IOException) {
                fail("Cannot decode $name", e)
            }
            assertTrue(Core.beginStroke(48f, 48f, 1f, -1, 96f, Core.ROUND, surface = key), name)
            assertTrue(Core.render(pixels))
            if (pixels.none { it != 0 }) empty.add(name)
            Core.cancelStroke()
        }
        val tips = DesktopNativeLibrary.maskTips
        val patterns = DesktopNativeLibrary.patterns
        assertTrue(tips.isNotEmpty() && patterns.isNotEmpty())
        for (name in tips) checkAsset(name, RasterSurface(masking = true, maskTip = name))
        for (name in patterns) checkAsset(name, RasterSurface(texture = true, pattern = name))
        assertEquals(emptyList(), empty)
    }

    @Test fun portableStoreRejectsEmptyTipsAndRechecksTheImageWhenRead() {
        val tips = DesktopBrushAssetStore(root, "brushes", false) { null }
        assertFailsWith<IOException> { tips.install(file("blank", -1)) }
        assertFailsWith<IOException> { tips.install(file("clear", 0)) }
        assertTrue(tips.restore().isEmpty())
        val tip = tips.install(file("墨迹", -1, -0x1000000))
        val restored = DesktopBrushAssetStore(root, "brushes", false) { null }
        assertEquals("墨迹", restored.restore()[tip.filename])
        runBlocking { assertNotNull(restored.thumbnail(tip.filename)) }
        assertEquals(2, restored.image(tip.filename).width)
        assertFailsWith<IOException> { restored.image("../" + tip.filename) }
        assertFailsWith<IOException> { store.patterns.image(tip.filename) }
        root.resolve("brushes").listFiles()!!.single().writeText("changed")
        assertFailsWith<IOException> { restored.image(tip.filename) }
        assertTrue(restored.restore().isEmpty())
        runBlocking { assertNull(restored.thumbnail(tip.filename)) }
    }

    @Test fun grayPngAndEquivalentRgbShareAssetsAndStrokeCoverageAfterRestart() {
        val levels = intArrayOf(0, 64, 128, 192, 255)
        val gray = root.resolve("gray.png")
        val image = BufferedImage(levels.size, 1, BufferedImage.TYPE_BYTE_GRAY)
        image.raster.setSamples(0, 0, levels.size, 1, 0, levels)
        assertTrue(ImageIO.write(image, "png", gray))
        val rgb = file("rgb", *levels.map { (255 shl 24) or (it * 0x010101) }.toIntArray())
        val pattern = store.patterns.install(gray)
        val tip = store.tips.install(gray)
        assertEquals(pattern, store.patterns.install(rgb))
        assertEquals(tip, store.tips.install(rgb))

        val reopened = DesktopBrushAssets(root)
        assertEquals(mapOf(pattern.filename to pattern.label), reopened.patterns.restore())
        assertEquals(mapOf(tip.filename to tip.label), reopened.tips.restore())
        val stamp = readImageTip(reopened.tips.image(tip.filename), tip.label)
        assertContentEquals(byteArrayOf(-1, -65, 127, 63, 0), stamp.mask)
        runBlocking {
            assertNotNull(reopened.patterns.thumbnail(pattern.filename))
            assertNotNull(reopened.tips.thumbnail(tip.filename))
        }
        assertTrue(Core.newDocument(levels.size, 1, 0))
        val surface = RasterSurface(texture = true, pattern = pattern.filename, strength = 1f)
        val key = DesktopRasterSurface(reopened).prepare(surface)
        assertTrue(Core.beginStroke(2.5f, .5f, 1f, -1, 10f, Core.ROUND, surface = key))
        val pixels = IntArray(levels.size)
        assertTrue(Core.render(pixels))
        assertEquals(levels.toList(), pixels.map { it ushr 24 })
        Core.cancelStroke()
    }

    @Test fun grayAlphaPngKeepsStraightBrightnessAndIndependentCoverage() {
        val model = ComponentColorModel(
            ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false, Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE,
        )
        val image = BufferedImage(model, model.createCompatibleWritableRaster(2, 1), false, null)
        image.raster.setPixels(0, 0, 2, 1, intArrayOf(128, 64, 64, 192))
        val gray = root.resolve("alpha.png")
        assertTrue(ImageIO.write(image, "png", gray))
        val rgb = file("rgba", 0x40808080, 0xc0404040.toInt())
        assertEquals(store.patterns.install(gray), store.patterns.install(rgb))
        val tip = store.tips.install(gray)
        assertEquals(tip, store.tips.install(rgb))
        val stamp = readImageTip(store.tips.image(tip.filename), tip.label)
        assertContentEquals(byteArrayOf(64, -64), stamp.mask)
    }

    @Test fun normalizedTextureAlphaAndLuminanceDriveTheTransferAndOnlyTheChangedOptionsReload() {
        val asset = store.patterns.install(file("纹理", -0x1000000, -1, 0, 0x80000000.toInt()))
        assertEquals(asset.label, store.patterns.restore()[asset.filename])
        assertTrue(Core.newDocument(4, 1, 0))
        val renderer = DesktopRasterSurface(store)
        val base = RasterSurface(texture = true, pattern = asset.filename, strength = 1f)
        fun sample(config: RasterSurface): List<Int> {
            val key = renderer.prepare(config)
            assertEquals(key, renderer.prepare(config))
            assertTrue(Core.beginStroke(2f, .5f, 1f, -1, 8f, Core.ROUND, surface = key))
            val pixels = IntArray(4)
            assertTrue(Core.render(pixels))
            Core.cancelStroke()
            return pixels.map { it ushr 24 }
        }
        assertEquals(listOf(0, 255, 255, 127), sample(base))
        renderer.releaseDecodedAssets()
        assertEquals(listOf(0, 255, 255, 127), sample(base))
        assertEquals(listOf(255, 0, 255, 255), sample(base.copy(invert = true)))
        assertEquals(listOf(128, 255, 255, 191), sample(base.copy(strength = .5f)))
        assertEquals(listOf(128, 128, 255, 191), sample(base.copy(contrast = 0f)))
        assertEquals(List(4) { 255 }, sample(base.copy(brightness = 1f)))
        assertEquals(List(4) { 255 }, sample(base.copy(texture = false)))
    }

    @Test fun settingsRetainIndependentChoicesAndDamagedFieldsDoNotInvalidateTheRest() {
        val pattern = store.patterns.install(file("paper", -1, -0x1000000))
        val mask = store.tips.install(file("mask", 0, -1))
        val original = RasterSurface(
            texture = true, pattern = pattern.filename, scale = .7f, strength = .8f, invert = true,
            brightness = -.2f, contrast = 1.3f, masking = true, maskTip = mask.filename, shape = 1,
            ratio = .5f, spacing = .3f, angle = 175f, blend = "subtract",
        )
        DesktopPreferences(root).save(StudioState().apply { rasterSurface = original })
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        val restored = prefs.brushAssets
        assertEquals(original, state.rasterSurface.withAvailableAssets(
            restored.patterns.restore().keys, restored.tips.restore().keys,
        ))
        val props = Properties().apply {
            storeRasterSurface(original)
            setProperty("surface_scale", "NaN")
            setProperty("surface_angle", "420")
            setProperty("surface_spacing", "0")
            setProperty("surface_blend", "invalid")
        }
        val repaired = original.copy(scale = 1f, angle = 0f, spacing = .1f, blend = "multiply")
        assertEquals(repaired, props.readRasterSurface())
        assertEquals(original, state.strokeSurface())
        state.kritaAvailable = true
        assertNull(state.strokeSurface())
    }
}
