// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.LayerStroke
import com.reverie.paint.document.NodeAction.*
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.TypographyConfig
import kotlin.test.*

class DesktopLayerStrokeTest {
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()
    private val edge = 0x800000ff.toInt()
    private val style = LayerStroke(2, blue)
    private val ink = LayerInfo(0, "Ink", true, 255, node = LayerNode(stroke = style))
    private val group = LayerInfo(0, "Group", true, 255, node = LayerNode(LayerKind.Group))
    private val raw = intArrayOf(0, 0, red, 0, 0)
    private val styled = intArrayOf(edge, blue, red, blue, edge)

    @AfterTest fun close() = Core.closeDocument()

    private fun single() {
        assertTrue(Core.replaceDocument(5, 1, listOf(ink), arrayOf(raw), 0))
    }

    private fun frame() = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.render(it)) }
    }

    private fun read() = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(0, it)) }
    }

    private fun thumbnail(w: Int, h: Int, mask: Boolean = false) =
        ByteArray(w * h * 4).also { assertTrue(Core.renderLayerThumbnail(0, it, w, h, mask)) }

    private fun update(stroke: LayerStroke, index: Int = 0) = Core.info().let {
        Core.setLayerStroke(it.revision, it.layers[index].id, stroke)
    }

    @Test fun strokeStyleIsLiveAndUncommittedPreviewsDoNotCorruptTilesOrUndo() {
        single()
        assertContentEquals(styled, frame())
        assertContentEquals(raw, read())
        val before = Core.info()
        val host = before.layers.single()
        assertEquals(ink.node, host.node)
        val inside = LayerStroke(2, green, 1)
        assertTrue(Core.beginStrokeStyleTiles(before.revision, host.id, inside))
        val tile = ByteArray(20)
        assertTrue(Core.renderTile(tile, 0, 0, 5, 1))
        val sample = ByteArray(20)
        sample[9] = -1
        sample[11] = -1
        assertContentEquals(sample, tile)
        assertContentEquals(styled, frame())
        assertEquals(before, Core.info())
        assertTrue(update(style))
        assertEquals(before, Core.info())
        assertTrue(update(inside))
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertFalse(Core.setLayerStroke(before.revision, host.id, style))
        assertFalse(Core.beginStrokeStyleTiles(before.revision, host.id, style))
        assertFalse(Core.setLayerStroke(Core.info().revision, host.id + 1, style))
        assertContentEquals(intArrayOf(0, 0, green, 0, 0), frame())
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
        assertContentEquals(styled, frame())
        assertTrue(Core.redo())
        assertEquals(inside, Core.info().layers.single().node.stroke)
        assertTrue(update(inside.copy(position = 2)))
        assertContentEquals(intArrayOf(0, 0x8000ff00.toInt(), 0xff808000.toInt(), 0x8000ff00.toInt(), 0), frame())
        assertTrue(update(style.copy(opacity = 50)))
        val quarter = 0x400000ff
        assertContentEquals(intArrayOf(quarter, edge, red, edge, quarter), frame())
        assertTrue(update(style.copy(color = 255)))
        assertContentEquals(styled, frame())
        assertTrue(update(style.copy(color = 0, opacity = 0)))
        assertEquals(style.copy(color = 0, opacity = 0), Core.info().layers.single().node.stroke)
        assertContentEquals(raw, frame())
        assertContentEquals(raw, read())
    }

    @Test fun nestedInsertionAndLockedAncestorsNeverEditTheWrongLayer() {
        assertTrue(Core.replaceDocument(5, 1, listOf(group), arrayOf(intArrayOf()), 0))
        assertTrue(Core.editNode(0, AddStroke, name = "Child"))
        val child = Core.info().layers.first()
        assertEquals(LayerNode(depth = 1, stroke = LayerStroke()), child.node)
        assertTrue(Core.fill(0, 0, red))
        assertTrue(update(style))
        assertTrue(Core.setLayerLocked(1, true))
        assertFalse(Core.editNode(1, AddStroke))
        assertFalse(update(style.copy(size = 1)))
        assertFalse(Core.editNode(0, Rasterize))
        assertTrue(Core.editNode(1, AddStrokeAbove, name = "Above"))
        assertEquals(LayerNode(stroke = LayerStroke()), Core.info().layers.last().node)
        assertTrue(Core.undo())
        assertTrue(Core.setLayerLocked(1, false))
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(update(style))
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertTrue(update(style.copy(color = green)))
        assertTrue(Core.duplicateLayer(0, "Copy"))
        val duplicate = Core.info().layers[1]
        assertNotEquals(child.id, duplicate.id)
        assertEquals(style.copy(color = green), duplicate.node.stroke)
        assertTrue(update(style, 1))
        assertEquals(green, Core.info().layers.first().node.stroke?.color)
        assertFalse(update(style, 2))
    }

    @Test fun stylePrecedesMaskOpacityAndClippingAndOnlyExplicitRasterizationReplacesTheInk() {
        val host = ink.copy(opacity = 128, node = ink.node.copy(maskEnabled = true))
        val mask = intArrayOf(0, 0, 0, -1, -1)
        assertTrue(Core.replaceDocument(5, 1, listOf(host), arrayOf(raw), 0, arrayOf(mask)))
        val expected = intArrayOf(0, 0, 0, edge, 0x400000ff)
        assertContentEquals(expected, frame())
        // Solo retains the host's opacity and mask. Raw mode shows only committed ink.
        assertContentEquals(expected, IntArray(5) { Core.pickSolo(it, 0, 0, -2) })
        assertContentEquals(raw, IntArray(5) { Core.pickSolo(it, 0, 0, -3) })
        assertTrue(Core.editNode(0, Rasterize))
        assertContentEquals(styled, read())
        assertNull(Core.info().layers.first().node.stroke)
        assertTrue(Core.info().layers.first().node.hasMask)
        assertContentEquals(expected, frame())
        assertTrue(Core.undo())
        assertTrue(Core.editNode(0, SelectMask))
        assertFalse(update(style))
        assertFalse(Core.editNode(0, Rasterize))
        assertTrue(Core.editNode(0, ApplyMask))
        assertFalse(Core.info().layers.first().node.hasMask)
        assertNull(Core.info().layers.first().node.stroke)
        assertContentEquals(expected, frame())
        assertTrue(Core.undo())
        assertContentEquals(raw, read())
        val clipped = ink.copy(name = "Clip", node = LayerNode(alpha = LayerAlpha.Clip))
        assertTrue(Core.replaceDocument(5, 1, listOf(ink, clipped), arrayOf(raw, intArrayOf(0, green, 0, 0, 0)), 0))
        assertContentEquals(intArrayOf(edge, green, red, blue, edge), frame())
    }

    @Test fun mergeAndFlattenBakeExactlyOnceAndUndoRestoresTheStyle() {
        val paint = ink.copy(name = "Top", node = LayerNode())
        val top = intArrayOf(0, 0, green, 0, 0)
        assertTrue(Core.replaceDocument(5, 1, listOf(ink, paint), arrayOf(raw, top), 1))
        val expected = styled.copyOf().apply { this[2] = green }
        assertContentEquals(expected, frame())
        assertTrue(Core.mergeDown(1))
        assertNull(Core.info().layers.single().node.stroke)
        assertContentEquals(expected, read())
        assertTrue(Core.undo())
        assertEquals(style, Core.info().layers.first().node.stroke)
        val child = ink.copy(node = ink.node.copy(depth = 1))
        assertTrue(Core.replaceDocument(5, 1, listOf(child, group), arrayOf(raw, intArrayOf()), 1))
        assertTrue(Core.editNode(1, FlattenGroup))
        assertContentEquals(styled, read())
        assertTrue(Core.undo())
        assertContentEquals(raw, read())
        val before = Core.info()
        val invert = LayerAdjustment.Invert.encode()
        val preview = Core.renderAdjustmentPreview(5, 1, 1, AddAdjustmentAbove.code, invert, false)
        assertTrue(Core.editNode(1, AddAdjustmentAbove, invert, "Invert"))
        assertContentEquals(preview, ByteArray(20).also { assertTrue(Core.renderFrame(it)) })
        assertFalse(Core.editNode(2, Rasterize))
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
    }

    @Test fun animatedAndMovingInkKeepsRawKeysAcrossSeekPreviewExportAndStyleChanges() {
        val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(2)))
        val motion = mapOf(0 to listOf(LayerPose(0, tx = 1f, px = .5f, py = .5f)))
        val timeline = RasterTimeline(12, 0, 2, 0, listOf(track), motion = motion)
        assertTrue(Core.replaceTimeline(
            5, 1, listOf(ink), arrayOf(raw), 0, arrayOf(null), emptyList(), emptyArray(), timeline,
            read = { if (it.time == 0) raw else intArrayOf(green, 0, 0, 0, 0) },
        ))
        val info = Core.info()
        assertContentEquals(intArrayOf(0, edge, blue, red, blue), frame())
        val pixels = IntArray(5)
        assertEquals(1, Core.renderTimelineKeyPreview(info.revision, info.layers.single().id, 0, pixels, 5, 1))
        assertContentEquals(raw, pixels)
        assertTrue(Core.renderTimelineAt(2, pixels, 5, 1))
        assertContentEquals(intArrayOf(0, green, blue, edge, 0), pixels)
        assertEquals(info, Core.info())
        assertFalse(Core.editNode(0, Rasterize))
        assertTrue(Core.seekTimeline(2))
        assertContentEquals(pixels, frame())
        assertTrue(update(style.copy(opacity = 0)))
        assertContentEquals(intArrayOf(0, green, 0, 0, 0), frame())
        assertTrue(Core.undo())
        assertContentEquals(pixels, frame())
        assertTrue(Core.editNode(0, AddStroke, name = "New cel"))
        assertTrue(assertNotNull(Core.timeline()).tracks.any { it.layer == 1 })
    }

    @Test fun paddedDistanceFieldAndThumbnailMatchTheBakedImageAcrossChunkAndDamageBorders() {
        val w = 1031
        val h = 403
        val pixels = IntArray(w * h).apply { this[191 * w + 511] = red }
        val wide = ink.copy(node = LayerNode(stroke = style.copy(size = 100)))
        assertTrue(Core.replaceDocument(w, h, listOf(wide), arrayOf(pixels), 0))
        val original = frame()
        assertEquals(blue, original[211 * w + 541])
        assertEquals(edge, original[191 * w + 611])
        assertTrue(Core.beginStroke(810f, 292f, 1f, green, 8f, Core.ROUND))
        assertEquals(blue, Core.pick(835, 320))
        assertFalse(update(style))
        assertTrue(Core.endStroke())
        assertEquals(blue, Core.pick(835, 320))
        assertTrue(Core.undo())
        assertContentEquals(original, frame())
        val small = thumbnail(83, 38)
        assertTrue(Core.editNode(0, Rasterize))
        assertContentEquals(original, read())
        assertContentEquals(small, thumbnail(83, 38))
        assertTrue(Core.undo())
        assertContentEquals(pixels, read())
    }

    @Test fun incompatibleHostsFailImportWithoutReplacingTheDocument() {
        single()
        val original = Core.info()
        val text = TypographyConfig(id = "text", text = "Ink")
        for (host in listOf(
            ink.copy(isBackground = true), ink.copy(node = ink.node.copy(textItems = listOf(text))),
            ink.copy(node = ink.node.copy(kind = LayerKind.Group)),
        )) {
            assertFalse(Core.replaceDocument(5, 1, listOf(host), arrayOf(raw), 0))
            assertEquals(original, Core.info())
        }
        assertContentEquals(styled, frame())
    }
}
