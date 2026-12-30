// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.studio.TimelapseExportOptions
import com.reverie.paint.studio.TimelapseFormat
import org.jcodec.api.FrameGrab
import org.jcodec.common.io.NIOUtils
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.FileImageInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesktopTimelapseExportTest {
    private val dir = Files.createTempDirectory("Reverie frames ").toFile()
    private val store = DesktopTimelapseStore(File(dir, "frames")).apply { begin() }

    @AfterTest fun close() {
        store.close()
        dir.deleteRecursively()
    }

    private fun append(color: Color, width: Int = 32, height: Int = 32) {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            try {
                this.color = color
                fillRect(0, 0, width, height)
            } finally {
                dispose()
            }
        }
        store.append(image, quality = 100, maxFrames = 3000)
    }

    private fun target(file: String) = FileVersion.observe(File(dir, file))

    private fun noPartials() = assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith(".reverie-") })

    @Test fun sampleOrderSpansTheSelectionAndCountsOnlyOneSecondOfHold() {
        val options = TimelapseExportOptions(TimelapseFormat.GIF, durationSec = 15, fps = 8, start = 3, end = 5)
        val up = options.sampleOrder()
        assertEquals(128, up.size)
        assertContentEquals(List(30) { 3 } + List(60) { 4 } + List(38) { 5 }, up.toList())
        val down = options.copy(end = 19_999, holdEndFrames = false).sampleOrder()
        assertEquals(120, down.size)
        assertEquals(3, down.first())
        assertEquals(19_999, down.last())
        assertTrue((1..down.lastIndex).all { down[it] > down[it - 1] })
        assertContentEquals(intArrayOf(3), options.copy(end = 3, durationSec = 0, holdEndFrames = false).sampleOrder())
    }

    @Test fun pngSequenceUsesOnlyTheSelectedRangeAndFitsEachSourceToTheFinalAspect() {
        append(Color.BLUE)
        append(Color.RED, 20, 40)
        append(Color.GREEN, 80, 40)
        append(Color.BLACK, 96, 96)
        val stats = store.stats()
        val options = TimelapseExportOptions(TimelapseFormat.ZIP, scale = .5f, start = 1, end = 2)
        val out = target("partial.ZIP")
        val progress = mutableListOf<Pair<Int, Int>>()
        exportTimelapse(store, out, options, "Excluded", TimelineTask { i, n -> progress += i to n })
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        ZipFile(out.path.toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(listOf("frame_0000.png", "frame_0001.png"), names)
            fun frame(name: String) = zip.getInputStream(zip.getEntry(name)).use { ImageIO.read(it) }
            val first = frame("frame_0000.png")
            val last = frame("frame_0001.png")
            for (image in listOf(first, last)) assertEquals(40 to 20, image.width to image.height)
            assertEquals(Color.BLACK.rgb, first.getRGB(13, 10))
            assertTrue(Color(first.getRGB(15, 10)).red > 240)
            assertTrue(Color(first.getRGB(24, 10)).red > 240)
            assertEquals(Color.BLACK.rgb, first.getRGB(26, 10))
            assertTrue(Color(last.getRGB(0, 0)).green > 240)
            assertTrue(Color(last.getRGB(39, 19)).green > 240)
        }
        assertEquals(stats, store.stats())
        noPartials()
    }

    @Test fun optionalWatermarkLeavesTheRecordingAndTheCleanExportUnmodified() {
        append(Color.WHITE, 384, 160)
        val options = TimelapseExportOptions(TimelapseFormat.ZIP, end = 0)
        fun pixels(mark: Boolean, name: String): IntArray {
            val out = target("still.zip")
            exportTimelapse(store, out, options.copy(showWatermark = mark), name)
            return ZipFile(out.path.toFile()).use { zip ->
                val frame = zip.getInputStream(zip.entries().nextElement()).use { ImageIO.read(it) }
                frame.getRGB(0, 0, frame.width, frame.height, null, 0, frame.width)
            }
        }
        val clean = pixels(false, "Artist")
        val branded = pixels(true, "")
        val signed = pixels(true, "Artist")
        assertTrue(clean.all { it == Color.WHITE.rgb })
        assertFalse(clean.contentEquals(branded))
        assertFalse(branded.contentEquals(signed))
        assertTrue(signed.take(384 * 80).all { it == Color.WHITE.rgb })
        assertContentEquals(clean, pixels(false, "Someone else"))
        assertEquals(Color.WHITE.rgb, store.read(0).getRGB(300, 140))
    }

    @Test fun gifIsDecodableWithCentisecondRoundingAndAnUnchangedTail() {
        append(Color.RED)
        append(Color.BLUE)
        val options = TimelapseExportOptions(TimelapseFormat.GIF, end = 1)
        val out = target("progress.gif")
        exportTimelapse(store, out, options, "")
        FileImageInputStream(out.path.toFile()).use { input ->
            val reader = ImageIO.getImageReaders(input).next()
            try {
                reader.input = input
                assertEquals(14, reader.getNumImages(true))
                var centiseconds = 0
                for (i in 0 until 14) {
                    val metadata = reader.getImageMetadata(i)
                    val root = metadata.getAsTree(metadata.nativeMetadataFormatName) as IIOMetadataNode
                    val control = root.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
                    centiseconds += control.getAttribute("delayTime").toInt()
                    val color = Color(reader.read(i).getRGB(8, 8))
                    assertTrue(if (i == 0) color.red > 230 else color.blue > 230)
                }
                assertEquals(117, centiseconds)
            } finally {
                reader.dispose()
            }
        }
    }

    @Test fun mp4DecodesTheSelectedFramesAtTheRequestedRateWithLetterboxingAndEndHold() {
        append(Color.BLUE)
        append(Color.WHITE, 24, 48)
        append(Color.GREEN, 96, 64)
        append(Color.RED)
        val out = target("movie.MP4")
        val options = TimelapseExportOptions(scale = .5f, start = 1, end = 2)
        exportTimelapse(store, out, options, "")
        NIOUtils.readableChannel(out.path.toFile()).use { input ->
            val grab = FrameGrab.createFrameGrab(input)
            val meta = grab.videoTrack.meta
            assertEquals(14, meta.totalFrames)
            assertEquals(14 / 12.0, meta.totalDuration, .00001)
            repeat(14) { i ->
                val frame = grab.nativeFrame
                assertEquals(48 to 32, frame.croppedWidth to frame.croppedHeight)
                // JCodec exposes signed YUV. The white portrait starts with black side bars.
                val y = frame.getPlaneData(0)
                val edge = y[16 * 48 + 2] + 128
                val center = y[16 * 48 + 24] + 128
                if (i == 0) assertTrue(edge < 36 && center > 200)
                else assertTrue(edge in 112..180 && center in 112..180)
            }
        }
    }

    @Test fun videoWriterCompositesTransparentPixelsOverWhiteAndRejectsInconsistentSizes() {
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        val out = target("transparent.mp4")
        writeFrameSequence(out, intArrayOf(0), 12) { image }
        NIOUtils.readableChannel(out.path.toFile()).use { input ->
            val frame = FrameGrab.createFrameGrab(input).nativeFrame
            assertTrue(frame.getPlaneData(0).all { it + 128 > 200 })
        }
        val saved = target("transparent.mp4")
        val error = assertFailsWith<FileFailure> {
            writeFrameSequence(saved, intArrayOf(0, 1), 12) { i ->
                if (i == 0) image else BufferedImage(32, 16, BufferedImage.TYPE_INT_ARGB)
            }
        }
        assertEquals(FileError.CHANGED, error.issue)
        saved.checkCurrent()
        noPartials()
    }

    @Test fun invalidOptionsAndMismatchedExtensionsNeverStartAnExport() {
        val out = target("movie.mp4")
        val one = TimelapseExportOptions(end = 0)
        fun reject(options: TimelapseExportOptions, error: FileError = FileError.LIMIT) {
            assertEquals(error, assertFailsWith<FileFailure> { exportTimelapse(store, out, options, "") }.issue)
        }
        reject(one)
        append(Color.WHITE)
        reject(one.copy(start = -1))
        reject(one.copy(end = 1))
        reject(one.copy(fps = 61))
        reject(one.copy(durationSec = 1))
        reject(one.copy(scale = Float.NaN))
        reject(one.copy(format = TimelapseFormat.ZIP), FileError.EXTENSION)
        out.checkCurrent()
        noPartials()
    }

    @Test fun cancellationAndByteLimitsPreserveAnExistingDestinationForEveryFormat() {
        append(Color.WHITE)
        append(Color.BLUE)
        val image = BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB)
        for (format in TimelapseFormat.entries) {
            val file = File(dir, "existing." + format.name.lowercase()).apply { writeText("keep me") }
            val saved = FileVersion.observe(file)
            val options = TimelapseExportOptions(format, end = 1, holdEndFrames = false)
            lateinit var task: TimelineTask
            task = TimelineTask { done, total -> if (done == total) task.cancel() }
            val cancelled = assertFailsWith<FileFailure> { exportTimelapse(store, saved, options, "", task) }
            assertIs<TimelineCancelled>(cancelled.cause)
            saved.checkCurrent()
            val overBudget = assertFailsWith<FileFailure> {
                writeFrameSequence(saved, intArrayOf(0), 12, maxBytes = 16) { image }
            }
            assertEquals(FileError.LIMIT, overBudget.issue)
            assertEquals("keep me", file.readText())
            saved.checkCurrent()
            noPartials()
        }
    }

    @Test fun competingDestinationOrProjectChangesWinEvenAfterTheLastFrameHasRendered() {
        append(Color.WHITE)
        val project = File(dir, "source.revp").apply { writeText("source") }
        store.publish(FileVersion.observe(project))
        val options = TimelapseExportOptions(TimelapseFormat.ZIP, end = 0)
        val out = target("result.zip")
        fun reject(change: () -> Unit) {
            val expected = FileVersion.observe(out.path.toFile())
            val task = TimelineTask { done, total -> if (done == total) change() }
            val error = assertFailsWith<FileFailure> { exportTimelapse(store, expected, options, "", task) }
            assertEquals(FileError.CHANGED, error.issue)
            noPartials()
        }
        reject { out.path.toFile().writeText("another export") }
        reject { project.writeText("external edit") }
        assertEquals("another export", out.path.toFile().readText())
        val stale = assertFailsWith<FileFailure> { exportTimelapse(store, out, options, "") }
        assertEquals(FileError.CHANGED, stale.issue)
    }
}
