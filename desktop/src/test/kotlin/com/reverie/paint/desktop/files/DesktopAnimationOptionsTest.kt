// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationGifPalette
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.CameraKey
import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.FileImageInputStream
import kotlin.test.*

class DesktopAnimationOptionsTest {
    private val root = Files.createTempDirectory("export settings ").toFile()
    private val output = root.resolve("frames.zip")
    private val gif = root.resolve("彩色.GIF")
    private val once = AnimationPlaybackMode.ONCE
    private val pingPong = AnimationPlaybackMode.PING_PONG
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun frames(): List<BufferedImage> = ZipFile(output).use { zip ->
        zip.entries().asSequence().map { entry -> zip.getInputStream(entry).use { ImageIO.read(it) } }.toList()
    }

    @Test fun scaleAndSliceForwardLayersBeforeMirroringAndOmitThePinnedBackdrop() {
        val colors = listOf(-1, red, 0, green, blue)
        val pixels = Array(colors.size) { i -> IntArray(32) { colors[i] } }
        val layers = colors.indices.map { LayerInfo(0, "Layer $it", true, 255) }
        assertTrue(Core.replaceDocument(8, 4, layers, pixels, 1))
        val before = Core.info()
        val options = AnimationExportOptions(scale = .5f, range = 1..3, transparentBg = true)
        fun save(settings: AnimationExportOptions) = exportAnimation(
            output, listOf(1, 2, 3, 4), 0, 12, pingPong, FileVersion.observe(output), TimelineTask(), settings,
        )
        save(options)
        val pack = frames()
        assertEquals(listOf(0, green, blue, green), pack.map { it.getRGB(0, 0) })
        assertTrue(pack.all { it.width == 4 && it.height == 2 })
        val target = FileVersion.observe(output)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { save(options.copy(range = 3..4)) }.issue)
        target.checkCurrent()
        save(options.copy(backgroundColor = 0x123456))
        assertEquals(0xff123456.toInt(), frames().first().getRGB(2, 1))
        assertEquals(before, Core.info())
    }

    @Test fun archiveRangeCanIncludeKeysOnEitherSideOfItsSavedPlaybackInterval() {
        val project = root.resolve("short.revp")
        writeAndroidTimeline(project, start = 2, end = 3)
        assertTrue(Core.newDocument(4, 4))
        val before = Core.info()
        val source = assertIs<TimelineSource>(openForDisplay(FileVersion.observe(project)))
        val options = AnimationExportOptions(range = 0..5, backgroundColor = -1)
        exportTimeline(source, output, null, pingPong, 12, options = options)
        assertEquals(
            listOf(red, red, red, green, green, -1, green, green, red, red),
            frames().map { it.getRGB(0, 0) },
        )
        assertEquals(before, Core.info())
        source.version.checkCurrent()
    }

    @Test fun customProjectRangeReexpandsDrawingCyclesAndChargesThemBeforeRendering() {
        val project = root.resolve("custom.revp")
        writeAndroidTimeline(project)
        val source = assertIs<TimelineSource>(openForDisplay(FileVersion.observe(project)))
        assertIs<OpenedDocument>(openForDisplay(source.version, editCopy = source))
        assertTrue(Core.setTimelineCycles(Core.info().revision, listOf(AnimationCycle(3, 4, 2))))
        val snapshot = previewProjectTimeline(TimelineTask())
        val before = Core.info()
        fun save(range: IntRange) = exportProjectTimeline(
            snapshot, FileVersion.observe(output), once, 12, TimelineTask(),
            options = AnimationExportOptions(range = range),
        )
        save(3..8)
        assertEquals(listOf(green, green, green, green, 0, 0, 0, 0), frames().map { it.getRGB(0, 0) })
        val version = FileVersion.observe(output)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { save(0..9999) }.issue)
        version.checkCurrent()
        assertEquals(snapshot.preview.timeline, Core.timeline())
        assertEquals(before, Core.info())
    }

    @Test fun fillsAfterCameraMovementWithoutChangingTheHeldSource() {
        val ink = 0x7f75b9dd
        val color = 0xff912345.toInt()
        val options = AnimationExportOptions(backgroundColor = color)
        encodeFrames(
            output, null, 8, 4, intArrayOf(0, 1, 2), 12, false,
            cameraAt = { if (it == 1) CameraKey(it, tx = 2f) else null }, options = options,
        ) { index, argb, _, _ ->
            if (index == 0) argb.fill(ink)
            else assertTrue(argb.all { it == ink })
        }
        val tint = AnimationExportModel.compositeOverBackground(ink, color)
        assertEquals(listOf(tint, color, tint), frames().map { it.getRGB(7, 1) })
    }

    @Test fun transparentDitheredGifKeepsItsLocalPaletteLoopCountAndDisposal() {
        val w = 96
        val h = 39
        val pixels = IntArray(w * h) { i ->
            val alpha = when (i % 5) { 0 -> 0; 1 -> 127; 2 -> 128; else -> 255 }
            (alpha shl 24) or ((i * 0x470991) and 0xffffff)
        }
        val expected = assertNotNull(AnimationGifPalette.quantize(pixels, w, h, true, true))
        val options = AnimationExportOptions(transparentBg = true, gifDither = true, gifRepeatCount = 513)
        encodeFrames(gif, null, w, h, intArrayOf(0, 1), 10, false, options = options) { time, argb, _, _ ->
            if (time == 0) argb.fill(red) else pixels.copyInto(argb)
        }
        FileImageInputStream(gif).use { stream ->
            val reader = ImageIO.getImageReaders(stream).next()
            try {
                reader.input = stream
                repeat(2) { index ->
                    val meta = reader.getImageMetadata(index)
                    val tree = meta.getAsTree(meta.nativeMetadataFormatName) as IIOMetadataNode
                    val control = tree.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
                    assertEquals("restoreToBackgroundColor", control.getAttribute("disposalMethod"))
                    assertEquals("TRUE", control.getAttribute("transparentColorFlag"))
                    assertEquals("0", control.getAttribute("transparentColorIndex"))
                    val apps = tree.getElementsByTagName("ApplicationExtension")
                    if (index == 0) {
                        val extension = apps.item(0) as IIOMetadataNode
                        assertContentEquals(byteArrayOf(1, 1, 2), extension.userObject as ByteArray)
                    } else assertEquals(0, apps.length)
                }
                val image = reader.read(1)
                for (i in pixels.indices) {
                    val index = expected.indices[i].toInt() and 255
                    val color = image.getRGB(i % w, i / w)
                    if (index == 0) assertEquals(0, color ushr 24)
                    else for (channel in 0..2) {
                        val component = color ushr (16 - 8 * channel) and 255
                        assertEquals(expected.palette[3 * index + channel].toInt() and 255, component)
                    }
                }
            } finally {
                reader.dispose()
            }
        }
        val decoded = mutableListOf<IntArray>()
        decodeTimelineMedia(listOf(FileVersion.observe(gif)), w, h, 10, 3, TimelineTask()) { decoded += it.copyOf() }
        assertEquals(2, decoded.size)
        assertEquals(255, decoded.first().first() ushr 24)
        assertEquals(0, decoded.last().first() ushr 24)
        assertEquals(0, decoded.last()[1] ushr 24)
        assertEquals(255, decoded.last()[2] ushr 24)
    }

    @Test fun cancellationDuringPaletteTrainingOrInvalidSettingsKeepTheDestination() {
        gif.writeText("previous")
        val version = FileVersion.observe(gif)
        var polls = 0
        fun save(settings: AnimationExportOptions) = encodeFrames(
            gif, version, 256, 256, intArrayOf(0), 12, true, options = settings,
            checkActive = { if (++polls == 3) throw TimelineCancelled() },
        ) { _, argb, _, _ -> argb.fill(red) }
        val options = AnimationExportOptions(gifDither = true)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { save(options.copy(scale = Float.NaN)) }.issue)
        assertIs<TimelineCancelled>(assertFailsWith<FileFailure> { save(options) }.cause)
        version.checkCurrent()
        assertEquals("previous", gif.readText())
        assertEquals(listOf(gif), root.listFiles()!!.toList())
    }

    @Test fun lossyWebpCarriesOnlyAlphaAndImageChunksIntoAnimationFrames() {
        // The 3 x 2 opaque VP8 fixture is shared with BrushWebpTest.
        val opaque = Base64.getDecoder().decode("UklGRiYAAABXRUJQVlA4IBoAAAAwAQCdASoDAAIAAIAIJaQAA3AA/v+rUIAAAA==")
        val alpha = ByteBuffer.allocate(opaque.size + 34).order(LITTLE_ENDIAN)
        alpha.put("RIFF".encodeToByteArray()).putInt(alpha.capacity() - 8).put("WEBPVP8X".encodeToByteArray())
        alpha.putInt(10).putInt(0x10).put(byteArrayOf(2, 0, 0, 1, 0, 0))
        alpha.put("ALPH".encodeToByteArray()).putInt(7).put(byteArrayOf(0, 0, 1, 127, -128, -2, -1, 0))
        alpha.put(opaque, 12, opaque.size - 12)
        assertEquals(12 to false, webpFramePayload(opaque, 3, 2, false))
        assertEquals(30 to true, webpFramePayload(alpha.array(), 3, 2, false))
        for (bad in listOf(alpha.array().copyOf(32), alpha.array() + 0, alpha.array().also { it[20] = 2 })) {
            assertEquals(FileError.WRITE, assertFailsWith<FileFailure> { webpFramePayload(bad, 3, 2, false) }.issue)
        }
        assertFailsWith<FileFailure> { webpFramePayload(opaque, 2, 3, false) }
        assertFailsWith<FileFailure> { webpFramePayload(opaque, 3, 2, true) }
    }
}
