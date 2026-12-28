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
import java.io.DataOutputStream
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

    @Test fun secondaryTipFlipsPerDabOnScratchpadAndCanvasWithoutMutatingTheCachedMask() {
        val original = listOf(0, 17, 96, 160, 224, 255)
        val image = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB)
        original.forEachIndexed { index, alpha -> image.setRGB(index % 3, index / 3, alpha shl 24) }
        val file = root.resolve("asymmetric.png")
        assertTrue(ImageIO.write(image, "png", file))
        val asset = store.tips.install(file)
        // A full 64-dab block always contains both choices. Each dab occupies exactly three columns.
        val dabs = 64
        val width = 3 * dabs
        assertTrue(Core.newDocument(width, 4, 0))
        val renderer = DesktopRasterSurface(store)
        val base = RasterSurface(masking = true, maskTip = asset.filename, ratio = .5f, spacing = 1f)
        val points = floatArrayOf(1.5f, 1f, 1f, width - 1.5f, 1f, 1f)
        val mirror = floatArrayOf(1f, 0f, 0f, 0f, -1f, 4f)
        val scratch = ByteArray(width * 2 * 4)
        fun trial(action: Int, key: Long = 0) = Core.processScratchpad(
            action, width, 2, points, if (action == Core.SCRATCH_BEGIN) 2 else 0,
            Core.ROUND, -1, 6f, 1f, 0f, .1f, 0, 1f, 1f, scratch, surface = key,
        )
        fun canvas() = IntArray(width * 4).also { assertTrue(Core.render(it)) }
        fun orientations(alpha: (Int) -> Int) = List(dabs) { dab ->
            List(6) { i -> alpha(i / 3 * width + dab * 3 + i % 3) }
        }.toSet()
        fun checkFlip(surface: RasterSurface, vararg expected: List<Int>) {
            val key = renderer.prepare(surface)
            assertEquals(key, renderer.prepare(surface))
            val before = Core.info()
            assertEquals(2, trial(Core.SCRATCH_BEGIN, key))
            assertEquals(1, trial(Core.SCRATCH_END))
            assertEquals(expected.toSet(), orientations { scratch[it * 4 + 3].toInt() and 255 })
            assertEquals(before, Core.info())
            assertTrue(Core.beginSymmetricStroke(points[0], points[1], 1f, -1, 6f, Core.ROUND, mirror, key))
            assertTrue(Core.moveStroke(points, 2))
            val preview = canvas()
            assertEquals(expected.toSet(), orientations { preview[it] ushr 24 })
            for (row in 0..1) {
                val copy = 3 - row
                assertContentEquals(
                    preview.copyOfRange(row * width, (row + 1) * width),
                    preview.copyOfRange(copy * width, (copy + 1) * width),
                )
            }
            assertTrue(Core.endStroke())
            assertEquals(0, trial(Core.SCRATCH_UNDO))
            assertTrue(scratch.all { it == 0.toByte() })
            assertContentEquals(preview, canvas())
            assertTrue(Core.undo())
            assertTrue(canvas().all { it == 0 })
        }
        val horizontal = listOf(96, 17, 0, 255, 224, 160)
        val vertical = listOf(160, 224, 255, 0, 17, 96)
        checkFlip(base, original)
        checkFlip(base.copy(flipX = true), original, horizontal)
        checkFlip(base.copy(flipY = true), original, vertical)
        checkFlip(base.copy(flipX = true, flipY = true), original, original.reversed())
        checkFlip(base, original)
        renderer.releaseDecodedAssets()
        checkFlip(base.copy(flipX = true, angle = 180f), original.reversed(), vertical)
        checkFlip(base, original)
    }

    @Test fun automaticMaskHardnessControlsTheCoreAndDoesNotChangeFileTips() {
        assertTrue(Core.newDocument(256, 256, 0))
        val renderer = DesktopRasterSurface(store)
        val base = RasterSurface(masking = true)
        fun dab(surface: RasterSurface): IntArray {
            val key = renderer.prepare(surface)
            assertEquals(key, renderer.prepare(surface))
            assertTrue(Core.beginStampStroke(
                128f, 128f, 1f, -1, 256f, 1, 1, byteArrayOf(-1), 1f, 0f, false, floatArrayOf(), key,
            ))
            assertTrue(Core.endStroke())
            val image = IntArray(256 * 256)
            assertTrue(Core.render(image))
            assertTrue(Core.undo())
            return image
        }
        fun sample(shape: Int, fade: Float): List<Int> {
            val image = dab(base.copy(shape = shape, fade = fade))
            fun alpha(x: Int, y: Int) = image[y * 256 + x] ushr 24
            for (i in 0..255) {
                assertEquals(alpha(i, 128), alpha(128, 255 - i))
                assertEquals(alpha(i, i), alpha(255 - i, i))
            }
            return listOf(
                alpha(128, 128), alpha(192, 128), alpha(224, 128), alpha(255, 128),
                alpha(192, 192), alpha(224, 224), alpha(255, 255),
            )
        }
        // Axial samples distinguish radial falloff from the square's linear ramp.
        assertEquals(listOf(255, 191, 111, 2, 126, 0, 0), sample(0, 0f))
        assertEquals(listOf(255, 252, 146, 3, 166, 0, 0), sample(0, .5f))
        assertEquals(listOf(255, 255, 255, 128, 255, 0, 0), sample(0, 1f))
        assertEquals(listOf(255, 255, 255, 128, 255, 255, 128), sample(1, 1f))
        assertEquals(listOf(255, 250, 125, 2, 250, 125, 2), sample(1, .5f))
        assertEquals(listOf(255, 128, 64, 2, 128, 64, 2), sample(1, 0f))
        val tip = store.tips.install(file("file-mask", 0, 0x55000000, -1))
        val image = base.copy(maskTip = tip.filename)
        val before = dab(image)
        renderer.releaseDecodedAssets()
        assertEquals(listOf(255, 252, 146, 3, 166, 0, 0), sample(0, .5f))
        assertContentEquals(before, dab(image.copy(fade = 0f, shape = 1)))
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
            if (pixels.none { it != 0 }) {
                // A random pipe may intentionally select a transparent cell.
                val blank = name.endsWith(".gih") && store.tips.pipe(name).run {
                    val plane = width * height
                    (0 until frames).any { i -> (0 until plane).all { mask[i * plane + it] == 0.toByte() } }
                }
                if (!blank) empty.add(name)
            }
            Core.cancelStroke()
        }
        val tips = DesktopNativeLibrary.maskTips
        val patterns = DesktopNativeLibrary.patterns
        assertTrue(tips.isNotEmpty() && patterns.isNotEmpty())
        for (name in tips) checkAsset(name, RasterSurface(masking = true, maskTip = name))
        for (name in patterns) checkAsset(name, RasterSurface(texture = true, pattern = name))
        assertEquals(emptyList(), empty)
    }

    @Test fun importedPipeKeepsItsTransparentBeatAndRestartsOnScratchpadAndCanvas() {
        if (Core.hasKritaBrushes()) return
        val source = root.resolve("Echo.GIH")
        val masks = listOf(listOf(255, 0, 0), listOf(0, 0, 0), listOf(0, 0, 172))
        DataOutputStream(source.outputStream()).use { out ->
            out.writeBytes("Echo\n3 ncells:3 dim:1 rank0:3 sel0:incremental\n")
            for (row in masks) {
                for (field in listOf(30, 2, 3, 1, 1, 0x47494d50, 25)) out.writeInt(field)
                out.writeBytes("a\u0000")
                row.forEach(out::writeByte)
            }
        }
        val asset = store.tips.install(source)
        assertTrue(source.delete())
        val restored = DesktopBrushAssets(root)
        assertEquals("Echo", restored.tips.restore()[asset.filename])
        val surface = RasterSurface(masking = true, maskTip = asset.filename, ratio = .5f, spacing = 1f)
        val renderer = DesktopRasterSurface(restored)
        val expected = List(4) { masks.flatten() }.flatten()
        val width = expected.size
        val points = floatArrayOf(1.5f, .5f, 1f, width - 1.5f, .5f, 1f)
        val trial = ByteArray(width * 4)
        assertTrue(Core.newDocument(width, 1, 0))
        val key = renderer.prepare(surface)
        fun pad(action: Int, count: Int = 0) = Core.processScratchpad(
            action, width, 1, points, count, Core.ROUND, -1, 6f, 1f, 0f, .1f, 0, 1f, 1f, trial, surface = key,
        )
        assertEquals(2, pad(Core.SCRATCH_BEGIN, 2))
        assertEquals(1, pad(Core.SCRATCH_END))
        assertEquals(expected, List(width) { trial[it * 4 + 3].toInt() and 255 })
        val pixels = IntArray(width)
        assertTrue(Core.render(pixels))
        assertTrue(pixels.all { it == 0 })
        val alternate = renderer.prepare(surface.copy(maskTip = ""))
        assertNotEquals(key, alternate)
        renderer.releaseDecodedAssets()
        repeat(2) {
            val next = renderer.prepare(surface)
            assertTrue(Core.beginStroke(1.5f, .5f, 1f, -1, 6f, Core.ROUND, surface = next))
            assertTrue(Core.moveStroke(points, 2))
            assertTrue(Core.endStroke())
            assertTrue(Core.render(pixels))
            assertEquals(expected, pixels.map { it ushr 24 })
            assertTrue(Core.undo())
        }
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
        val base = RasterSurface(texture = true, pattern = asset.filename, strength = 1f, textureSoft = true)
        fun sample(config: RasterSurface, pressure: Float = 1f): List<Int> {
            val key = renderer.prepare(config)
            assertEquals(key, renderer.prepare(config))
            assertTrue(Core.beginStroke(2f, .5f, pressure, -1, 16f, Core.ROUND, surface = key))
            val pixels = IntArray(4)
            assertTrue(Core.render(pixels))
            Core.cancelStroke()
            return pixels.map { it ushr 24 }
        }
        assertEquals(listOf(0, 255, 255, 127), sample(base))
        renderer.releaseDecodedAssets()
        assertEquals(listOf(0, 255, 255, 127), sample(base))
        // Alpha modes flatten the pattern over white before inverting and adjusting it.
        assertEquals(listOf(255, 0, 0, 128), sample(base.copy(invert = true)))
        assertEquals(listOf(127, 255, 255, 191), sample(base.copy(strength = .5f)))
        assertEquals(listOf(0, 128, 128, 64), sample(base.copy(strength = .5f, textureSoft = false)))
        assertEquals(List(4) { 128 }, sample(base.copy(contrast = 0f)))
        assertEquals(List(4) { 0 }, sample(base.copy(brightness = 1f)))
        assertEquals(List(4) { 255 }, sample(base.copy(brightness = -1f)))
        assertEquals(List(4) { 255 }, sample(base.copy(texture = false)))
        assertEquals(listOf(96, 128, 128, 112), sample(base.copy(textureMinimum = 0f), .25f))
        assertEquals(listOf(48, 128, 128, 88), sample(base.copy(textureMinimum = .5f), .25f))
        assertEquals(listOf(88, 128, 128, 108), sample(base.copy(strength = .5f, textureMinimum = .5f), .25f))
    }

    @Test fun changingOnlyTheSecondaryColorInvalidatesTheGradientButNotOtherTextureModes() {
        val tile = store.patterns.install(file("ramp", -0x1000000, -1))
        assertTrue(Core.newDocument(2, 1, 0))
        val renderer = DesktopRasterSurface(store)
        val base = RasterSurface(texture = true, pattern = tile.filename, strength = 1f)
        val gradient = base.copy(textureMode = 3)
        val red = 0xffff0000.toInt()
        val blue = 0xff0000ff.toInt()
        val green = 0xff00ff00.toInt()
        fun checkColor(end: Int): Long {
            val key = renderer.prepare(gradient, end)
            assertEquals(key, renderer.prepare(gradient, end))
            assertTrue(Core.beginStroke(1f, .5f, 1f, red, 8f, Core.ROUND, surface = key))
            val pixels = IntArray(2)
            assertTrue(Core.render(pixels))
            assertContentEquals(intArrayOf(red, end), pixels)
            Core.cancelStroke()
            return key
        }
        assertNotEquals(checkColor(blue), checkColor(green))
        assertEquals(renderer.prepare(base, blue), renderer.prepare(base, green))
        renderer.releaseDecodedAssets()
        checkColor(blue)
    }

    @Test fun settingsRetainIndependentChoicesAndDamagedFieldsDoNotInvalidateTheRest() {
        val pattern = store.patterns.install(file("paper", -1, -0x1000000))
        val mask = store.tips.install(file("mask", 0, -1))
        val original = RasterSurface(
            texture = true, pattern = pattern.filename, scale = .7f, strength = .8f, invert = true,
            brightness = -.2f, contrast = 1.3f, masking = true, maskTip = mask.filename, shape = 1,
            ratio = .5f, spacing = .3f, angle = 175f, blend = "subtract", flipX = true,
            scatter = .42f, scatterBothAxes = false, fade = .37f, textureMinimum = .31f,
            textureMode = 15, textureSoft = true,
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
        props.remove("surface_flip_x")
        props.remove("surface_flip_y")
        assertEquals(repaired.copy(flipX = false), props.readRasterSurface())
        val vertical = original.copy(flipX = false, flipY = true)
        props.storeRasterSurface(vertical)
        assertEquals(vertical, props.readRasterSurface())
        props.setProperty("surface_flip_y", "broken")
        assertEquals(vertical.copy(flipY = false), props.readRasterSurface())
        props.remove("surface_scatter")
        props.remove("surface_scatter_both_axes")
        val legacy = vertical.copy(flipY = false, scatter = 0f, scatterBothAxes = true)
        assertEquals(legacy, props.readRasterSurface())
        props.setProperty("surface_scatter_both_axes", "bad")
        for (value in listOf("NaN", "-0.1", "1.01")) {
            props.setProperty("surface_scatter", value)
            assertEquals(legacy, props.readRasterSurface())
        }
        props.remove("surface_fade")
        assertEquals(legacy.copy(fade = 1f), props.readRasterSurface())
        for (bad in listOf("NaN", "1.2", "-0.5")) {
            props.setProperty("surface_fade", bad)
            assertEquals(legacy.copy(fade = 1f), props.readRasterSurface())
        }
        props.storeRasterSurface(original)
        props.remove("surface_texture_minimum")
        assertEquals(original.copy(textureMinimum = -1f), props.readRasterSurface())
        for (bad in listOf("NaN", "1.2", "-0.5")) {
            props.setProperty("surface_texture_minimum", bad)
            assertEquals(original.copy(textureMinimum = -1f), props.readRasterSurface())
        }
        props.storeRasterSurface(original)
        assertEquals("linear_height_photoshop", props.getProperty("surface_texture_mode"))
        props.remove("surface_texture_mode")
        props.remove("surface_texture_soft")
        assertEquals(original.copy(textureMode = 0, textureSoft = true), props.readRasterSurface())
        props.setProperty("surface_texture_mode", "unknown")
        props.setProperty("surface_texture_soft", "broken")
        assertEquals(original.copy(textureMode = 0, textureSoft = false), props.readRasterSurface())
        assertEquals(RasterSurface(), Properties().readRasterSurface())
        assertEquals(original, state.strokeSurface())
        state.kritaAvailable = true
        assertNull(state.strokeSurface())
    }
}
