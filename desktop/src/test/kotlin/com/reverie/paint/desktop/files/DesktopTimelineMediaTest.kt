// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopTimelineMediaTest {
    private val root = Files.createTempDirectory("timeline media ").toFile()
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun png(name: String, width: Int, height: Int, color: Int): File {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, color)
        return File(root, name).also { assertTrue(ImageIO.write(image, "png", it)) }
    }

    private fun decode(
        vararg files: File, w: Int = 4, h: Int = 3, fps: Int = 10, max: Int = 300,
    ): List<IntArray> {
        val frames = mutableListOf<IntArray>()
        val n = decodeTimelineMedia(files.map { FileVersion.observe(it) }, w, h, fps, max, TimelineTask()) {
            frames += it.copyOf()
        }
        assertEquals(n, frames.size)
        return frames
    }

    @Test fun imageSequenceKeepsSelectionOrderTopLeftOriginAndStraightAlpha() {
        val large = png("B.png", 10, 9, blue)
        val small = png("A.PNG", 2, 1, 0x70304050)
        val frames = decode(large, small, large)
        assertEquals(3, frames.size)
        assertTrue(frames.first().all { it == blue })
        assertContentEquals(IntArray(12) { if (it < 2) 0x70304050 else 0 }, frames[1])
        assertContentEquals(frames.first(), frames.last())
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { decode(small, large, max = 1) }.issue)
    }

    @Test fun singleStaticGifKeepsOneKeyEvenWithAHighFrameRate() {
        val file = File(root, "one.GIF")
        val image = BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, red)
        assertTrue(ImageIO.write(image, "gif", file))
        val frame = decode(file, fps = 240, max = 1).single()
        assertEquals(red, frame.first())
        assertEquals(0, frame.last())
    }

    private fun animation(extension: String): File {
        val file = File(root, "test.$extension")
        val alpha = extension == "webp"
        val image = BufferedImage(5, 3, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        writeFrameSequence(FileVersion.observe(file), intArrayOf(red, green, blue), fps = 10) { color ->
            for (y in 0 until 3) for (x in 0 until 5) image.setRGB(x, y, color)
            if (alpha) image.setRGB(1, 0, if (color == green) 0 else 0x31334455)
            image
        }
        return file
    }

    @Test fun animatedGifAndWebpAreSampledByTimeAndDoNotLoseATransparentReplacement() {
        for (ext in listOf("gif", "webp")) {
            val file = animation(ext)
            val frames = decode(file, fps = 20, max = 6)
            assertEquals(listOf(red, red, green, green, blue, blue), frames.map { it[0] })
            assertEquals(listOf(red, blue), decode(file, fps = 5).map { it[0] })
            if (ext == "webp") {
                assertEquals(0x31334455, frames.first()[1])
                assertEquals(0, frames[2][1])
            }
            assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { decode(file, fps = 20, max = 5) }.issue)
            assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { decode(file, file) }.issue)
        }
    }

    @Test fun overlappingGifRectanglesRestoreThePreviousImageBeforeTheNextFrame() {
        // Two local indices per frame. The second is transparent, the first sets a single pixel.
        fun patch(x: Int, color: Int, disposal: Int) = byteArrayOf(
            0x21, -7, 4, (4 * disposal + 1).toByte(), 10, 0, 1, 0,
            0x2c, x.toByte(), 0, 0, 0, 2, 0, 1, 0, -128,
            (color ushr 16).toByte(), (color ushr 8).toByte(), color.toByte(), -1, 0, -1,
            2, 2, 0x44, 0x0a, 0,
        )
        val file = File(root, "offset.gif")
        file.writeBytes(
            "GIF89a".encodeToByteArray() + byteArrayOf(4, 0, 1, 0, 0, 0, 0) +
                patch(0, red, 1) + patch(1, green, 3) + patch(2, blue, 1) + 0x3b.toByte(),
        )
        val frames = decode(file, h = 1)
        assertContentEquals(intArrayOf(red, 0, 0, 0), frames[0])
        assertContentEquals(intArrayOf(red, green, 0, 0), frames[1])
        assertContentEquals(intArrayOf(red, 0, blue, 0), frames[2])
    }

    @Test fun incompleteOrOversizedContainersAreRejectedBeforeTheFirstTransfer() {
        for (ext in listOf("gif", "webp")) {
            val file = animation(ext)
            val data = file.readBytes()
            fun reject(bytes: ByteArray) {
                file.writeBytes(bytes)
                var count = 0
                assertFailsWith<FileFailure> {
                    decodeTimelineMedia(listOf(FileVersion.observe(file)), 4, 3, 10, 20, TimelineTask()) { count++ }
                }
                assertEquals(0, count)
            }
            reject(data.copyOf(data.size - 1))
            reject(data.copyOf().apply { this[if (ext == "webp") 26 else 7] = 0x7f })
            if (ext == "webp") reject(data.copyOf().apply { this[58] = 0x42 }) // ANMF width differs from VP8L.
        }
    }

    @Test fun cancelledAndExternallyReplacedSourcesNeverCompleteATransaction() {
        val first = png("first.png", 2, 2, red)
        val second = png("second.png", 2, 2, green)
        val sources = listOf(FileVersion.observe(first), FileVersion.observe(second))
        val task = TimelineTask()
        val cancelled = assertFailsWith<FileFailure> {
            decodeTimelineMedia(sources, 4, 4, 10, 10, task) { task.cancel() }
        }
        assertIs<TimelineCancelled>(cancelled.cause)
        var count = 0
        val changed = assertFailsWith<FileFailure> {
            decodeTimelineMedia(sources, 4, 4, 10, 10, TimelineTask()) {
                if (++count == 2) first.appendText("new version")
            }
        }
        assertEquals(FileError.CHANGED, changed.issue)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            decodeTimelineMedia(sources, 4, 4, 10, 10, TimelineTask()) {}
        }.issue)
    }
}
