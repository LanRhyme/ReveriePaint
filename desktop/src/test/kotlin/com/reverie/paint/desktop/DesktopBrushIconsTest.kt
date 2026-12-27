// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.studio.brushScratchpadIcon
import java.awt.image.BufferedImage
import java.io.IOException
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopBrushIconsTest {
    private val root = createTempDirectory("brush-icons-").toFile()
    private val icons = DesktopBrushIcons(root)

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    @Test fun iconIsCenterCroppedNormalizedAndAvailableAfterRestart() {
        val source = root.resolve("input.png")
        val image = BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            image.setRGB(x, y, if (x in 2..5) 0xff00ff00.toInt() else 0xffff0000.toInt())
        }
        ImageIO.write(image, "png", source)
        val id = icons.install(source)
        assertTrue(BrushCatalog.validIcon(id))
        assertEquals(id, icons.install(source))
        val bytes = DesktopBrushIcons(root).archivePng(id)
        val icon = ImageIO.read(bytes.inputStream())
        assertEquals(256, icon.width)
        assertEquals(256, icon.height)
        for (x in listOf(4, 128, 250)) assertEquals(0xff00ff00.toInt(), icon.getRGB(x, 123))
        val other = DesktopBrushIcons(root.resolve("elsewhere"))
        val install = other.preparePng(id, bytes)
        assertNull(runBlocking { other.thumbnail(id) })
        install()
        assertContentEquals(bytes, other.archivePng(id))
        assertEquals(256, runBlocking { other.thumbnail(id) }?.height)
        assertFalse(root.resolve("brushes").exists())
        assertFalse(root.resolve("patterns").exists())
    }

    @Test fun scratchpadCropsInkWithPaddingAndGeneratesTheSharedArcForAnEmptyPad() {
        val pad = ImageBitmap(200, 150)
        val empty = brushScratchpadIcon(pad, Color.Red, 12f, .8f)
        val fallback = brushScratchpadIcon(null, Color.Red, 12f, .8f)
        assertEquals(icons.install(fallback), icons.install(empty))
        val curve = ImageIO.read(icons.archivePng(icons.install(empty)).inputStream())
        val background = 0xfff3f2f0.toInt()
        assertEquals(background, curve.getRGB(0, 0))
        assertNotEquals(background, curve.getRGB(128, 128))
        val paint = Paint().apply { color = Color.Green }
        Canvas(pad).drawRect(119f, 102f, 183f, 134f, paint)
        val id = icons.install(brushScratchpadIcon(pad, Color.Red, 12f, .8f))
        val ink = ImageIO.read(icons.archivePng(id).inputStream())
        assertEquals(0xff00ff00.toInt(), ink.getRGB(128, 128))
        assertEquals(0xff00ff00.toInt(), ink.getRGB(44, 128))
        assertEquals(background, ink.getRGB(128, 56))
        assertEquals(background, ink.getRGB(28, 128))
        assertFailsWith<FileFailure> { icons.install(pad) }
    }

    @Test fun neverTrustPathsWrongDimensionsOrCorruptImages() {
        val input = root.resolve("small.png")
        ImageIO.write(BufferedImage(4, 8, BufferedImage.TYPE_INT_ARGB), "png", input)
        val bytes = input.readBytes()
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        assertFailsWith<FileFailure> { icons.preparePng(digest, bytes) }
        assertFailsWith<FileFailure> { icons.preparePng("0".repeat(64), bytes) }
        assertFailsWith<FileFailure> { icons.archivePng("../small") }
        val id = icons.install(input)
        root.resolve("icons/$id.png").writeBytes(byteArrayOf(1))
        assertNull(runBlocking { icons.thumbnail(id) })
        assertFailsWith<IOException> { icons.install(input) }
        input.writeBytes(byteArrayOf(0))
        assertFailsWith<FileFailure> { icons.install(input) }
    }
}
