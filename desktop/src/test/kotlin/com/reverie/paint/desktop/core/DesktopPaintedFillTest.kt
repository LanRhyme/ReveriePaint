// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment.Balance
import com.reverie.paint.document.LayerAdjustment.Invert
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.NodeAction.*
import com.reverie.paint.model.TypographyConfig
import kotlin.test.*

class DesktopPaintedFillTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val cyan = 0xff00ffff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun create(width: Int = 5) {
        assertTrue(Core.newDocument(width, 1, 0))
        assertTrue(Core.editNode(0, AddFill, red, "Solid"))
        assertEquals(LayerKind.Fill, Core.info().layers[1].node.kind)
    }

    private fun pixels(index: Int = 1) =
        IntArray(Core.info().width).also { assertTrue(Core.readLayer(index, it)) }

    private fun frame() = ByteArray(Core.info().width * 4).also { assertTrue(Core.renderFrame(it)) }

    private fun LayerInfo.painted(origin: Int = red) =
        copy(node = node.copy(kind = LayerKind.PaintedFill), paintedFillColor = origin)

    @Test fun firstStrokeAndEraserShareTheFillIdentityAndUndoRestoresTheSolid() {
        create()
        assertTrue(Core.setLayerColorLabel(1, 5))
        val before = Core.info()
        assertTrue(Core.beginStroke(2.5f, .5f, 1f, blue, 3f, Core.ROUND))
        assertEquals(blue, Core.pick(2, 0))
        // History is temporarily unavailable during a live stroke.
        assertEquals(before.copy(undoCount = 0), Core.info())
        assertTrue(Core.endStroke())
        val painted = Core.info()
        val ink = pixels()
        assertEquals(before.layers[1].painted(), painted.layers[1])
        assertEquals(before.undoCount + 1, painted.undoCount)
        assertEquals(blue, ink[2])
        assertEquals(red, ink[0])
        assertTrue(Core.beginStroke(2.5f, .5f, 1f, -1, 3f, Core.ERASER))
        assertTrue(Core.endStroke())
        assertEquals(0, pixels()[2] ushr 24)
        assertEquals(painted.layers, Core.info().layers)
        assertTrue(Core.undo())
        assertContentEquals(ink, pixels())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 2), Core.info())
        assertContentEquals(IntArray(5) { red }, pixels())
        assertTrue(Core.redo())
        assertContentEquals(ink, pixels())
        assertTrue(Core.redo())
        assertEquals(0, pixels()[2] ushr 24)
    }

    @Test fun canceledPreviewsAndIdenticalWritesKeepTheSolidAndRedoAcrossATileBoundary() {
        create(67)
        assertTrue(Core.setSelection(62, 0, 4, 1))
        assertTrue(Core.beginFillPreview(64, 0, blue, 10, 0, 0, 0, 0, 1f))
        assertEquals(blue, Core.pick(64, 0))
        assertEquals(red, Core.pick(66, 0))
        val preview = frame()
        assertTrue(Core.commitFillPreview())
        val committed = Core.info()
        assertEquals(LayerKind.PaintedFill, committed.layers[1].node.kind)
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        val solid = Core.info()
        assertEquals(LayerKind.Fill, solid.layers[1].node.kind)
        assertTrue(Core.beginFillPreview(64, 0, blue, 10, 0, 0, 0, 0, 1f))
        assertTrue(Core.cancelFillPreview())
        assertTrue(Core.beginStroke(64.5f, .5f, 1f, blue, 7f, Core.ROUND))
        Core.cancelStroke()
        assertTrue(Core.beginStroke(64.5f, .5f, 1f, red, 7f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertTrue(Core.fill(64, 0, red))
        assertTrue(Core.applyPixelFilter(1, Balance.encode()))
        assertTrue(Core.applyTransform(0f, 0f, 1f, 1f, 0f, true))
        assertEquals(solid, Core.info())
        assertContentEquals(IntArray(67) { red }, pixels())
        assertTrue(Core.redo())
        assertEquals(committed, Core.info())
        assertContentEquals(IntArray(67) { if (it in 62..65) blue else red }, pixels())
    }

    @Test fun copyAndCutInsertPaintSiblingsButOnlyCutChangesTheSourceFill() {
        for (cut in listOf(false, true)) {
            create()
            assertTrue(Core.editNode(1, Group, name = "Folder"))
            assertTrue(Core.selectLayer(1))
            assertTrue(Core.setLayerOpacity(1, 125))
            assertTrue(Core.setLayerBlendMode(1, "multiply"))
            assertTrue(Core.setSelection(1, 0, 3, 1))
            assertTrue(Core.setSelection(2, 0, 1, 1, 2))
            val before = Core.info()
            val source = before.layers[1]
            assertContentEquals(intArrayOf(red, 0, red), IntArray(3).also { assertTrue(Core.copySelection(it)) })
            assertTrue(Core.copySelectionToNewLayer(cut, "Piece"))
            val after = Core.info()
            assertEquals(before.undoCount + 1, after.undoCount)
            assertNull(after.selection)
            assertEquals(2, after.active)
            assertEquals(LayerKind.Paint, after.layers[2].node.kind)
            assertEquals(1, after.layers[2].node.depth)
            assertEquals(if (cut) source.painted() else source, after.layers[1])
            assertContentEquals(intArrayOf(0, red, 0, red, 0), pixels(2))
            val remainder = if (cut) intArrayOf(red, 0, red, 0, red) else IntArray(5) { red }
            assertContentEquals(remainder, pixels())
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(IntArray(5) { red }, pixels())
            assertContentEquals(intArrayOf(red, 0, red), IntArray(3).also { assertTrue(Core.copySelection(it)) })
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            assertContentEquals(remainder, pixels())
        }
    }

    @Test fun filterPreviewAndCommitRespectSelectionAndOnlyConvertChangedPlanes() {
        create()
        assertTrue(Core.editNode(1, AddFill, 0, "Transparent"))
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.setSelection(1, 0, 2, 1))
        val before = Core.info()
        val targets = intArrayOf(1, 2)
        val code = Invert.encode()
        val preview = assertNotNull(Core.renderPixelFilterPreview(5, 1, targets, code))
        assertContentEquals(preview, Core.renderPixelFilterPreview(5, 1, 1, code))
        assertContentEquals(frame(), Core.renderPixelFilterPreview(5, 1, targets, code, original = true))
        assertEquals(before, Core.info())
        assertTrue(Core.applyPixelFilter(targets, code))
        val after = Core.info()
        assertEquals(before.undoCount + 1, after.undoCount)
        assertEquals(before.selection, after.selection)
        assertEquals(before.active, after.active)
        assertEquals(before.layers[1].painted(), after.layers[1])
        assertEquals(before.layers[2], after.layers[2])
        assertContentEquals(intArrayOf(red, cyan, cyan, red, red), pixels())
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.applyPixelFilter(1, code))
        assertContentEquals(IntArray(5) { red }, pixels())
        assertEquals(after.layers, Core.info().layers)
    }

    @Test fun batchTransformMovesBothPlanesAndUndoRestoresFillMetadataAndPixels() {
        create()
        assertTrue(Core.importLayer("Mark", intArrayOf(blue), 1, 1, 1, 0))
        val before = Core.info()
        val targets = intArrayOf(1, 2)
        val bounds = assertNotNull(Core.transformBounds(targets))
        assertContentEquals(intArrayOf(0, 0, 5, 1), bounds)
        val preview = assertNotNull(Core.renderLayersTransform(5, 1, targets, bounds, 1f, 0f, 1f, 1f, 0f, true))
        assertEquals(before, Core.info())
        assertTrue(Core.applyLayersTransform(targets, bounds, 1f, 0f, 1f, 1f, 0f, true))
        val after = Core.info()
        assertEquals(before.undoCount + 1, after.undoCount)
        assertEquals(before.layers[1].painted(0), after.layers[1])
        assertEquals(before.layers[2], after.layers[2])
        assertContentEquals(intArrayOf(0, red, red, red, red), pixels())
        assertContentEquals(intArrayOf(0, 0, blue, 0, 0), pixels(2))
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(IntArray(5) { red }, pixels())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.applyTransform(-1f, 0f, 1f, 1f, 0f, true))
        assertContentEquals(intArrayOf(red, red, red, red, 0), pixels())
    }

    @Test fun indexedEditsPreserveFocusAndReplacingTheFillDiscardsEditedPixelsInOneStep() {
        create()
        assertTrue(Core.selectLayer(0))
        val before = Core.info()
        assertTrue(Core.flipLayerAt(1, true))
        assertEquals(before, Core.info())
        assertTrue(Core.clearLayerAt(1))
        val cleared = Core.info()
        assertEquals(0, cleared.active)
        assertEquals(before.layers[1].painted(0), cleared.layers[1])
        assertContentEquals(IntArray(5), pixels())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.editNode(1, SetFill, red))
        assertEquals(before.layers, Core.info().layers)
        assertContentEquals(IntArray(5) { red }, pixels())
        assertTrue(Core.undo())
        assertEquals(cleared.copy(redoCount = 1), Core.info())
        assertContentEquals(IntArray(5), pixels())
    }

    @Test fun alphaLockFollowsTheFillAcrossBrushAndPatternChanges() {
        create(3)
        val partial = 0x40ff0000
        assertTrue(Core.editNode(1, SetFill, partial))
        assertTrue(Core.setLayerAlphaLocked(1, true))
        val solid = Core.info()
        fun dab() {
            val before = Core.info()
            assertFalse(Core.clearLayer())
            assertFalse(Core.beginStroke(1.5f, .5f, 1f, -1, 10f, Core.ERASER))
            assertEquals(before, Core.info())
            assertTrue(Core.beginStroke(1.5f, .5f, 1f, 0x800000ff.toInt(), 10f, Core.ROUND))
            assertTrue(Core.endStroke())
            assertTrue(Core.info().layers[1].alphaLocked)
        }
        dab()
        assertEquals(LayerKind.PaintedFill, Core.info().layers[1].node.kind)
        assertContentEquals(IntArray(3) { 0x407f0080 }, pixels())
        assertTrue(Core.undo())
        assertEquals(solid.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())

        val tile = intArrayOf(0, partial, red)
        assertTrue(Core.setFillLayerPattern(1, 3, 1, tile))
        assertContentEquals(tile, pixels())
        dab()
        assertContentEquals(intArrayOf(0, 0x407f0080, 0xff7f0080.toInt()), pixels())
        assertTrue(Core.undo())
        assertContentEquals(tile, pixels())
        assertTrue(Core.setLayerAlphaLocked(1, false))
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(3), pixels())
    }

    @Test fun fillEditsDoNotEnablePaintOnlyActionsOrOverrideGroupLocksOrPatternProtection() {
        create()
        fun paintOnlyActionsStayDisabled() {
            val before = Core.info()
            val id = before.layers[1].id
            assertFalse(Core.editNode(1, Clone))
            assertFalse(Core.setReferenceLayer(id, true))
            assertFalse(Core.mergeDown(1))
            val text = listOf(TypographyConfig(text = "T"))
            assertFalse(Core.commitTextLayer(before.revision, id, "Text", pixels(), text))
            assertEquals(before, Core.info())
        }
        fun pixelEditsStayDisabled() {
            val before = Core.info()
            assertFalse(Core.beginStroke(2.5f, .5f, 1f, blue, 3f, Core.ROUND))
            assertFalse(Core.fill(2, 0, blue))
            assertFalse(Core.copySelectionToNewLayer(true, "Cut"))
            assertNull(Core.transformBounds(intArrayOf(1)))
            assertFalse(Core.applyPixelFilter(1, Invert.encode()))
            assertEquals(before, Core.info())
        }
        paintOnlyActionsStayDisabled()
        assertTrue(Core.setSelection(1, 0, 3, 1))
        assertTrue(Core.fill(2, 0, blue))
        assertContentEquals(intArrayOf(red, blue, blue, blue, red), pixels())
        paintOnlyActionsStayDisabled()
        assertTrue(Core.editNode(1, Group, name = "Locked"))
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.editNode(1, AddMask))
        pixelEditsStayDisabled()
        assertTrue(Core.setLayerLocked(2, false))
        importPatternGenerator(5, 1)
        assertFalse(Core.setLayerAlphaLocked(1, true))
        assertTrue(Core.setFillLayerPattern(1, 2, 1, intArrayOf(red, blue)))
        pixelEditsStayDisabled()
        assertTrue(Core.editNode(1, AddMask))
        assertTrue(Core.info().layers[1].node.maskSelected)
        assertContentEquals(intArrayOf(red, blue, red, blue, red), pixels())
    }
}
