// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.ColorQuantizer
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PaletteFilesTest {
    private val directory = Files.createTempDirectory("色板🎨").toFile()
    private val file = File(directory, "节气🌱.GPL")

    @AfterTest
    fun close() {
        directory.deleteRecursively()
    }

    @Test
    fun `GPL handles BOM CRLF tabs names and comments while retaining duplicate swatches`() {
        file.writeText(
            "\uFEFFGIMP Palette\r\nName: 风景 🌻\r\nColumns: 8\r\n# Krita\r\n" +
                "   0  128\t255\t海 天\r\n#\r\n255 0 13 red\r\n\r\n0 128 255",
        )
        assertEquals(ImportedPalette("风景 🌻", listOf("#0080FF", "#FF000D", "#0080FF")), readPalette(file))
        file.writeText("GIMP Palette\n#\n   0 0 0\n")
        assertEquals(ImportedPalette("节气🌱", listOf("#000000")), readPalette(file))
    }

    @Test
    fun `all 256 colors round trip as UTF-8 RGB triplets`() {
        val colors = List(256) { "#%02X40AB".format(it) }
        writePalette(file, "画布🖌️", colors.map { it.lowercase() })
        assertTrue(file.readText().startsWith("GIMP Palette\nName: 画布🖌️\nColumns: 8\n#\n0 64 171\n"))
        assertEquals(ImportedPalette("画布🖌️", colors), readPalette(file))
        file.appendText("1 2 3\n")
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readPalette(file) }.issue)
    }

    @Test
    fun `invalid GPL content fails as a whole`() {
        for (body in listOf(
            "", "#\n", "256 0 0", "0 -1 0", "1 2", "1 2 3\nbad", "1 2 3\nName: late",
            "1 2 3\u0000", "1 2 3x", "Columns: -1\n1 2 3", "Name: A\nName: B\n1 2 3",
        )) {
            file.writeText("GIMP Palette\n$body")
            assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { readPalette(file) }.issue)
        }
        file.writeText("Palette\n1 2 3\n")
        assertFailsWith<FileFailure> { readPalette(file) }
        file.writeBytes("GIMP Palette\n1 2 3 ".toByteArray() + 0xc0.toByte())
        assertFailsWith<FileFailure> { readPalette(file) }
        file.writeText("GIMP Palette\n1 2 3\n#" + " ".repeat(256 * 1024))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readPalette(file) }.issue)
    }

    @Test
    fun `invalid export preserves the previous palette and removes partial files`() {
        val colors = listOf("#123ABC")
        writePalette(file, "旧", colors)
        for (name in listOf(" ", "x\r\n1 2 3", "\uD800", "x".repeat(81))) {
            assertFailsWith<FileFailure> { writePalette(file, name, colors) }
        }
        for (bad in listOf(emptyList(), colors + "#ZZZZZZ", colors + "#1234", List(257) { colors.first() })) {
            assertFailsWith<FileFailure> { writePalette(file, "新", bad) }
        }
        assertFailsWith<FileFailure> { writePalette(File(directory, "new.png"), "新", colors) }
        assertEquals(listOf(file), directory.listFiles()?.toList())
        assertEquals(ImportedPalette("旧", colors), readPalette(file))
    }

    @Test
    fun `PNG samples skip transparent colors and truncate names without splitting a surrogate pair`() {
        val prefix = "x".repeat(79)
        val png = File(directory, "$prefix🌈.png")
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0x3fffffff)
        ImageIO.write(image, "png", png)
        assertFailsWith<FileFailure> { readPalette(png) }
        image.setRGB(1, 0, 0x40ab34cd)
        ImageIO.write(image, "png", png)
        assertEquals(ImportedPalette(prefix, listOf("#AB34CD")), readPalette(png))
        file.writeText("GIMP Palette\nName: $prefix🌈\n1 2 3\n")
        assertEquals(prefix, readPalette(file).name)
    }

    @Test
    fun `JPEG samples use the oriented thumbnail capped at 240 pixels`() {
        val jpeg = File(directory, "照片.jpeg")
        val image = BufferedImage(480, 220, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            image.setRGB(x, y, (x shl 15) + (y shl 8) + (x + y) % 256)
        }
        ImageIO.write(image, "jpeg", jpeg)
        jpeg.writeBytes(jpeg.readBytes().withOrientation(6))
        val small = ImageIO.read(jpeg).thumbnail(240)
        val rotated = IntArray(240 * 110) { small.getRGB(it / 110, 109 - it % 110) }
        val expected = ColorQuantizer.extractPalette(rotated, targetCount = 30)
        val raw = small.getRGB(0, 0, 240, 110, null, 0, 240)
        assertNotEquals(expected, ColorQuantizer.extractPalette(raw))
        assertEquals(ImportedPalette("照片", expected), readPalette(jpeg))
    }

    @Test
    fun `reject oversized images and incorrect extensions`() {
        val jpeg = File(directory, "画.jpg")
        ImageIO.write(BufferedImage(8193, 1, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readPalette(jpeg) }.issue)
        ImageIO.write(BufferedImage(3, 5, BufferedImage.TYPE_INT_RGB), "png", jpeg)
        assertFailsWith<FileFailure> { readPalette(jpeg) }
        val unknown = jpeg.copyTo(File(directory, "画.bin"))
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { readPalette(unknown) }.issue)
    }
}
