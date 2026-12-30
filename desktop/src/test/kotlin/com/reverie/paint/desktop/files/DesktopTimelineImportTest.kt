// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.CameraKey
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopTimelineImportTest {
    private val root = Files.createTempDirectory("timeline-import").toFile()
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()
    private val first = png("09", red)
    private val second = png("01", blue)
    private val layer get() = Core.info().layers[Core.info().active]
    private val revision get() = Core.info().revision
    private val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(3, tag = 2)), 3, onion = true)
    private val source = RasterTimeline(
        20, 0, 5, 2, listOf(track), cycles = listOf(AnimationCycle(2, 4, 2)), camera = listOf(CameraKey(1)),
    )

    private fun png(name: String, color: Int): FileVersion {
        val file = root.resolve("$name.png")
        val image = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, color) }
        assertTrue(ImageIO.write(image, "png", file))
        return FileVersion.observe(file)
    }

    private fun load(
        input: RasterTimeline = source, active: Int = 0, layers: Int = 1,
    ) = assertTrue(Core.replaceTimeline(
        4, 3, List(layers) { LayerInfo(0, "Ink $it", true, 255) }, Array(layers) { IntArray(12) { green } },
        active, arrayOfNulls(layers), emptyList(), emptyArray(), input, read = { IntArray(12) { green } },
    ))

    private fun transfer(vararg files: FileVersion, task: TimelineTask = TimelineTask()): Int {
        val t = Core.timeline()
        return importTimelineFrames(files.toList(), revision, layer.id, t?.current ?: 0, t?.fps ?: 12, 4, 3, task)
    }

    private fun key(time: Int) = IntArray(12).also { assertTrue(Core.readTimelineKey(Core.info().active, time, it)) }

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    @Test fun createsTheFirstTrackInSelectionOrderAndReopensTheSameKeysAfterOneUndoAndRedo() {
        assertTrue(Core.newDocument(4, 3, 0))
        assertEquals(2, transfer(first, second))
        assertEquals(12, Core.timeline()?.fps)
        assertEquals(1, Core.timeline()?.last)
        assertEquals(red, key(0)[0])
        assertEquals(blue, key(1)[0])
        assertTrue(key(1).drop(1).all { it == 0 })
        assertTrue(Core.undo())
        assertNull(Core.timeline())
        assertFalse(Core.info().canUndo)
        assertTrue(Core.redo())
        val file = root.resolve("keys.revp")
        val saved = DocumentFiles.saveProject(file, null)
        Core.closeDocument()
        assertTrue(assertIs<OpenedDocument>(openForDisplay(saved)).writable)
        assertEquals(red, key(0)[0])
        assertEquals(blue, key(1)[0])
    }

    @Test fun insertionOnAHoldAndReplacementOfAnExistingDrawingRetainTagsTimingAndSettings() {
        load()
        assertEquals(2, transfer(first, second))
        val changed = assertNotNull(Core.timeline())
        assertEquals(source.copy(tracks = listOf(track.copy(frames = listOf(
            RasterKeyframe(0), RasterKeyframe(2), RasterKeyframe(3, tag = 2),
        )))), changed)
        assertEquals(green, key(0)[0])
        assertEquals(red, key(2)[0])
        assertEquals(blue, key(3)[0])
        assertTrue(Core.undo())
        assertEquals(source, Core.timeline())
        assertEquals(green, key(3)[0])
        assertTrue(Core.redo())
        assertEquals(blue, key(3)[0])
    }

    @Test fun convertingAStaticLayerLaterInTheSceneKeepsItsOriginalLeadIn() {
        load(active = 1, layers = 2)
        assertEquals(2, transfer(first, second))
        val channels = assertNotNull(Core.timeline()).tracks
        assertEquals(track, channels[0])
        assertEquals(listOf(0, 2, 3), channels[1].frames.map { it.time })
        assertTrue(key(0).all { it == green })
        assertEquals(red, key(2)[0])
        assertEquals(blue, key(3)[0])
        assertTrue(Core.undo())
        assertEquals(source, Core.timeline())
    }

    @Test fun badLaterInputCancellationAndReplacementLeaveNoPartialEditAndPermitRetry() {
        load()
        assertTrue(Core.setTimelineCamera(revision, emptyList()))
        assertTrue(Core.undo())
        val old = revision
        fun intact() {
            assertEquals(old, revision)
            assertEquals(source, Core.timeline())
            assertTrue(Core.info().canRedo)
            assertEquals(green, key(3)[0])
        }
        val broken = root.resolve("broken.png").also { it.writeText("invalid") }
        assertFailsWith<FileFailure> { transfer(first, FileVersion.observe(broken)) }
        intact()
        lateinit var cancel: TimelineTask
        cancel = TimelineTask { n, _ -> if (n == 1) cancel.cancel() }
        assertIs<TimelineCancelled>(assertFailsWith<FileFailure> { transfer(first, second, task = cancel) }.cause)
        intact()
        val changed = png("changed", blue)
        val replace = TimelineTask { n, _ -> if (n == 1) changed.path.toFile().writeText("replaced") }
        assertFailsWith<FileFailure> { transfer(changed, second, task = replace) }
        intact()
        assertEquals(2, transfer(first, second))
        assertFalse(Core.info().canRedo)
    }

    @Test fun publishRechecksDocumentPlayheadLayerAndTransferredFrameCount() {
        load(layers = 2)
        val old = revision
        val id = layer.id
        assertTrue(Core.beginTimelineMedia(old, id, 2, 20) > 0)
        assertTrue(Core.beginTimelineMedia(old, id, 2, 20) < 0)
        assertFalse(Core.stageTimelineMedia(IntArray(11)))
        assertTrue(Core.stageTimelineMedia(IntArray(12) { blue }))
        assertFalse(Core.commitTimelineMedia(2))
        assertTrue(Core.seekTimeline(4))
        assertFalse(Core.commitTimelineMedia(1))
        Core.discardTimelineMedia()
        assertTrue(Core.seekTimeline(2))
        assertTrue(Core.beginTimelineMedia(revision, id, 2, 20) > 0)
        assertTrue(Core.stageTimelineMedia(IntArray(12) { blue }))
        assertTrue(Core.selectLayer(1))
        assertFalse(Core.commitTimelineMedia(1))
        Core.discardTimelineMedia()
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.beginTimelineMedia(revision, id, 2, 20) > 0)
        assertTrue(Core.stageTimelineMedia(IntArray(12) { blue }))
        assertTrue(Core.setTimelineCamera(revision, emptyList()))
        assertFalse(Core.commitTimelineMedia(1))
        Core.discardTimelineMedia()
        assertTrue(Core.undo())
        assertEquals(source, Core.timeline())
    }

    @Test fun protectedLayersWrongTimingAndAnOverfullRangeAreRejectedBeforeOverwriting() {
        load()
        val id = layer.id
        assertTrue(Core.beginTimelineMedia(revision, id, 3, 20) < 0)
        assertTrue(Core.beginTimelineMedia(revision, id, 2, 30) < 0)
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertFailsWith<FileFailure> { transfer(first) }
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(Core.setLayerLocked(0, true))
        assertFailsWith<FileFailure> { transfer(first) }
        load(source.copy(current = 1_000_000))
        assertEquals(1, Core.beginTimelineMedia(revision, layer.id, 1_000_000, 20))
        Core.discardTimelineMedia()
        assertFailsWith<FileFailure> { transfer(first, second) }
        assertFailsWith<FileFailure> { transfer(first) }
        assertFalse(Core.info().canUndo)
    }
}
