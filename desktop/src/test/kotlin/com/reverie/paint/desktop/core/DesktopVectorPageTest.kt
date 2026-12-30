// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.DesktopVectorStroke
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.StudioVectorInkMode
import java.nio.ByteBuffer
import kotlin.test.*

class DesktopVectorPageTest {
    private val red = 0xffee0022.toInt()
    private val vector = LayerInfo(0, "Lines", true, 255, node = LayerNode(LayerKind.Vector))
    private val point = InkPoint(1.25f, .75f, 1.5f, .625f, 9f, -13f, 30f, 37f)
    private val tile = IntArray(6) { red + it }
    private val patch = InkPatch.fromArgb(1, 0, 2, 3, tile)
    private val ink = encode(point)
    // Saved projections may contain detail that is not reproducible by the local brush engine.
    private val plane = IntArray(20) { 0xff002200.toInt() + it }
    private val mask = IntArray(20) { 0xff000000.toInt() or (it * 12 * 0x010101) }

    @AfterTest fun close() = Core.closeDocument()

    private fun encode(sample: InkPoint): ByteArray =
        InkCodec.encode(InkDrawing(listOf(InkStroke(red, listOf(sample), listOf(patch)))))

    private fun bytes(index: Int) = assertNotNull(Core.readVectorInk(index))
    private fun drawing(index: Int) = InkCodec.decode(bytes(index))
    private fun pixels(index: Int, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    private fun projection() = IntArray(20).also { assertTrue(Core.render(it)) }
    private fun IntArray.reorder(order: IntArray) = IntArray(order.size) { this[order[it]] }

    private fun checkPath(index: Int, sample: InkPoint, x: Int, y: Int, width: Int, order: IntArray) {
        val line = drawing(index).strokes.single()
        assertEquals(red, line.color)
        assertEquals(sample, line.points.single())
        val texture = line.patches.single()
        assertEquals(listOf(x, y, width, 6 / width), listOf(texture.x, texture.y, texture.width, texture.height))
        assertContentEquals(tile.reorder(order), texture.argb())
    }

    @Test fun reflectionMovesTheStoredProjectionMaskSensorsAndTextureTogether() {
        for (horizontal in listOf(true, false)) {
            val layer = vector.copy(node = vector.node.copy(maskEnabled = true, maskSelected = true))
            val input = DesktopInkLayers(1).apply { accept(0, ink, true) }
            assertTrue(Core.replaceDocument(5, 4, listOf(layer), arrayOf(plane), 0, arrayOf(mask), vector = input))
            val original = Core.info()
            val view = projection()
            val order = IntArray(20) { if (horizontal) it / 5 * 5 + 4 - it % 5 else (3 - it / 5) * 5 + it % 5 }
            assertTrue(Core.flipCanvas(horizontal))
            assertEquals(original.undoCount + 1, Core.info().undoCount)
            assertEquals(original.layers, Core.info().layers)
            if (horizontal) {
                checkPath(0, point.copy(x = 3.75f, tiltX = -9f, rotation = -30f), 2, 0, 2, intArrayOf(1, 0, 3, 2, 5, 4))
            } else {
                checkPath(0, point.copy(y = 3.25f, tiltY = 13f, rotation = 150f), 1, 1, 2, intArrayOf(4, 5, 2, 3, 0, 1))
            }
            val flipped = bytes(0)
            assertContentEquals(plane.reorder(order), pixels(0))
            assertContentEquals(mask.reorder(order), pixels(0, true))
            assertContentEquals(view.reorder(order), projection())
            assertTrue(Core.undo())
            assertContentEquals(ink, bytes(0))
            assertContentEquals(plane, pixels(0))
            assertContentEquals(mask, pixels(0, true))
            assertTrue(Core.redo())
            assertContentEquals(flipped, bytes(0))
            assertContentEquals(view.reorder(order), projection())
            assertTrue(Core.flipCanvas(horizontal))
            assertContentEquals(ink, bytes(0))
            assertContentEquals(view, projection())
        }
    }

    @Test fun quarterTurnsIncludeHiddenLegacyInkNestedGroupsAndPanelMetadata() {
        val legacy = ByteBuffer.allocate(28).putInt(1).putInt(1).putInt(red).putInt(1)
            .putFloat(4f).putFloat(2f).putFloat(1f).array()
        val page = PanelMetadata.defaults.copy(hGap = 3f, vGap = 7f)
        val layers = listOf(
            vector.copy(visible = false, locked = true),
            vector.copy(node = vector.node.copy(depth = 2, maskEnabled = false)),
            LayerInfo(0, "Group", true, 255, node = LayerNode(LayerKind.Group, 1, maskEnabled = true)),
            LayerInfo(0, "Page", true, 255, node = LayerNode(
                LayerKind.Group, panelJson = PanelMetadata.encodeDefaults(page),
            )),
        )
        val layerPixels = arrayOf(plane.reversedArray(), plane, intArrayOf(), intArrayOf())
        for (clockwise in listOf(true, false)) {
            val input = DesktopInkLayers(4).apply {
                accept(0, legacy, true)
                accept(1, ink, true)
            }
            val masks = arrayOf(null, mask, mask.reversedArray(), null)
            assertTrue(Core.replaceDocument(5, 4, layers, layerPixels, 1, masks, vector = input))
            val view = projection()
            val original = Core.info()
            assertTrue(Core.rotateCanvas(clockwise))
            val turned = Core.info()
            assertEquals(4 to 5, turned.width to turned.height)
            assertEquals(original.undoCount + 1, turned.undoCount)
            assertEquals(original.active, turned.active)
            assertEquals(original.layers.take(3), turned.layers.take(3))
            val updated = PanelMetadata.parseDefaults(turned.layers.last().node.panelJson)
            assertEquals(page.copy(hGap = 7f, vGap = 3f), updated)
            val legacyPoint = if (clockwise) InkPoint(2f, 4f, 1f) else InkPoint(2f, 1f, 1f)
            assertEquals(legacyPoint, drawing(0).strokes.single().points.single())
            if (clockwise) {
                checkPath(1, point.copy(x = 3.25f, y = 1.25f), 1, 1, 3, intArrayOf(4, 2, 0, 5, 3, 1))
            } else {
                checkPath(1, point.copy(x = .75f, y = 3.75f), 0, 2, 3, intArrayOf(1, 3, 5, 0, 2, 4))
            }
            val order = IntArray(20) { if (clockwise) it / 4 + (3 - it % 4) * 5 else 4 - it / 4 + it % 4 * 5 }
            assertContentEquals(layerPixels[0].reorder(order), pixels(0))
            assertContentEquals(plane.reorder(order), pixels(1))
            assertContentEquals(mask.reorder(order), pixels(1, true))
            assertContentEquals(mask.reversedArray().reorder(order), pixels(2, true))
            assertContentEquals(view.reorder(order), projection())
            assertTrue(Core.undo())
            assertEquals(original.layers, Core.info().layers)
            assertContentEquals(legacy, bytes(0))
            assertContentEquals(ink, bytes(1))
            assertContentEquals(view, projection())
            assertTrue(Core.redo())
            assertContentEquals(view.reorder(order), projection())
            assertTrue(Core.rotateCanvas(!clockwise))
            assertEquals(InkPoint(4f, 2f, 1f), drawing(0).strokes.single().points.single())
            assertContentEquals(ink, bytes(1))
            assertContentEquals(view, projection())
        }
    }

    @Test fun emptyAndAppendedPathsRemainEditableWithoutOpeningThePlaneToPixelTools() {
        assertTrue(Core.newDocument(48, 30, 0))
        assertTrue(Core.editNode(0, NodeAction.AddVector, name = "Ink"))
        val index = Core.info().active
        val id = Core.info().layers[index].id
        assertTrue(Core.flipCanvas(true))
        assertTrue(drawing(index).strokes.isEmpty())
        fun dab(x: Float, y: Float, mode: StudioVectorInkMode) {
            val gesture = DesktopVectorStroke(id, red, 6f, 4f, mode, false)
            assertTrue(gesture.start(x, y, 1f))
            if (gesture.drawing) {
                assertTrue(Core.setBrushFlow(1f))
                assertTrue(Core.beginStroke(x, y, 1f, red, 6f, Core.ROUND))
            }
            assertTrue(gesture.finish())
        }
        dab(12f, 8f, StudioVectorInkMode.Draw)
        dab(34f, 24f, StudioVectorInkMode.Draw)
        val initial = bytes(index)
        assertTrue(Core.rotateCanvas(true))
        assertTrue(Core.flipCanvas(true))
        assertFalse(Core.fill(1, 1, red))
        assertContentEquals(pixels(index), DesktopInkRenderer(30, 48).render(drawing(index)))
        dab(8f, 12f, StudioVectorInkMode.Widen)
        assertTrue(drawing(index).strokes.first().points.single().width > 6f)
        assertEquals(6f, drawing(index).strokes.last().points.single().width)
        dab(14f, 40f, StudioVectorInkMode.Draw)
        assertEquals(3, drawing(index).strokes.size)
        repeat(4) { assertTrue(Core.undo()) }
        assertContentEquals(initial, bytes(index))
        repeat(4) { assertTrue(Core.redo()) }
        assertContentEquals(pixels(index), DesktopInkRenderer(30, 48).render(drawing(index)))
    }

    @Test fun anUnrepresentableSecondLayerOrEditableTextCannotPartiallyChangeThePage() {
        val outside = encode(point.copy(x = -1_000_000f, y = -1_000_000f))
        val type = LayerNode(textItems = listOf(TypographyConfig(text = "Title")))
        for (other in listOf(vector, vector.copy(node = type))) {
            val input = DesktopInkLayers(2).apply {
                accept(0, ink, true)
                if (other.node.vector) accept(1, outside, true)
            }
            val planes = arrayOf(plane, plane.reversedArray())
            assertTrue(Core.replaceDocument(5, 4, listOf(vector, other), planes, 0, vector = input))
            assertTrue(Core.renameLayer(0, "Changed"))
            assertTrue(Core.undo())
            val before = Core.info()
            assertFalse(Core.rotateCanvas(true))
            assertFalse(Core.flipCanvas(true))
            assertFalse(Core.resizeImage(10, 8, true))
            if (other.node.vector) assertFalse(Core.cropCanvas(1, 0, 4, 4))
            assertEquals(before, Core.info())
            assertContentEquals(ink, bytes(0))
            if (other.node.vector) assertContentEquals(outside, bytes(1))
            assertContentEquals(plane, pixels(0))
            assertContentEquals(planes[1], pixels(1))
            assertTrue(Core.redo())
        }
    }
}
