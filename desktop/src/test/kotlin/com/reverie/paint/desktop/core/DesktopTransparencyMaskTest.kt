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

    @Test
    fun importingAnActiveMaskRestoresTheTargetAndRejectsStraySelectionFlagsAtomically() {
        fun replace(active: Int, enabled: Boolean?) = Core.replaceDocument(
            2, 1,
            listOf(
                LayerInfo(0, "Top", true, 255, node = LayerNode(maskEnabled = enabled, maskSelected = true)),
                LayerInfo(1, "Other", true, 255),
            ),
            arrayOf(intArrayOf(red, red), IntArray(2)), active,
            arrayOf(if (enabled != null) intArrayOf(-1, -1) else null, null),
        )
        assertTrue(replace(0, true))
        val before = Core.info()
        assertTrue(before.layers.first().node.maskSelected)
        assertFalse(replace(1, true))
        assertFalse(replace(0, null))
        assertEquals(before, Core.info())
        assertTrue(Core.fill(0, 0, black))
        assertContentEquals(intArrayOf(red, red), pixels())
        assertContentEquals(intArrayOf(black, black), pixels(mask = true))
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
        assertTrue(Core.editNode(2, NodeAction.AddMask))
        assertTrue(Core.info().layers[2].node.maskSelected)
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.editNode(2, NodeAction.RemoveMask))
        assertFalse(Core.editNode(1, NodeAction.RemoveMask))
    }

    @Test
    fun liveAndSampledMasksCrossTileEdgesAndMatchMergedGroupsUnderAdjustments() {
        val w = 195
        val h = 73
        fun frame() = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }
        val filters = listOf(LayerAdjustment.Invert, LayerAdjustment.Gaussian, LayerAdjustment.ColorToAlpha)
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
    fun canvasFlipMovesHiddenLockedPixelsAndDisabledMaskTogetherOutsideSelection() {
        val paper = LayerInfo(0, "Paper", true, 255, locked = true, isBackground = true)
        val layer = LayerInfo(1, "Ink", false, 200, alphaLocked = true, node = LayerNode(maskEnabled = false))
        val base = intArrayOf(red, black, -1, -1, red, black)
        val ink = intArrayOf(0, red, 0, 0x804080c0.toInt(), 0, black)
        val mask = intArrayOf(black, -1, -1, black, black, -1)
        assertTrue(Core.replaceDocument(3, 2, listOf(paper, layer), arrayOf(base, ink), 1, arrayOf(null, mask)))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val before = Core.info()
        fun checkPlanes(vararg order: Int) {
            val doc = Core.info()
            assertEquals(before.layers, doc.layers)
            assertEquals(before.active, doc.active)
            assertEquals(before.selection, doc.selection)
            assertEquals(before.storedSelectionRevision, doc.storedSelectionRevision)
            fun reorder(src: IntArray) = IntArray(order.size) { src[order[it]] }
            assertContentEquals(reorder(base), pixels())
            assertContentEquals(reorder(ink), pixels(index = 1))
            assertContentEquals(reorder(mask), pixels(mask = true, index = 1))
        }
        assertTrue(Core.flipCanvas(horizontal = true))
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        checkPlanes(2, 1, 0, 5, 4, 3)
        assertTrue(Core.undo())
        checkPlanes(0, 1, 2, 3, 4, 5)
        assertTrue(Core.redo())
        checkPlanes(2, 1, 0, 5, 4, 3)
        assertTrue(Core.flipCanvas(horizontal = false))
        checkPlanes(5, 4, 3, 2, 1, 0)
    }

    @Test
    fun canvasFlipRebindsCloneAndRefusesAnUnfinishedStroke() {
        val layer = LayerInfo(0, "Ink", true, 255)
        val ink = intArrayOf(red, 0, 0, black)
        assertTrue(Core.replaceDocument(2, 2, listOf(layer), arrayOf(ink), 0))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, black, 8f, Core.ROUND))
        assertFalse(Core.flipCanvas(horizontal = false))
        Core.cancelStroke()
        assertTrue(Core.editNode(0, NodeAction.Clone, name = "Copy"))
        assertTrue(Core.setLayerVisible(0, false))
        assertTrue(Core.flipCanvas(horizontal = false))
        assertEquals(red, Core.pick(0, 1))
        assertEquals(black, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(red, Core.pick(0, 0))
    }

    @Test
    fun invertedMaskKeepsItsBlackPaddingThroughDuplicateAndUndoUntilCleared() {
        colorLayer()
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        assertTrue(Core.duplicateLayer(0, "Copy"))
        assertTrue(Core.editNode(1, NodeAction.ClearMask))
        assertTrue(Core.resizeCanvas(4, 1, 1, 0))
        assertContentEquals(IntArray(4) { black }, pixels(mask = true))
        assertContentEquals(IntArray(4) { -1 }, pixels(mask = true, index = 1))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertTrue(Core.resizeCanvas(4, 1, 1, 0))
        assertContentEquals(IntArray(4) { black }, pixels(mask = true, index = 1))
        assertContentEquals(intArrayOf(0, red, red, 0), pixels(index = 1))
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
    fun clearingAnAlreadyWhiteMaskPreservesRedoAndSelection() {
        colorLayer()
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        val inverted = Core.info()
        assertTrue(Core.undo())
        val before = Core.info()
        val selection = Core.selectionRevision()
        assertTrue(before.canRedo)
        assertTrue(Core.editNode(0, NodeAction.ClearMask))
        assertEquals(before, Core.info())
        assertEquals(selection, Core.selectionRevision())
        assertContentEquals(intArrayOf(-1, -1), pixels(mask = true))
        assertTrue(Core.redo())
        assertEquals(inverted, Core.info())
        assertContentEquals(intArrayOf(black, black), pixels(mask = true))
        assertContentEquals(intArrayOf(red, red), pixels())
    }

    @Test
    fun clearingFindsTheLastMaskPixelBeyondTheSelectionAndIsUndoable() {
        val layer = LayerInfo(0, "Paint", true, 255, node = LayerNode(maskEnabled = true))
        val ink = IntArray(65 * 2) { red }
        val white = IntArray(ink.size) { -1 }
        val mask = white.copyOf().apply { this[lastIndex] = black }
        assertTrue(Core.replaceDocument(65, 2, listOf(layer), arrayOf(ink), 0, arrayOf(mask)))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val before = Core.info()
        assertTrue(Core.editNode(0, NodeAction.ClearMask))
        val cleared = Core.info()
        assertEquals(before.undoCount + 1, cleared.undoCount)
        assertEquals(before.selection, cleared.selection)
        assertContentEquals(white, pixels(mask = true))
        assertTrue(Core.editNode(0, NodeAction.ClearMask))
        assertEquals(cleared, Core.info())
        assertTrue(Core.undo())
        assertContentEquals(mask, pixels(mask = true))
        assertContentEquals(ink, pixels())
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
