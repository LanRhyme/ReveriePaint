// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** These tests can also be run without the native painting library on the classpath. */
class ReferenceImageTest {
    private val directory = Files.createTempDirectory("参考🧭").toFile()

    @AfterTest
    fun close() {
        directory.deleteRecursively()
    }

    @Test
    fun `small PNG references keep their size and alpha`() {
        val file = File(directory, "透明.PNG")
        val source = BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(1, 0, 0x80804020.toInt())
        source.setRGB(2, 0, 0xff448899.toInt())
        ImageIO.write(source, "png", file)
        val preview = readReference(file)
        assertEquals(3, preview.width)
        assertEquals(1, preview.height)
        val pixels = IntArray(3)
        preview.readPixels(pixels)
        assertEquals(0, pixels[0] ushr 24)
        assertEquals(128, pixels[1] ushr 24)
        assertEquals(0xff448899.toInt(), pixels[2])
    }

    @Test
    fun `a portrait JPEG is scaled proportionally and rotated according to Exif`() {
        val file = File(directory, "相机.jpeg")
        val image = BufferedImage(3072, 192, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = java.awt.Color.RED
            graphics.fillRect(0, 0, 1536, 192)
        } finally {
            graphics.dispose()
        }
        ImageIO.write(image, "jpg", file)
        file.writeBytes(file.readBytes().withOrientation(6))
        val preview = readReference(file)
        assertEquals(128, preview.width)
        assertEquals(2048, preview.height)
        val pixels = IntArray(preview.width * preview.height)
        preview.readPixels(pixels)
        assertTrue((pixels.first() ushr 16 and 255) > 250)
        assertTrue((pixels.last() ushr 16 and 255) < 5)
    }

    @Test
    fun `unsupported files oversized images and broken PNGs are rejected`() {
        val file = File(directory, "large.png")
        val source = BufferedImage(8193, 1, BufferedImage.TYPE_INT_ARGB)
        ImageIO.write(source, "png", file)
        assertFailsWith<IOException> { readReference(file) }
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<IOException> { readReference(file) }
        assertFailsWith<IOException> { readReference(File(directory, "drawing.ora")) }
    }
}
