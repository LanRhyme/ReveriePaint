// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopTransparencyMaskTest {
    private val red = 0xffff0000.toInt()
    private val black = 0xff000000.toInt()

    @AfterTest
    fun close() = Core.closeDocument()

    private fun pixels(mask: Boolean = false, index: Int = 0): IntArray {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    private fun colorLayer() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
    }

    @Test
    fun liveBrushCancelCommitAndEraserNeverOverwriteHostPixels() {
        colorLayer()
        assertEquals(LayerNode(maskEnabled = true, maskSelected = true), Core.info().layers.single().node)
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val original = Core.info()
        assertTrue(Core.beginStroke(.5f, .5f, 1f, black, 8f, Core.ROUND))
        assertEquals(0, Core.pick(0, 0))
        assertEquals(red, Core.pick(1, 0))
        Core.cancelStroke()
        assertEquals(original, Core.info())
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, black, 8f, Core.ERASER))
        assertTrue(Core.endStroke())
        assertEquals(0, Core.pick(0, 0))
        assertContentEquals(intArrayOf(red, red), pixels())
        val thumb = ByteArray(8)
        assertTrue(Core.renderLayerThumbnail(0, thumb, 2, 1, mask = true))
        assertContentEquals(byteArrayOf(0, 0, 0, -1, -1, -1, -1, -1), thumb)
        assertTrue(Core.undo())
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals(0, Core.pick(0, 0))
        assertFalse(Core.editNode(0, NodeAction.ApplyMask))
        assertTrue(Core.clearLayer())
        assertEquals(red, Core.pick(0, 0))
        assertContentEquals(intArrayOf(-1, -1), pixels(mask = true))
    }

    @Test
    fun togglingInvertingRemovingAndApplyingPreserveSeparateHistory() {
        colorLayer()
        assertTrue(Core.fill(0, 0, 0xff808080.toInt()))
        assertEquals(0x80ff0000.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(0, NodeAction.EnableMask, 0))
        assertFalse(Core.fill(0, 0, black))
        assertFalse(Core.editNode(0, NodeAction.ApplyMask))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.editNode(0, NodeAction.EnableMask, 1))
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        assertEquals(0x7fff0000, Core.pick(0, 0))
        assertTrue(Core.editNode(0, NodeAction.RemoveMask))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.undo())
        val revision = Core.info().revision
        assertTrue(Core.selectLayer(0))
        assertFalse(Core.info().layers.single().node.maskSelected)
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertEquals(revision, Core.info().revision)
        assertTrue(Core.editNode(0, NodeAction.ApplyMask))
        assertFalse(Core.info().layers.single().node.hasMask)
        assertContentEquals(IntArray(2) { 0x7fff0000 }, pixels())
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(red, red), pixels())
        assertTrue(Core.info().layers.single().node.maskSelected)
        assertTrue(Core.redo())
        assertFalse(Core.info().layers.single().node.hasMask)
    }

    @Test
    fun maskFollowsCanvasEditsAndDuplicateAndClipsAnUpperLayer() {
        colorLayer()
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.fill(0, 0, black))
        assertTrue(Core.deselect())
        assertTrue(Core.rotateCanvas(true))
        assertTrue(Core.resizeImage(1, 4, true))
        assertTrue(Core.cropCanvas(0, 1, 1, 2))
        assertTrue(Core.resizeCanvas(2, 2, 1, 0))
        assertContentEquals(intArrayOf(-1, black, -1, -1), pixels(true))
        assertTrue(Core.duplicateLayer(0, "Copy"))
        assertTrue(Core.editNode(1, NodeAction.ClearMask))
        assertContentEquals(IntArray(4) { -1 }, pixels(true, 1))
        assertContentEquals(intArrayOf(-1, black, -1, -1), pixels(true))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.editNode(1, NodeAction.SetAlpha, LayerAlpha.Clip.code))
        assertEquals(0, Core.pick(1, 0))
        assertEquals(red, Core.pick(1, 1))
        assertTrue(Core.editNode(1, NodeAction.Group, name = "Group"))
        assertFalse(Core.editNode(2, NodeAction.AddMask))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.editNode(1, NodeAction.RemoveMask))
    }

    @Test
    fun liveAndSampledMasksCrossTileEdgesAndMatchMergedGroupsUnderAdjustments() {
        val w = 195
        val h = 73
        fun frame() = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }
        val filters = if (Core.hasKritaBrushes()) {
            listOf(LayerAdjustment.Gaussian, LayerAdjustment.ColorToAlpha)
        } else listOf(LayerAdjustment.Invert, LayerAdjustment.Gaussian)
        for (filter in filters) {
            assertTrue(Core.newDocument(w, h, 0))
            assertTrue(Core.fill(0, 0, red))
            assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
            assertTrue(Core.editNode(1, NodeAction.AddAdjustment, filter.encode()))
            assertTrue(Core.editNode(0, NodeAction.AddMask))
            val original = frame()
            assertTrue(Core.beginStroke(127.5f, 63.5f, 1f, black, 18f, Core.ROUND))
            val live = frame()
            assertFalse(live.contentEquals(original))
            assertTrue(Core.endStroke())
            assertContentEquals(live, frame())
            assertContentEquals(live, Core.renderTransformPreview(w, h, 0f, 0f, 1f, 1f, 0f, true))
            assertContentEquals(IntArray(w * h) { red }, pixels())
            assertTrue(Core.editNode(2, NodeAction.FlattenGroup))
            assertContentEquals(live, frame())
            assertTrue(Core.undo())
            assertContentEquals(live, frame())
            assertTrue(Core.undo())
            assertContentEquals(original, frame())
        }
    }

    @Test
    fun canvasPaddingRevealsOnlyNewPixelsAndClearRespectsSelection() {
        val layer = LayerInfo(0, "Paint", true, 255, node = LayerNode(maskEnabled = true))
        val ink = IntArray(128) { red }
        assertTrue(Core.replaceDocument(128, 1, listOf(layer), arrayOf(ink), 0, arrayOf(IntArray(128))))
        assertTrue(Core.resizeCanvas(128, 3, 0, 1))
        assertContentEquals(IntArray(384) { if (it in 128..255) 0 else -1 }, pixels(true))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertTrue(Core.setSelection(63, 1, 2, 1))
        assertTrue(Core.clearLayer())
        assertEquals(red, Core.pick(63, 1))
        assertEquals(red, Core.pick(64, 1))
        assertEquals(0, Core.pick(65, 1))
        assertTrue(Core.editNode(0, NodeAction.ClearMask))
        assertEquals(red, Core.pick(65, 1))
    }

    @Test
    fun missingOrMismatchedPlanesCannotReplaceTheLiveDocument() {
        colorLayer()
        val before = Core.info()
        val paint = arrayOf(intArrayOf(red, red))
        assertFalse(Core.replaceDocument(2, 1, before.layers, paint, 0))
        assertFalse(Core.replaceDocument(2, 1, before.layers, paint, 0, arrayOf(intArrayOf(black))))
        val plain = listOf(before.layers.single().copy(node = LayerNode()))
        assertFalse(Core.replaceDocument(2, 1, plain, paint, 0, arrayOf(intArrayOf(-1, black))))
        assertEquals(before, Core.info())
        assertEquals(red, Core.pick(0, 0))
    }
}
