// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.CameraKey
import com.reverie.paint.studio.TimelineAction
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopTimelineMarkersTest {
    private val root = Files.createTempDirectory("timeline-markers").toFile()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val rows = listOf(
        ink.copy(name = "Paper", locked = true, alphaLocked = true, isBackground = true),
        ink.copy(name = "Kite"), ink.copy(name = "Sun"), ink.copy(name = "Sky"),
    )
    private val tracks = listOf(
        RasterTrack(1, listOf(RasterKeyframe(0), RasterKeyframe(2)), 3),
        RasterTrack(2, listOf(RasterKeyframe(3, tag = 2)), 1, true),
    )
    private val animation = RasterTimeline(8, 0, 4, 1, tracks, customRange = true)

    @AfterTest fun close() {
        Core.closeDocument()
        Core.setAutoKeyframes(false)
        root.deleteRecursively()
    }

    private fun install(timeline: RasterTimeline = animation, layers: List<LayerInfo> = rows): Boolean =
        Core.replaceTimeline(
            8, 8, layers, arrayOf(IntArray(64) { -1 }, IntArray(64), IntArray(64), IntArray(64)), 2,
            Array(4) { if (layers[it].node.hasMask) IntArray(64) { -1 } else null }, emptyList(), emptyArray(),
            timeline, read = { key -> IntArray(64) { if (key.time == 3) red else blue } },
        )

    private fun timeline() = assertNotNull(Core.timeline())
    private fun names() = Core.info().layers.map { it.name }
    private fun mark(id: Long, front: Boolean, value: Boolean = true) =
        Core.setTimelineStatic(Core.info().revision, id, front, value)
    private fun id(row: Int) = Core.info().layers[row].id
    private fun projection(t: Int) = IntArray(64).also { assertTrue(Core.renderTimelineAt(t, it, 8, 8)) }

    @Test fun liveIdsSurviveReorderingAndTheRolesAreExclusiveButIndependentAcrossLayers() {
        assertTrue(install())
        val original = Core.info()
        val sun = id(2)
        val sky = id(3)
        assertTrue(mark(sky, false))
        assertEquals(listOf("Paper", "Sky", "Kite", "Sun"), names())
        assertEquals(1, timeline().backgroundLayer)
        assertEquals(sun, id(Core.info().active))
        assertFalse(Core.setTimelineStatic(original.revision, sun, true, true))
        assertTrue(mark(sun, true))
        assertEquals(3, timeline().foregroundLayer)
        assertEquals(1, timeline().backgroundLayer)
        assertTrue(mark(sun, false))
        assertNull(timeline().foregroundLayer)
        assertEquals(1, timeline().backgroundLayer)
        assertEquals(listOf("Paper", "Sun", "Sky", "Kite"), names())
        assertTrue(Core.moveLayer(1, 2))
        assertEquals(2, timeline().backgroundLayer)
        assertTrue(Core.removeLayer(2))
        assertNull(timeline().backgroundLayer)
        assertTrue(Core.undo())
        assertEquals(2, timeline().backgroundLayer)
        assertEquals(sun, id(2))
        assertTrue(Core.redo())
        assertNull(timeline().backgroundLayer)
    }

    @Test fun clearingALateSingleDrawingRestoresItsLeadInWithoutRepositioningTheLayer() {
        assertTrue(install())
        val sun = id(2)
        assertEquals(blue, projection(0)[0])
        assertTrue(mark(sun, true))
        assertEquals(listOf("Paper", "Kite", "Sky", "Sun"), names())
        val channel = timeline().tracks.last()
        assertEquals(3, channel.frames.single().time)
        assertEquals(3, timeline().exposureAt(channel, 0)?.time)
        assertTrue((0..4).all { projection(it).all { pixel -> pixel == red } })
        assertTrue(Core.setLayerLocked(3, true))
        assertFalse(mark(sun, false))
        assertFalse(mark(sun, false, false))
        assertTrue(mark(sun, true, false))
        assertEquals(blue, projection(0)[0])
        assertEquals(red, projection(3)[0])
        assertEquals(3, Core.info().active)
        assertTrue(Core.undo())
        assertEquals(red, projection(0)[0])
    }

    @Test fun aMarkedLayerRejectsKeyCommandsAndOrdinaryStrokesNeverSplitIt() {
        assertTrue(install())
        val sun = id(2)
        assertTrue(mark(sun, true))
        val snapshot = timeline()
        val revision = Core.info().revision
        assertFalse(Core.editTimeline(revision, sun, TimelineAction.Blank.code, 1, 0))
        assertFalse(Core.editTimeline(revision, sun, TimelineAction.Move.code, 3, 2))
        assertFalse(Core.editTimelineKeys(revision, sun, 0, intArrayOf(1), 0))
        assertTrue(Core.setAutoKeyframes(true))
        assertTrue(Core.beginStroke(3.5f, 3.5f, 1f, green, 5f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(snapshot, timeline())
        assertNotEquals(red, projection(0)[27])
        assertContentEquals(projection(0), projection(4))
        assertTrue(Core.undo())
        assertEquals(red, projection(0)[27])
    }

    @Test fun invalidStagedRowsAndMultikeyCommandsLeaveTheCurrentDocumentIntact() {
        assertTrue(install())
        val before = Core.info()
        assertFalse(mark(id(0), true))
        assertFalse(mark(id(1), false))
        assertFalse(mark(-10, true))
        for (bad in listOf(
            animation.copy(backgroundLayer = -1), animation.copy(foregroundLayer = 4),
            animation.copy(backgroundLayer = 1), animation.copy(backgroundLayer = 2, foregroundLayer = 2),
        )) {
            assertFalse(install(bad))
            assertEquals(before.revision, Core.info().revision)
            assertEquals(animation, timeline())
        }
        assertFalse(Core.info().canUndo)
    }

    @Test fun markerIndicesAndDisplayedPixelsRoundTripAlongsideCyclesMasksAndCameraKeys() {
        val source = animation.copy(camera = listOf(CameraKey(0)), cycles = listOf(AnimationCycle(1, 2, 2)))
        val layers = rows.mapIndexed { i, layer ->
            if (i == 1) layer.copy(node = LayerNode(maskEnabled = true)) else layer
        }
        assertTrue(install(source, layers))
        assertTrue(mark(id(2), true))
        assertTrue(mark(id(2), false))
        val expected = timeline()
        val file = root.resolve("scene.revp")
        val saved = DocumentFiles.saveProject(file, null)
        Core.closeDocument()
        assertTrue(assertIs<OpenedDocument>(openForDisplay(saved)).writable)
        assertEquals(expected, timeline())
        assertEquals(1, timeline().backgroundLayer)
        assertEquals(3, timeline().foregroundLayer)
        assertEquals(red, projection(0)[0])
        val zip = root.resolve("frames.zip")
        exportProjectTimeline(
            previewProjectTimeline(TimelineTask()), FileVersion.observe(zip), AnimationPlaybackMode.ONCE, 8, TimelineTask(),
        )
        ZipFile(zip).use { frames ->
            assertEquals(7, frames.size())
            for (entry in frames.entries()) {
                assertEquals(red, frames.getInputStream(entry).use { ImageIO.read(it) }.getRGB(3, 4))
            }
        }
    }
}
