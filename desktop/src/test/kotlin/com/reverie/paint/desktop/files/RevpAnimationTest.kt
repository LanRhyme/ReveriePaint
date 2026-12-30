// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationPlaybackMode
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.FileImageInputStream
import kotlin.test.*

private const val RED = -65536
private const val GREEN = -16711936
private const val BLUE = -16776961

/** Frame rows are physical, including the hidden paper and the first Ink layer's mask. */
internal fun writeAndroidTimeline(
    file: File, width: Int = 2, start: Int = 1, end: Int = 6, damaged: String? = null,
) {
    val metadata = """
        {
          "version":1,"appName":"ReveriePaint","width":$width,"height":1,"colorDepth":8,"colorMode":"RGB",
          "selectedLayerIndex":1,"activeLayerIndex":1,"layerCount":5,
          "layers":[
            {"index":0,"name":"Paper","nodeType":0,"depth":0,"background":true,"visible":false},
            {"index":1,"name":"Ink","nodeType":0,"depth":0,"animated":true,"keyframes":[0,3,5],"onionskin":true},
            {"index":2,"name":"Alpha","nodeType":10,"depth":1},
            {"index":3,"name":"Ink","nodeType":0,"depth":0,"animated":true,"keyframes":[2,4]},
            {"index":4,"name":"Hidden","nodeType":0,"depth":0,"animated":true,"keyframes":[8],"visible":false}
          ],
          "animation":{
            "framerate":60,"playbackStart":$start,"playbackEnd":$end,"currentTime":3,
            "keyframeTags":[{"layer":1,"time":3,"tag":2}],"lastFrameHolds":{"1":2}
          }
        }
    """
    val xml = """
        <layers>
          <paintlayer name="Paper" filename="layer_000.png" background="1" visible="0" locked="1" alpha_locked="1"/>
          <paintlayer name="Ink" filename="layer_001.png">
            <transparencymask name="Alpha" filename="layer_002.png"/>
          </paintlayer>
          <paintlayer name="Ink" filename="layer_003.png"/>
          <paintlayer name="Hidden" filename="layer_004.png" visible="0"/>
        </layers>
    """
    ZipOutputStream(file.outputStream()).use { zip ->
        fun entry(path: String, write: () -> Unit) {
            zip.putNextEntry(ZipEntry(path))
            if (path == damaged) zip.write(byteArrayOf(1, 2, 3)) else write()
            zip.closeEntry()
        }
        fun image(path: String, color: Int, last: Int = color, size: Int = width) = entry(path) {
            val bitmap = BufferedImage(size, 1, BufferedImage.TYPE_INT_ARGB)
            for (i in 0 until size) bitmap.setRGB(i, 0, if (i == size - 1) last else color)
            check(ImageIO.write(bitmap, "png", zip))
        }
        entry("meta.json") { zip.write(metadata.encodeToByteArray()) }
        entry("layers.xml") { zip.write(xml.encodeToByteArray()) }
        image("layer_000.png", -1)
        image("layer_001.png", GREEN)
        image("layer_002.png", -1, -16777216)
        image("layer_003.png", 0, BLUE)
        image("layer_004.png", -1)
        image("frame_001_00000.png", RED)
        image("frame_001_00003.png", GREEN)
        image("frame_001_00005.png", 0, size = 1)
        image("frame_003_00002.png", 0, BLUE)
        image("frame_003_00004.png", 0, size = 1)
        image("frame_004_00008.png", -1)
        image("preview.png", GREEN, BLUE)
    }
}

class RevpAnimationTest {
    private val root = Files.createTempDirectory("时间轴-").toFile()
    private val file = File(root, "动作.revp")
    private val out = File(root, "帧.zip")
    private val forward = listOf(RED to 0, RED to BLUE, GREEN to BLUE, GREEN to 0, 0 to 0, 0 to 0)

    @AfterTest
    fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun open() = assertIs<TimelineSource>(openForDisplay(FileVersion.observe(file)))

    @Test fun previewUsesTheKeysNotTheSavedPoseAndDoesNotTouchHistory() {
        writeAndroidTimeline(file)
        val bytes = file.readBytes()
        assertTrue(Core.newDocument(32, 28))
        assertTrue(Core.addLayer("active"))
        assertTrue(Core.setSelection(1, 2, 8, 6))
        val before = Core.info()
        checkGalleryDocument(file)
        val card = assertNotNull(readRecentPreview(file))
        assertEquals(2, card.width)
        assertEquals(GREEN, assertNotNull(card.image).toPixelMap()[0, 0].toArgb())
        val preview = open().preview
        assertEquals(3, preview.timeline.current)
        assertEquals(60, preview.timeline.fps)
        assertEquals(2, preview.timeline.tracks[0].frames[1].tag)
        assertSame(preview.frames[4], preview.frames[5])
        assertEquals(forward, preview.frames.map {
            val pixels = it.toPixelMap()
            pixels[0, 0].toArgb() to pixels[1, 0].toArgb()
        })
        assertFailsWith<FileFailure> { DocumentFiles.open(file) }
        assertFailsWith<FileFailure> { DocumentFiles.save(file) }
        assertContentEquals(bytes, file.readBytes())
        assertEquals(before, Core.info())
        assertTrue(Core.undo())
        assertTrue(Core.redo())
    }

    @Test fun pngSequenceRendersAtSourceResolutionWithAlphaWithoutRepeatedEndpoints() {
        writeAndroidTimeline(file, width = 1536)
        val source = open()
        assertEquals(960, source.preview.frames.first().width)
        exportTimeline(source, out, FileVersion.observe(out), AnimationPlaybackMode.PING_PONG, 60)
        ZipFile(out).use { zip ->
            val result = zip.entries().asSequence().mapIndexed { i, entry ->
                assertEquals((i + 1).toString().padStart(4, '0') + ".png", entry.name)
                val bitmap = zip.getInputStream(entry).use { ImageIO.read(it) }
                assertEquals(1536, bitmap.width)
                bitmap.getRGB(0, 0) to bitmap.getRGB(1535, 0)
            }.toList()
            assertEquals(forward + forward.dropLast(1).drop(1).reversed(), result)
        }
    }

    @Test fun gifKeepsDurationAndSamplesAtMostThirtyFramesPerSecond() {
        writeAndroidTimeline(file)
        val gif = File(root, "one.GIF")
        exportTimeline(open(), gif, null, AnimationPlaybackMode.ONCE, 60)
        FileImageInputStream(gif).use { stream ->
            val reader = ImageIO.getImageReaders(stream).next()
            try {
                reader.input = stream
                assertEquals(3, reader.getNumImages(true))
                var ticks = 0
                repeat(3) { i ->
                    val meta = reader.getImageMetadata(i)
                    val tree = meta.getAsTree(meta.nativeMetadataFormatName) as IIOMetadataNode
                    val control = tree.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
                    ticks += control.getAttribute("delayTime").toInt()
                    assertEquals(0, tree.getElementsByTagName("ApplicationExtension").length)
                    assertEquals(listOf(RED, GREEN, -1)[i], reader.read(i).getRGB(0, 0))
                }
                assertEquals(10, ticks)
            } finally {
                reader.dispose()
            }
        }
    }

    @Test fun corruptSnapshotOrUnusedFramePreventsOpenWithoutReplacingTheActiveCanvas() {
        assertTrue(Core.newDocument(16, 16))
        val before = Core.info()
        for (path in listOf("layer_001.png", "frame_001_00000.png", "frame_004_00008.png")) {
            writeAndroidTimeline(file, damaged = path)
            assertFailsWith<FileFailure> { open() }
            assertFailsWith<FileFailure> { checkGalleryDocument(file) }
            assertEquals(before, Core.info())
        }
        writeAndroidTimeline(file)
        assertEquals(6, open().preview.frames.size)
    }

    @Test fun cancelledDecodeAndExportReleaseTheRendererAndLeaveNoPartialFiles() {
        writeAndroidTimeline(file)
        val source = open()
        out.writeText("previous")
        fun task(): TimelineTask {
            lateinit var next: TimelineTask
            next = TimelineTask { done, _ -> if (done == 2) next.cancel() }
            return next
        }
        val load = assertFailsWith<FileFailure> { openForDisplay(source.version, task()) }
        assertIs<TimelineCancelled>(load.cause)
        val save = assertFailsWith<FileFailure> {
            exportTimeline(source, out, null, AnimationPlaybackMode.LOOP, 12, task())
        }
        assertIs<TimelineCancelled>(save.cause)
        assertEquals("previous", out.readText())
        assertEquals(setOf(file, out), root.listFiles()!!.toSet())
        exportTimeline(open(), out, null, AnimationPlaybackMode.ONCE, 12)
        ZipFile(out).use { assertEquals(6, it.size()) }
    }

    @Test fun concurrentSourceAndDestinationEditsAlwaysWin() {
        writeAndroidTimeline(file)
        val source = open()
        val expected = FileVersion.observe(out)
        out.writeText("latest")
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            exportTimeline(source, out, expected, AnimationPlaybackMode.LOOP, 12)
        }.issue)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            exportTimeline(source, file, source.version, AnimationPlaybackMode.LOOP, 12)
        }.issue)
        file.appendText("changed")
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            exportTimeline(source, out, null, AnimationPlaybackMode.LOOP, 12)
        }.issue)
        assertEquals("latest", out.readText())
    }
}
