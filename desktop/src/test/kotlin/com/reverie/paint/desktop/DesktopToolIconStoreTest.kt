// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.studio.StudioToolIconSet
import com.reverie.paint.studio.studioToolbarIconIds
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopToolIconStoreTest {
    private val directory = createTempDirectory("toolbar-icons-").toFile()
    private val store = DesktopToolIconStore(directory)
    private val archive = directory.resolve("tool-icons.zip")
    private val pack = ToolIconPack(studioToolbarIconIds)
    private val blue = 0xff207ac4.toInt()

    @AfterTest fun clean() {
        directory.deleteRecursively()
    }

    private fun png(color: Int = blue, width: Int = 16): ByteArray {
        val image = BufferedImage(width, 8, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until width) for (y in 0..7) {
            val pixel = when {
                x !in 4..11 -> 0xffcc3311.toInt()
                y < 2 -> 0
                else -> color
            }
            image.setRGB(x, y, pixel)
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun source(vararg files: Pair<String, ByteArray>): File {
        val target = directory.resolve("source.zip")
        ZipOutputStream(target.outputStream()).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return target
    }

    private fun assertIcon(image: ImageBitmap, expected: Int = blue) {
        assertEquals(128, image.width)
        assertEquals(128, image.height)
        val pixels = image.toPixelMap()
        assertEquals(0f, pixels[64, 0].alpha)
        for (x in listOf(0, 64, 127)) assertEquals(expected, pixels[x, 64].toArgb())
    }

    @Test fun previewOnlyDecodesUniqueSupportedPngsAndLeavesSettingsUntouched() {
        val good = png()
        val broken = good.copyOf(good.size - 3)
        val file = source(
            "light/BRUSH.PNG" to good,
            "eraser.png" to good, "other/Eraser.PNG" to good,
            "unknown.png" to good, "plugin.png" to good, "__MACOSX/zoom.png" to good,
            "fill.png" to broken, "shapes.png" to png(width = 4097),
            "gradient.png" to byteArrayOf(1, 2), "pan.png" to png(0xff336600.toInt()),
        )
        val preview = readToolbarPack(file, pack)
        assertEquals(listOf("brush", "pan"), preview.matches.map { it.id })
        assertIcon(preview.matches.first().image)
        assertIcon(preview.matches.last().image, 0xff336600.toInt())
        val skipped = preview.skipped.groupingBy { it.reason }.eachCount()
        assertEquals(2, skipped[ToolIconPack.Reason.DUPLICATE])
        assertEquals(3, skipped[ToolIconPack.Reason.UNKNOWN])
        assertEquals(3, skipped[ToolIconPack.Reason.INVALID])
        assertEquals(StudioToolIconSet(), store.load())
        assertEquals(listOf(file), directory.listFiles()!!.toList())
    }

    @Test fun pngCropAndThemeChoiceSurviveRestartAndDoNotEraseTextOrBuiltinChoices() {
        val image = readToolbarImage(directory.resolve("photo.png").apply { writeBytes(png()) })
        assertIcon(image)
        val text = CustomToolIcon.Text("A✦")
        val builtin = CustomToolIcon.Builtin("ic_heart")
        store.set("eraser", text)
        store.set("shapes", builtin)
        val result = store.setImages(mapOf("brush" to image, "fill" to image), true)
        val restored = DesktopToolIconStore(directory).load()
        assertEquals(result.values, restored.values)
        assertEquals(text, restored.values["eraser"])
        assertEquals(builtin, restored.values["shapes"])
        assertEquals(CustomToolIcon.Image("brush.png", true), restored.values["brush"])
        assertIcon(restored.images.getValue("brush.png"))
        fun brushBytes() = ZipFile(archive).use { zip ->
            zip.getInputStream(zip.getEntry("brush.png")).use { it.readBytes() }
        }
        val before = brushBytes()
        store.set("brush", CustomToolIcon.Image("brush.png", false))
        assertContentEquals(before, brushBytes())
        assertEquals(CustomToolIcon.Image("brush.png", false), store.load().values["brush"])
        assertIcon(store.load().images.getValue("brush.png"))
        store.set("brush", null)
        store.set("fill", text)
        assertTrue(store.load().images.isEmpty())
        store.reset()
        assertEquals(StudioToolIconSet(), DesktopToolIconStore(directory).load())
    }

    @Test fun unrelatedChangesMadeAfterThePreviewArePreserved() {
        val other = DesktopToolIconStore(directory)
        val file = source("brush.png" to png(), "fill.png" to byteArrayOf())
        val preview = readToolbarPack(file, pack)
        other.set("fill", CustomToolIcon.Text("X"))
        store.setImages(preview.matches.associate { it.id to it.image }, false)
        val current = other.load()
        assertEquals(CustomToolIcon.Text("X"), current.values["fill"])
        assertIcon(current.images.getValue("brush.png"))
    }

    @Test fun rejectedOrBusyBatchesNeverPublishPartialChanges() {
        store.set("brush", CustomToolIcon.Text("B"))
        val initial = archive.readBytes()
        val image = ImageBitmap(128, 128)
        assertFails { store.setImages(mapOf("brush" to image, "unknown" to image), true) }
        assertFails { store.setImages(mapOf("brush" to image, "pan" to ImageBitmap(1, 1)), false) }
        assertFails { store.set("brush", CustomToolIcon.Image("pan.png")) }
        withLibraryLock(directory.resolve("tool-icons.lock")) {
            assertFailsWith<IOException> { store.setImages(mapOf("brush" to image), false) }
        }
        assertContentEquals(initial, archive.readBytes())
        assertEquals(CustomToolIcon.Text("B"), store.load().values["brush"])
    }

    @Test fun aDamagedSettingsFileIsNeverSilentlyReplaced() {
        val initial = png()
        archive.writeBytes(initial)
        assertFails { store.set("fill", CustomToolIcon.Text("F")) }
        assertContentEquals(initial, archive.readBytes())
    }
}
