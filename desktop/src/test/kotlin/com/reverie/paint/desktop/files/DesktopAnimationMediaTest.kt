// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode
import org.jcodec.api.FrameGrab
import org.jcodec.common.io.NIOUtils
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.ImageInfo
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import kotlin.test.*

class DesktopAnimationMediaTest {
    private val root = Files.createTempDirectory("desktop-movies-").toFile()
    private val source = File(root, "source.revp")
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun slideShow(width: Int = 17, height: Int = 7) {
        val count = width * height
        val frames = arrayOf(
            IntArray(count) { red },
            IntArray(count) { if (it % 2 == 0) 0 else 0x8033cc55.toInt() },
            IntArray(count) { if (it % 2 == 0) 0x010000ff else blue },
        )
        val layers = frames.indices.map { LayerInfo(0, "Slide $it", true, 255) }
        assertTrue(Core.replaceDocument(width, height, layers, frames, 0))
    }

    private fun androidSource(): TimelineSource {
        writeAndroidTimeline(source)
        return assertIs<TimelineSource>(openForDisplay(FileVersion.observe(source)))
    }

    private fun File.inspectWebp(check: (Codec) -> Unit) {
        Data.makeFromBytes(readBytes()).use { data -> Codec.makeFromData(data).use(check) }
    }

    private fun Codec.pixels(index: Int): IntArray {
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        Bitmap().use { bitmap ->
            assertTrue(bitmap.allocPixels(info))
            readPixels(bitmap, index)
            val raw = assertNotNull(bitmap.readPixels(info, width * 4, 0, 0))
            val pixels = IntArray(width * height)
            ByteBuffer.wrap(raw).order(LITTLE_ENDIAN).asIntBuffer().get(pixels)
            return pixels
        }
    }

    private fun File.inspectMp4(count: Int, rate: Int, check: (FrameGrab) -> Unit) {
        NIOUtils.readableChannel(this).use { input ->
            val reader = FrameGrab.createFrameGrab(input)
            assertEquals(count, reader.videoTrack.meta.totalFrames)
            assertEquals(count.toDouble() / rate, reader.videoTrack.meta.totalDuration, .00001)
            check(reader)
        }
    }

    @Test fun standaloneWebpFramesRequireExactDimensionsAndDoNotUseOrChangeAnyLoadedDocument() {
        Core.closeDocument()
        val pixels = intArrayOf(0xff123456.toInt(), 0x01020304, 0x00336699, 0x80809900.toInt(), 0, -1)
        val original = pixels.copyOf()
        for ((width, height) in listOf(0 to 0, 2 to -3, 1 to 5, 2 to 4, Int.MAX_VALUE to 2)) {
            assertNull(Core.encodeWebpFrame(pixels, width, height))
        }
        val encoded = assertNotNull(Core.encodeWebpFrame(pixels, 3, 2))
        Data.makeFromBytes(encoded).use { data ->
            Codec.makeFromData(data).use { codec ->
                assertEquals(3, codec.width)
                assertEquals(2, codec.height)
                assertContentEquals(original, codec.pixels(0))
            }
        }
        slideShow()
        val state = Core.info()
        assertContentEquals(encoded, Core.encodeWebpFrame(pixels, 3, 2))
        assertContentEquals(original, pixels)
        assertEquals(state.revision, Core.info().revision)
        assertEquals(state.layers.map { it.id }, Core.info().layers.map { it.id })
    }

    @Test fun flipbookWebpReplacesTransparentRegionsAndRetainsStraightArgbAndTiming() {
        slideShow()
        val before = Core.info()
        val out = File(root, "slides.WeBP")
        val order = listOf(0, 1, 2, 1, 0, 1)
        exportAnimation(out, order, -1, 24, false)
        val bytes = out.readBytes()
        assertEquals("WEBPVP8X", bytes.decodeToString(8, 16))
        assertEquals(bytes.size - 8, ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN).getInt(4))
        assertEquals(0x12, bytes[20].toInt())
        out.inspectWebp { codec ->
            assertEquals(17 to 7, codec.width to codec.height)
            assertEquals(order.size, codec.frameCount)
            assertEquals(0, codec.repetitionCount)
            assertEquals(listOf(42, 41, 42, 42, 41, 42), codec.framesInfo.map { it.duration })
            for ((i, layer) in order.withIndex()) {
                val projection = IntArray(17 * 7)
                assertTrue(Core.renderAnimationFrame(layer, -1, projection, 17, 7))
                assertContentEquals(projection, codec.pixels(i), "slide $i")
            }
        }
        assertEquals(before, Core.info())
    }

    @Test fun opaqueWebpSignalsNoAlphaEvenWhenAFrameHasTransparentInkAboveAPinnedLayer() {
        slideShow()
        val out = File(root, "opaque.webp")
        exportAnimation(out, listOf(1, 2), 0, 12, true)
        assertEquals(2, out.readBytes()[20].toInt())
        out.inspectWebp { codec ->
            assertEquals(2, codec.frameCount)
            assertEquals(-1, codec.repetitionCount)
            assertEquals(red, codec.pixels(0)[0])
            assertTrue(codec.pixels(1).all { it ushr 24 == 255 })
        }
    }

    @Test fun flipbookMp4RepeatsTheCompleteShortSequenceAndCompositesOnWhite() {
        slideShow(35, 27)
        val before = Core.info()
        val out = File(root, "slides.mp4")
        val progress = mutableListOf<Pair<Int, Int>>()
        val task = TimelineTask { done, count -> progress += done to count }
        exportAnimation(out, listOf(0, 1, 2), -1, 5, true, task = task)
        assertEquals((0..6).map { it to 6 }, progress)
        out.inspectMp4(6, 5) { reader ->
            repeat(6) { i ->
                val frame = reader.nativeFrame
                assertEquals(32 to 16, frame.croppedWidth to frame.croppedHeight)
                val y = frame.getPlaneData(0).map { it + 128 }.average()
                if (i % 3 == 0) assertTrue(y < 115, "red frame $i")
                else assertTrue(y > 115, "white matte $i")
            }
        }
        assertEquals(before, Core.info())
    }

    @Test fun multitrackPreviewEmitsAFullRatePingPongWebpAndAMinimumLengthMp4() {
        assertTrue(Core.newDocument(12, 16))
        val before = Core.info()
        val preview = androidSource()
        val original = source.readBytes()
        val image = File(root, "bounce.webp")
        val movie = File(root, "bounce.MP4")
        exportTimeline(preview, image, null, AnimationPlaybackMode.PING_PONG, 60)
        val forward = listOf(red to 0, red to blue, green to blue, green to 0, 0 to 0, 0 to 0)
        val expected = forward + forward.drop(1).dropLast(1).asReversed()
        image.inspectWebp { codec ->
            assertEquals(2 to 1, codec.width to codec.height)
            assertEquals(10, codec.frameCount)
            assertEquals(-1, codec.repetitionCount)
            assertEquals(167, codec.framesInfo.sumOf { it.duration })
            assertEquals(expected, expected.indices.map { codec.pixels(it).let { pixels -> pixels[0] to pixels[1] } })
        }
        exportTimeline(preview, movie, null, AnimationPlaybackMode.PING_PONG, 12)
        movie.inspectMp4(20, 12) { reader ->
            val first = reader.nativeFrame
            assertEquals(16 to 16, first.croppedWidth to first.croppedHeight)
            assertTrue(first.getPlaneData(0)[0] + 128 < 120)
            assertTrue(first.getPlaneData(0)[15] + 128 > 200)
        }
        assertContentEquals(original, source.readBytes())
        assertEquals(before, Core.info())
    }

    @Test fun editableProjectCyclesAppearInBothFormatsWithoutSeekingOrChangingHistory() {
        val preview = androidSource()
        assertIs<OpenedDocument>(openForDisplay(preview.version, editCopy = preview))
        assertTrue(Core.setTimelineCycles(Core.info().revision, listOf(AnimationCycle(1, 2, 2))))
        val project = previewProjectTimeline(TimelineTask())
        val timeline = assertNotNull(Core.timeline())
        val before = Core.info()
        val order = listOf(1, 2, 1, 2, 3, 4, 5, 6)
        assertEquals(order, timeline.playbackTimes().toList())
        val image = File(root, "current.webp")
        val movie = File(root, "current.mp4")
        exportProjectTimeline(project, FileVersion.observe(image), AnimationPlaybackMode.ONCE, 8, TimelineTask())
        image.inspectWebp { codec ->
            assertEquals(order.size, codec.frameCount)
            assertEquals(1000, codec.framesInfo.sumOf { it.duration })
            for ((i, time) in order.withIndex()) {
                val pixels = IntArray(2)
                assertTrue(Core.renderTimelineAt(time, pixels, 2, 1))
                assertContentEquals(pixels, codec.pixels(i))
            }
        }
        exportProjectTimeline(project, FileVersion.observe(movie), AnimationPlaybackMode.LOOP, 8, TimelineTask())
        movie.inspectMp4(8, 8) { assertEquals(16, it.nativeFrame.croppedWidth) }
        assertEquals(timeline, Core.timeline())
        assertEquals(before, Core.info())
    }

    @Test fun cancelledOrReplacedMovieExportsDoNotPublishAnIncompleteFile() {
        slideShow()
        for (ext in listOf("webp", "mp4")) {
            val out = File(root, "cancel.$ext").apply { writeText("original") }
            val saved = FileVersion.observe(out)
            lateinit var cancel: TimelineTask
            cancel = TimelineTask { done, _ -> if (done == 2) cancel.cancel() }
            val cancelled = assertFailsWith<FileFailure> {
                exportAnimation(out, listOf(0, 1, 2), -1, 12, false, saved, cancel)
            }
            assertIs<TimelineCancelled>(cancelled.cause)
            saved.checkCurrent()
            val race = TimelineTask { done, total -> if (done == total) out.writeText("newer target") }
            val stale = assertFailsWith<FileFailure> {
                exportAnimation(out, listOf(0, 1, 2), -1, 12, false, saved, race)
            }
            assertEquals(FileError.CHANGED, stale.issue)
            assertEquals("newer target", out.readText())
            assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".reverie-") })
        }
    }

    @Test fun frameWorkAndEncodedByteLimitsAreCheckedBeforePublication() {
        fun tooLarge(ext: String, width: Int, height: Int, count: Int, fps: Int) {
            val out = File(root, "large.$ext")
            val error = assertFailsWith<FileFailure> {
                encodeFrames(out, null, width, height, IntArray(count), fps, false) { _, _, _, _ ->
                    error("projection must not start")
                }
            }
            assertEquals(FileError.LIMIT, error.issue)
            assertFalse(out.exists())
        }
        tooLarge("webp", 3840, 3840, 73, 24)
        tooLarge("mp4", 3840, 2160, 1, 240)
        val file = File(root, "budget.webp")
        val image = BufferedImage(17, 17, BufferedImage.TYPE_INT_ARGB)
        val issue = assertFailsWith<FileFailure> {
            writeFrameSequence(FileVersion.observe(file), intArrayOf(2), 12, maxBytes = 68) { image }
        }
        assertEquals(FileError.LIMIT, issue.issue)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }
}
