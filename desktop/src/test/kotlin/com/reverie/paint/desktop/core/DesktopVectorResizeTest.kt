// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.DesktopVectorStroke
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad
import com.reverie.paint.model.PanelStyle
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.parsePanelMetas
import com.reverie.paint.model.toJson
import com.reverie.paint.studio.StudioVectorInkMode
import java.nio.ByteBuffer
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopVectorResizeTest {
    private val vector = LayerInfo(0, "Lines", true, 255, node = LayerNode(LayerKind.Vector))
    private val red = 0xffbb1020.toInt()
    private val tile = IntArray(48) { red + it }
    private val stamp = InkPatch.fromArgb(0, 0, 8, 6, tile)
    private val point = InkPoint(.5f, 2.25f, 3f, .75f, -4f, 12f, 60f, 20f)
    private val ink = InkCodec.encode(stroke(point, stamp))
    // The saved raster takes precedence in the overlap, even for RGB hidden by zero alpha.
    private val plane = IntArray(48) { 0xff302000.toInt() + it }.apply { this[10] = 0x00123456 }

    @AfterTest fun close() = Core.closeDocument()

    private fun stroke(sample: InkPoint, patch: InkPatch) =
        InkDrawing(listOf(InkStroke(red, listOf(sample), listOf(patch))))

    private fun bytes(index: Int = 0) = assertNotNull(Core.readVectorInk(index))
    private fun pixels(index: Int = 0, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    @Test fun expandingAfterACropRestoresAllFourMarginsAndPreservesTheExactOverlap() {
        val row = vector.copy(node = vector.node.copy(maskEnabled = true, maskSelected = true, maskDefaultBlack = true))
        val mask = IntArray(48) { -1 }
        val transfer = DesktopInkLayers(1).apply { accept(0, ink, true) }
        assertTrue(Core.replaceDocument(8, 6, listOf(row), arrayOf(plane), 0, arrayOf(mask), vector = transfer))
        val start = Core.info()
        assertTrue(Core.cropCanvas(2, 1, 4, 3))
        val cropped = bytes()
        val line = InkCodec.decode(cropped).strokes.single()
        assertEquals(point.copy(x = -1.5f, y = 1.25f), line.points.single())
        assertEquals(stamp.withOrigin(-2, -1), line.patches.single())
        val crop = IntArray(12) { plane[10 + it % 4 + it / 4 * 8] }
        assertContentEquals(crop, pixels())
        assertTrue(Core.resizeCanvas(8, 6, 2, 1))
        fun inside(i: Int) = i % 8 in 2..5 && i / 8 in 1..3
        val restored = IntArray(48) { if (inside(it)) plane[it] else tile[it] }
        assertContentEquals(restored, pixels())
        assertContentEquals(IntArray(48) { if (inside(it)) -1 else 0xff000000.toInt() }, pixels(mask = true))
        assertContentEquals(ink, bytes())
        assertEquals(start.layers, Core.info().layers)
        assertEquals(start.undoCount + 2, Core.info().undoCount)
        assertTrue(Core.undo())
        assertContentEquals(cropped, bytes())
        assertContentEquals(crop, pixels())
        assertTrue(Core.undo())
        assertContentEquals(plane, pixels())
        assertContentEquals(mask, pixels(mask = true))
        repeat(2) { assertTrue(Core.redo()) }
        assertContentEquals(restored, pixels())
    }

    @Test fun aReopenedCropRetainsItsOffCanvasTexture() {
        val transfer = DesktopInkLayers(1).apply { accept(0, ink, true) }
        assertTrue(Core.replaceDocument(8, 6, listOf(vector), arrayOf(tile), 0, vector = transfer))
        assertTrue(Core.cropCanvas(6, 3, 2, 2))
        val folder = createTempDirectory("ink-crop").toFile()
        try {
            val project = folder.resolve("crop.revp")
            DocumentFiles.save(project)
            Core.closeDocument()
            assertTrue(DocumentFiles.open(project))
            assertTrue(Core.resizeCanvas(8, 6, 6, 3))
            assertContentEquals(ink, bytes())
            assertContentEquals(tile, pixels())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun anchoredResizesReuseLegacyPathsAndRevealEditableGeometry() {
        val legacy = ByteBuffer.allocate(28).putInt(1).putInt(1).putInt(red).putInt(1)
            .putFloat(7.5f).putFloat(5.5f).putFloat(3f).array()
        val input = DesktopInkLayers(1).apply { accept(0, legacy, true) }
        assertTrue(Core.replaceDocument(4, 4, listOf(vector), arrayOf(IntArray(16) { -1 }), 0, vector = input))
        assertTrue(Core.cropCanvas(0, 0, 3, 3))
        assertContentEquals(legacy, bytes())
        assertTrue(Core.resizeCanvas(10, 10, 0, 0))
        assertContentEquals(legacy, bytes())
        val image = pixels()
        assertEquals(-1, image[22])
        assertEquals(0, image[33])
        assertEquals(red, image[57])
        assertFalse(Core.fill(1, 1, red))
        val id = Core.info().layers.single().id
        val widen = DesktopVectorStroke(id, red, 8f, 4f, StudioVectorInkMode.Widen, false)
        assertTrue(widen.start(7.5f, 5.5f, 1f))
        assertTrue(widen.finish())
        assertTrue(InkCodec.decode(bytes()).strokes.single().points.single().width > 3f)
        assertTrue(Core.undo())
        assertContentEquals(legacy, bytes())
        assertContentEquals(image, pixels())
    }

    @Test fun mixedTextPanelAndLockedInkMoveInOneRevision() {
        val text = TypographyConfig(text = "Title", posX = 4f, posY = 2f)
        val page = PanelMeta(
            PanelQuad.of(Point2D(1f, 1f), Point2D(12f, 1f), Point2D(12f, 9f), Point2D(1f, 9f)),
            PanelStyle(), cropEnabled = true, panelId = 19,
        )
        val rows = listOf(
            LayerInfo(0, "Text", true, 255, node = LayerNode(depth = 1, textItems = listOf(text))),
            vector.copy(visible = false, locked = true, node = vector.node.copy(depth = 1)),
            LayerInfo(0, "Group", true, 255, node = LayerNode(LayerKind.Group, panelJson = page.toJson())),
        )
        val hidden = InkCodec.encode(stroke(point, stamp.withOrigin(-2, 0)))
        val input = DesktopInkLayers(3).apply { accept(1, hidden, true) }
        assertTrue(Core.replaceDocument(8, 6, rows, arrayOf(plane, plane, intArrayOf()), 0, vector = input))
        val original = Core.info()
        assertTrue(Core.resizeCanvas(8, 6, 2, -1))
        val after = Core.info()
        assertEquals(original.undoCount + 1, after.undoCount)
        assertEquals(text.copy(posX = 6f, posY = 1f), after.layers[0].node.textItems.single())
        val moved = parsePanelMetas(assertNotNull(after.layers[2].node.panelJson)).single()
        assertEquals(Point2D(3f, 0f), moved.quad.corners.first())
        assertEquals(original.layers[1], after.layers[1])
        assertEquals(tile[8], pixels(1)[0])
        assertEquals(plane[8], pixels(1)[2])
        assertEquals(plane[8], pixels(0)[2])
        assertFalse(Core.flipCanvas(false))
        assertFalse(Core.rotateCanvas(true))
        assertTrue(Core.undo())
        assertEquals(original.layers, Core.info().layers)
        assertContentEquals(hidden, bytes(1))
    }

    @Test fun oneStampCanCrossATileBoundaryAndAllFourSidesOfTheOverlap() {
        val colors = IntArray(11 * 7) { red + it }
        val patch = InkPatch.fromArgb(-4, -2, 11, 7, colors)
        val input = DesktopInkLayers(1).apply { accept(0, InkCodec.encode(stroke(point, patch)), true) }
        assertTrue(Core.replaceDocument(3, 2, listOf(vector), arrayOf(IntArray(6)), 0, vector = input))
        assertTrue(Core.resizeCanvas(270, 135, 130, 65))
        val expected = IntArray(270 * 135)
        for (y in 63..69) for (x in 126..136) {
            if (x in 130..132 && y in 65..66) continue
            expected[y * 270 + x] = colors[(y - 63) * 11 + x - 126]
        }
        assertContentEquals(expected, pixels())
    }

    @Test fun sparseRevealsDoNotRequireACanvasSizedTransfer() {
        val x = Core.MAX_SIDE - 1
        val dot = InkPatch.fromArgb(x, x, 1, 1, intArrayOf(red))
        val renderer = DesktopInkRenderer(Core.MAX_SIDE, Core.MAX_SIDE)
        val packets = renderer.renderExposed(stroke(point, dot), 0, 0, 1, 1)
        assertContentEquals(intArrayOf(x, x, 1, 1, red), packets.single())
        val clear = InkPatch.fromArgb(x, x, 1, 1, intArrayOf(0))
        assertTrue(renderer.renderExposed(stroke(point, clear), 0, 0, 1, 1).isEmpty())
    }

    @Test fun rejectedOffsetsLimitsOrAnOpenStrokeLeaveHistoryAndPixelsAlone() {
        val outside = InkCodec.encode(stroke(point, stamp.withOrigin(1_000_000, 0)))
        val input = DesktopInkLayers(2).apply {
            accept(0, ink, true)
            accept(1, outside, true)
        }
        assertTrue(Core.replaceDocument(8, 6, listOf(vector, vector), arrayOf(plane, tile), 0, vector = input))
        assertTrue(Core.renameLayer(0, "Changed"))
        assertTrue(Core.undo())
        val original = Core.info()
        assertFalse(Core.resizeCanvas(9, 6, 1, 0))
        assertFalse(Core.resizeCanvas(9, 6, -8, 0))
        assertFalse(Core.resizeCanvas(8, 6, 0, Int.MAX_VALUE))
        assertFalse(Core.resizeCanvas(Int.MAX_VALUE, 6, 0, 0))
        assertFalse(Core.resizeImage(9, 8, false))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 1f, Core.ROUND))
        assertFalse(Core.resizeCanvas(9, 6, 0, 0))
        assertFalse(Core.cropCanvas(1, 0, 4, 4))
        Core.cancelStroke()
        assertEquals(original, Core.info())
        assertContentEquals(plane, pixels(0))
        assertContentEquals(tile, pixels(1))
        assertContentEquals(ink, bytes(0))
        assertContentEquals(outside, bytes(1))
        assertTrue(Core.redo())
    }
}
