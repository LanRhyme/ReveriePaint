// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import kotlin.test.*

class DesktopTimelineKeyPreviewTest {
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun install() {
        val track = RasterTrack(1, listOf(RasterKeyframe(2), RasterKeyframe(6)), lastHold = 3)
        val source = RasterTimeline(
            24, 3, 5, 4, listOf(track), customRange = true,
            camera = listOf(CameraKey(2, tx = 1f)),
            motion = mapOf(1 to listOf(LayerPose(2, tx = 2f, px = .5f, py = .5f))),
        )
        val layers = listOf(ink.copy(name = "Underlay"), ink.copy(opacity = 128, node = LayerNode(maskEnabled = true)))
        assertTrue(Core.replaceTimeline(
            4, 1, layers, arrayOf(IntArray(4) { green }, IntArray(4)), 1, arrayOf(null, IntArray(4)),
            emptyList(), emptyArray(), source,
            read = { if (it.time == 2) intArrayOf(red, 0, 0, 0) else intArrayOf(0, 0, 0, blue) },
        ))
    }

    @Test fun previewIgnoresMaskOpacityMotionCameraAndOtherLayersAndNeverMovesThePlayhead() {
        install()
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.addLayer("Temporary"))
        assertTrue(Core.undo())
        val doc = Core.info()
        val id = doc.layers[1].id
        val timeline = assertNotNull(Core.timeline())
        val pixels = IntArray(4)
        repeat(2) {
            assertEquals(1, Core.renderTimelineKeyPreview(doc.revision, id, 6, pixels, 4, 1))
            assertContentEquals(intArrayOf(0, 0, 0, blue), pixels)
            assertEquals(1, Core.renderTimelineKeyPreview(doc.revision, id, 2, pixels, 4, 1))
            assertContentEquals(intArrayOf(red, 0, 0, 0), pixels)
        }
        assertEquals(4, timeline.current)
        assertEquals(timeline, Core.timeline())
        assertEquals(doc, Core.info())
        assertTrue(Core.redo())
        assertEquals("Temporary", Core.info().layers.last().name)
        assertEquals(-1, Core.renderTimelineKeyPreview(doc.revision, id, 6, pixels, 4, 1))
    }

    @Test fun invalidSizesUnknownLayersAndHeldFramesDoNotReturnStalePixels() {
        install()
        val doc = Core.info()
        val id = doc.layers[1].id
        val pixels = IntArray(4) { green }
        fun read(time: Int, width: Int = 4, height: Int = 1, layer: Long = id, data: IntArray = pixels) =
            Core.renderTimelineKeyPreview(doc.revision, layer, time, data, width, height)
        for (time in listOf(-1, 0, 1, 3, 4, 5, 7, Int.MAX_VALUE)) assertEquals(-1, read(time))
        assertEquals(-1, read(2, layer = doc.layers.first().id))
        assertEquals(-1, read(2, layer = Long.MAX_VALUE))
        assertEquals(-1, read(2, data = IntArray(3)))
        assertEquals(-1, read(2, width = 0))
        assertEquals(-1, read(2, height = -1))
        assertEquals(-1, read(2, width = 1, height = 2))
        assertEquals(-1, read(2, width = Int.MAX_VALUE, height = Int.MAX_VALUE))
        assertContentEquals(IntArray(4) { green }, pixels)
        assertEquals(doc, Core.info())
    }

    @Test fun classifyOriginalCoverageBeforeFractionalReductionAndKeepTheGlobalCanvasOrigin() {
        val track = RasterTrack(0, listOf(0, 2, 4).map { RasterKeyframe(it) })
        val timeline = RasterTimeline(12, 0, 4, 1, listOf(track))
        val center = IntArray(15) { 0x000000ff }.also { it[7] = red }
        val transparent = IntArray(15) { 0x00ff0000 }
        val faint = IntArray(15).also { it[14] = 0x01ff0000 }
        assertTrue(Core.replaceTimeline(
            5, 3, listOf(ink), arrayOf(IntArray(15)), 0, arrayOfNulls(1), emptyList(), emptyArray(),
            timeline, read = { when (it.time) { 0 -> center; 2 -> transparent; else -> faint } },
        ))
        val doc = Core.info()
        val id = doc.layers.single().id
        val pixels = IntArray(4)
        fun preview(time: Int) = Core.renderTimelineKeyPreview(doc.revision, id, time, pixels, 2, 2)
        assertEquals(1, preview(0))
        assertContentEquals(IntArray(4) { 0x11ff0000 }, pixels)
        val reference = IntArray(4)
        assertTrue(Core.renderTimelineAt(1, reference, 2, 2))
        assertContentEquals(reference, pixels)
        assertEquals(0, preview(2))
        assertContentEquals(reference, pixels)
        assertEquals(1, preview(4))
        assertContentEquals(IntArray(4), pixels)
        assertEquals(timeline, Core.timeline())
    }
}
