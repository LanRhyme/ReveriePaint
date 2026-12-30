// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.LayerSource
import com.reverie.paint.document.RasterDocument
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterLayer
import com.reverie.paint.document.RasterProject
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.document.RevpPatternBudget
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.LayerPose
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class AnimationTransferTest {
    private val directory = createTempDirectory("animation-transfer").toFile()
    private val archive = directory.resolve("Drawing.revp")

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    @Test fun motionOnStaticInkCanBeVerifiedOverwrittenReopenedAndRecoveredWithoutRasterKeys() {
        val red = 0xffff0000.toInt()
        assertTrue(Core.replaceDocument(
            4, 1, listOf(LayerInfo(0, "Ink", true, 255)), arrayOf(intArrayOf(red, 0, 0, 0)), 0,
        ))
        val info = Core.info()
        val origin = LayerPose(0, px = .5f, py = .5f)
        val slide = listOf(origin, origin.copy(frame = 3, tx = 3f))
        assertTrue(Core.setTimelineMotion(info.revision, info.layers.single().id, slide))
        assertTrue(Core.seekTimeline(2))
        val timeline = assertNotNull(Core.timeline())
        assertTrue(timeline.tracks.isEmpty())
        assertEquals(slide, timeline.motion[0])
        val original = DocumentFiles.saveProject(archive, null)
        checkGalleryDocument(archive)
        val saved = DocumentFiles.saveProject(archive, original)
        RecoveryStore(directory.resolve("autosave")).use { store ->
            store.checkpoint()
            assertTrue(Core.newDocument(8, 8))
            assertTrue(Core.addLayer("Keep"))
            val before = Core.info()
            lateinit var cancel: TimelineTask
            cancel = TimelineTask { done, total -> if (done == total) cancel.cancel() }
            assertIs<TimelineCancelled>(assertFailsWith<FileFailure> { openForDisplay(saved, cancel) }.cause)
            assertEquals(before, Core.info())
            assertTrue(Core.undo())
            for (version in listOf(saved, store.snapshots().single())) {
                Core.closeDocument()
                val progress = mutableListOf<Pair<Int, Int>>()
                val task = TimelineTask { done, total -> progress += done to total }
                assertIs<OpenedDocument>(openForDisplay(version, task, recovery = version != saved))
                assertEquals(listOf(0 to 1, 1 to 1), progress)
                assertEquals(timeline, Core.timeline())
            }
        }
        val preview = previewProjectTimeline(TimelineTask())
        assertEquals(4, preview.preview.frames.size)
        val frames = directory.resolve("frames.zip")
        exportProjectTimeline(preview, FileVersion.observe(frames), AnimationPlaybackMode.ONCE, 12, TimelineTask())
        ZipFile(frames).use { zip ->
            assertEquals(4, zip.size())
            zip.entries().asSequence().forEachIndexed { i, entry ->
                val image = zip.getInputStream(entry).use { ImageIO.read(it) }
                assertContentEquals(IntArray(4).apply { this[i] = red }, image.getRGB(0, 0, 4, 1, null, 0, 4))
            }
        }
        assertEquals(timeline, Core.timeline())
    }

    @Test fun androidRgbTilesCanPlayButMustFitAsDesktopPngBeforeEditingACopy() {
        // Pass the decoded manifest directly. Only the tiny layer and key images need ZIP entries.
        val size = 1720
        val tile = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val random = Random(3170)
        val pixels = (tile.raster.dataBuffer as DataBufferInt).data
        for (i in pixels.indices) pixels[i] = random.nextInt() or 0xff000000.toInt()
        val png = ByteArrayOutputStream().apply { writePng(this, tile) }.toByteArray()
        val budget = RevpPatternBudget()
        repeat(2) { assertTrue(budget.tryAdd(png.size)) }
        ZipOutputStream(archive.outputStream()).use { zip ->
            fun entry(path: String, colors: IntArray) {
                zip.putNextEntry(ZipEntry(path))
                writePng(zip, patternBitmap(2, 1, colors))
                zip.closeEntry()
            }
            entry("layer_000.png", intArrayOf(-1, -1))
            entry("layer_001.png", IntArray(2))
            entry("frame_001_00000.png", IntArray(2))
            entry("layer_002.png", pixels.copyOf(2))
            entry("layer_003.png", pixels.copyOf(2))
        }
        val ink = RasterLayer("Ink", true, 255)
        val node = LayerNode(LayerKind.Pattern, argument = (size shl 16) or size)
        val track = RasterTrack(0, listOf(RasterKeyframe(0, "frame_001_00000.png")))
        val timeline = RasterTimeline(12, 0, 0, 0, listOf(track))
        fun project(count: Int) = RasterProject(
            RasterDocument(2, 1, listOf(ink) + List(count) { ink.copy(name = "Tile $it", node = node) }, 0),
            listOf(LayerSource("layer_001.png")) + List(count) {
                LayerSource(RasterFormat.REVP.layerPath(it + 2), patternPng = png)
            },
            editable = false, syntheticPaper = true,
        )
        assertTrue(Core.newDocument(8, 8))
        assertTrue(Core.addLayer("Keep"))
        val before = Core.info()
        ZipFile(archive).use { zip ->
            val oversized = project(2)
            assertEquals(1, prepareTimeline(zip, oversized, timeline, TimelineTask()).frames.size)
            val failure = assertFailsWith<FileFailure> {
                installAnimation(zip, oversized, timeline, TimelineTask()) { fail("must not install") }
            }
            assertEquals(FileError.ANIMATION_PATTERN, failure.issue)
            assertEquals(before, Core.info())
            assertTrue(Core.undo())
            assertFalse(installAnimation(zip, project(1), timeline, TimelineTask()) {}.writable)
            assertContentEquals(pixels, Core.fillLayerPattern(1))
        }
    }
}
