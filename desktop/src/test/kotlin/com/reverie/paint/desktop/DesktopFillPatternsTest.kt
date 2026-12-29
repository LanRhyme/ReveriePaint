// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.studio.StudioPresets
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopFillPatternsTest {
    private val root = createTempDirectory("paint-patterns").toFile()
    private val input = root.resolve("海 🟦.png")

    @AfterTest fun clear() {
        root.deleteRecursively()
    }

    private val assets = DesktopBrushAssets(root)
    private val presets = StudioPresets()

    private fun library(choose: () -> File?) = assets.fillPatterns.library(presets) { choose() }

    private fun reopen() = DesktopBrushAssets(root).fillPatterns.let { fills ->
        fills.library(StudioPresets().apply { customPatterns = fills.restore() }) { null }
    }

    @Test fun preservesTransparencyAndKeepsALibraryCopyIndependentOfSourceAndScaling() = runBlocking {
        val bitmap = BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB)
        bitmap.setRGB(1, 1, 0x80ff0000.toInt())
        assertTrue(ImageIO.write(bitmap, "png", input))
        val lib = library { input }
        val original = assertNotNull(lib.importPattern!!.invoke())
        assertNotNull(lib.importPattern!!.invoke())
        val stored = lib.list().single()
        assertEquals(input.nameWithoutExtension, stored.name)
        assertTrue(input.delete())
        assertEquals(mapOf(stored.id to stored.name), presets.customPatterns)
        assertFalse(stored.deletable)
        val restored = reopen()
        assertEquals(listOf(stored), restored.list())
        assertNull(restored.importPattern!!.invoke())
        val copy = restored.load(stored.id)
        assertEquals(0x80ff0000.toInt(), copy.toPixelMap()[1, 1].toArgb())
        assertEquals(0, copy.toPixelMap()[2, 1].toArgb())
        assertEquals(8, restored.scaled(copy, 200f, false).width)
        assertEquals(4, restored.load(stored.id).width)
        assertNotNull(restored.thumbnail(stored.id))
        assertFalse(restored.delete!!.invoke(stored.id))
        assertEquals(listOf(stored), restored.list())
        assertEquals(4, original.width)
    }

    @Test fun bothImportOrdersShareOneTextureAndKeepTheFirstName() = runBlocking {
        val image = BufferedImage(5, 4, BufferedImage.TYPE_INT_ARGB)
        val other = root.resolve("Brush.png")
        val lib = library { input }
        fun writeBoth() {
            assertTrue(ImageIO.write(image, "png", input))
            input.copyTo(other, overwrite = true)
        }
        writeBoth()
        assertNotNull(lib.importPattern!!.invoke())
        val fromFill = assets.patterns.install(other)
        assertEquals(input.nameWithoutExtension, fromFill.label)
        assertEquals(fromFill.filename, lib.list().single().id)

        image.setRGB(3, 2, -1)
        writeBoth()
        val fromBrush = assets.patterns.install(other)
        presets.customPatterns = presets.customPatterns + (fromBrush.filename to fromBrush.label)
        assertNotNull(lib.importPattern!!.invoke())
        assertEquals("Brush", fromBrush.label)
        assertEquals(setOf(fromFill.filename, fromBrush.filename), lib.list().map { it.id }.toSet())
        assertEquals(2, root.resolve("patterns").listFiles()!!.size)
        assertFalse(root.resolve("fill-patterns").exists())
        assertEquals(lib.list().toSet(), reopen().list().toSet())
    }

    @Test fun legacyCopiesAreRegisteredOnceWithoutModifyingDamagedOrOriginalFiles() = runBlocking {
        val image = BufferedImage(5, 4, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(3, 2, -1)
        assertTrue(ImageIO.write(image, "png", input))
        val png = assets.patterns.normalizedPng(input)
        val hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(png))
        val folder = root.resolve("fill-patterns").apply { mkdir() }
        val good = folder.resolve("${hash}_legacy.png").apply { writeBytes(png) }
        val bad = folder.resolve("${"0".repeat(64)}_other.png").apply { writeBytes(png) }
        val id = "rp_p_$hash.png"
        val lib = reopen()
        assertEquals(mapOf(id to "legacy"), assets.patterns.restore())
        assertEquals(setOf(id, bad.name), lib.list().map { it.id }.toSet())
        assertFalse(lib.delete!!.invoke(good.name))
        assertContentEquals(png, good.readBytes())
        assertContentEquals(png, bad.readBytes())
        assertFailsWith<IOException> { lib.load(bad.name) }
        assertTrue(lib.delete!!.invoke(bad.name))
        assertEquals(id, reopen().list().single().id)
        assertEquals(1, root.resolve("patterns").listFiles()!!.size)
        assertEquals(-1, lib.load(id).toPixelMap()[3, 2].toArgb())
    }

    @Test fun invalidImagesAndForeignPathsNeverReachTheLibraryOrDeleteArbitraryFiles() = runBlocking {
        val lib = library { input }
        input.writeText("broken")
        assertFailsWith<IOException> { lib.importPattern!!.invoke() }
        assertFailsWith<IOException> { lib.load("../" + input.name) }
        assertFailsWith<IOException> { lib.delete!!.invoke("../" + input.name) }
        assertTrue(input.exists())
        assertTrue(lib.list().isEmpty())
    }
}
