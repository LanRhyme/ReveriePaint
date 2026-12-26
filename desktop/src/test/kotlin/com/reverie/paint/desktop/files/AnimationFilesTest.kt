// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.FileImageInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AnimationFilesTest {
    private val directory = Files.createTempDirectory("翻页🐈").toFile()

    @AfterTest
    fun clean() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun setup(width: Int = 2, height: Int = 1) {
        val layers = listOf(
            LayerInfo(0, "底", true, 255),
            LayerInfo(0, "红", true, 128),
            LayerInfo(0, "绿", true, 255),
            LayerInfo(0, "隐藏", false, 255),
        )
        val pixels = arrayOf(
            IntArray(width * height) { 0xff0000ff.toInt() },
            IntArray(width * height) { 0xffff0000.toInt() },
            IntArray(width * height) { if (it == 0) 0 else 0xff00ff00.toInt() },
            IntArray(width * height),
        )
        assertTrue(Core.replaceDocument(width, height, layers, pixels, 1))
    }

    @Test
    fun `PNG sequence keeps original dimensions alpha and the supplied playback order`() {
        setup(1536, 4)
        val before = Core.info()
        val file = File(directory, "帧.ZIP")
        exportAnimation(file, listOf(2, 1, 2), -1, 12, true)
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(listOf("0001.png", "0002.png", "0003.png"), names)
            for ((i, name) in names.withIndex()) {
                val image = zip.getInputStream(zip.getEntry(name)).use { ImageIO.read(it) }
                assertEquals(1536, image.width)
                assertEquals(4, image.height)
                assertEquals(if (i == 1) 0x80ff0000.toInt() else 0, image.getRGB(0, 0))
                assertEquals(if (i == 1) 0x80ff0000.toInt() else 0xff00ff00.toInt(), image.getRGB(1535, 3))
            }
        }
        assertEquals(before, Core.info())
    }

    @Test
    fun `GIF uses per frame colors on white and accumulates 30 frames to exactly one second`() {
        setup()
        val file = File(directory, "短片.GIF")
        val before = Core.info()
        exportAnimation(file, List(30) { 1 + it % 2 }, -1, 30, true)
        file.readGif { reader ->
            assertEquals(30, reader.getNumImages(true))
            var ticks = 0
            repeat(30) { i ->
                val tree = reader.frameMetadata(i)
                val control = tree.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
                ticks += control.getAttribute("delayTime").toInt()
                assertEquals(((i + 1) * 100 + 15) / 30, ticks)
                val loops = tree.getElementsByTagName("ApplicationExtension")
                assertEquals(if (i == 0) 1 else 0, loops.length)
                if (i == 0) {
                    val ext = loops.item(0) as IIOMetadataNode
                    assertEquals("NETSCAPE", ext.getAttribute("applicationID"))
                    assertEquals("2.0", ext.getAttribute("authenticationCode"))
                    assertContentEquals(byteArrayOf(1, 0, 0), ext.userObject as ByteArray)
                }
                val image = reader.read(i)
                val pink = 0xffff7f7f.toInt()
                assertEquals(if (i % 2 == 0) pink else -1, image.getRGB(0, 0))
                assertEquals(if (i % 2 == 0) pink else 0xff00ff00.toInt(), image.getRGB(1, 0))
            }
            assertEquals(100, ticks)
        }
        assertEquals(before, Core.info())
    }

    @Test
    fun `single playback GIF scales the composite over the chosen lower layer without a loop extension`() {
        setup(2560, 20)
        val file = File(directory, "封面.gif")
        exportAnimation(file, listOf(1), 0, 1, false)
        file.readGif { reader ->
            val tree = reader.frameMetadata(0)
            assertEquals(0, tree.getElementsByTagName("ApplicationExtension").length)
            val control = tree.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
            assertEquals("100", control.getAttribute("delayTime"))
            val image = reader.read(0)
            assertEquals(1280, image.width)
            assertEquals(10, image.height)
            assertEquals(0xff80007f.toInt(), image.getRGB(0, 0))
        }
    }

    @Test
    fun `bad ranges and failed native transfers keep both export targets unchanged`() {
        setup()
        val original = byteArrayOf(3, 4, 5)
        for (ext in listOf("gif", "zip", "revp")) {
            val file = File(directory, "旧文件.$ext").apply { writeBytes(original) }
            fun reject(order: List<Int>, background: Int = -1, fps: Int = 30) {
                assertFailsWith<IOException> { exportAnimation(file, order, background, fps, false) }
                assertContentEquals(original, file.readBytes())
            }
            if (ext == "revp") {
                reject(listOf(1))
                continue
            }
            for (frame in listOf(-1, 3, 4)) reject(listOf(1, frame))
            reject(emptyList())
            reject(listOf(1), 1)
            reject(listOf(1), -2)
            reject(listOf(1), fps = 0)
            reject(listOf(1), fps = 31)
            reject(List(2 * Core.MAX_LAYERS + 1) { 1 })
            assertTrue(Core.beginStroke(0f, 0f, 1f, -1, 1f, Core.ROUND))
            try {
                reject(listOf(1, 2))
            } finally {
                Core.cancelStroke()
            }
        }
        assertTrue(directory.listFiles()!!.none { it.extension == "tmp" })
    }

    private fun ImageReader.frameMetadata(index: Int): IIOMetadataNode {
        val metadata = getImageMetadata(index)
        return metadata.getAsTree(metadata.nativeMetadataFormatName) as IIOMetadataNode
    }

    private fun File.readGif(check: (ImageReader) -> Unit) {
        FileImageInputStream(this).use { stream ->
            val reader = ImageIO.getImageReaders(stream).next()
            try {
                reader.input = stream
                check(reader)
            } finally {
                reader.dispose()
            }
        }
    }
}
