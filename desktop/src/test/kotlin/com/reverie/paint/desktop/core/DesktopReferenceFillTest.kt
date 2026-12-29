// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopReferenceFillTest {
    private val paint = LayerInfo(0, "Paint", true, 255)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun preview(tolerance: Int = 1, sampling: Int = 0) =
        Core.beginFillPreview(2, 3, red, tolerance, sampling, 0, 0, 0, 1f)

    @Test fun referenceFollowsItsOwnLayerAndDuplicatesHaveIndependentIdentities() {
        assertTrue(Core.newDocument(16, 8))
        val paper = Core.info().layers.first()
        assertTrue(paper.isBackground)
        assertFalse(Core.setReferenceLayer(paper.id, true))
        assertTrue(Core.newDocument(16, 8, 0))
        val first = Core.info().layers.single()
        assertFalse(first.isBackground)
        assertFalse(Core.setReferenceLayer(paper.id, true))
        assertFalse(Core.setReferenceLayer(first.id, false))
        assertTrue(Core.setReferenceLayer(first.id, true))
        val marked = Core.info()
        assertNotNull(marked.layers.single().uuid)
        assertTrue(Core.setReferenceLayer(first.id, true))
        assertEquals(marked, Core.info())
        assertTrue(Core.duplicateLayer(0, "Second"))
        val second = Core.info().layers.last()
        assertFalse(second.isReference)
        assertNull(second.uuid)
        assertTrue(Core.setReferenceLayer(second.id, true))
        val movedMark = Core.info()
        assertEquals(second.id, movedMark.layers.single { it.isReference }.id)
        assertNotEquals(marked.layers.single().uuid, movedMark.layers.last().uuid)
        assertTrue(Core.undo())
        assertEquals(first.id, Core.info().layers.single { it.isReference }.id)
        assertTrue(Core.redo())
        assertTrue(Core.moveLayer(1, 0))
        assertEquals(movedMark.layers.last(), Core.info().layers.first())
        assertTrue(Core.removeLayer(0))
        assertFalse(Core.info().layers.any { it.isReference })
        assertTrue(Core.undo())
        assertEquals(movedMark.layers.last(), Core.info().layers.first())
        assertTrue(Core.setReferenceLayer(second.id, false))
        assertFalse(Core.info().layers.any { it.isReference })
    }

    @Test fun replacementRejectsConflictingIdentitiesAndNonPaintReferencesAtomically() {
        val line = paint.copy(isReference = true, uuid = "line-🌈")
        val second = paint.copy(uuid = "paint")
        fun open(a: LayerInfo, b: LayerInfo) =
            Core.replaceDocument(1, 1, listOf(a, b), arrayOf(intArrayOf(red), intArrayOf(blue)), 1)
        assertTrue(open(line, second))
        val saved = Core.info()
        assertEquals(line.copy(id = saved.layers[0].id), saved.layers.first())
        assertFalse(open(line, second.copy(isReference = true)))
        assertFalse(open(line.copy(isBackground = true), second))
        assertFalse(open(line, second.copy(uuid = line.uuid)))
        assertFalse(open(line, second.copy(uuid = "")))
        val fill = LayerNode(LayerKind.Fill, argument = red)
        assertFalse(Core.replaceDocument(
            1, 1, listOf(line.copy(node = fill), second), arrayOf(intArrayOf(), intArrayOf(0)), 1,
        ))
        assertEquals(saved, Core.info())
        assertTrue(Core.editNode(1, NodeAction.AddFill, red, "Flat"))
        val flat = Core.info().layers.last()
        assertEquals(LayerKind.Fill, flat.node.kind)
        assertFalse(Core.setReferenceLayer(flat.id, true))
    }

    @Test fun samplingIgnoresReferenceVisibilityOpacityAndLocksAndNeverFallsBack() {
        val line = paint.copy(visible = false, locked = true, opacity = 0, isReference = true)
        val pixels = IntArray(24 * 12) { if (it % 24 in 10..13) 0x800000ff.toInt() else 0 }
        assertTrue(Core.replaceDocument(
            24, 12, listOf(line, paint, paint), arrayOf(pixels, IntArray(288), IntArray(288) { black }), 1,
        ))
        val id = assertNotNull(Core.info().layers.first().uuid)
        assertEquals(0, Core.pickColor(11, 3, 0))
        assertEquals(black, Core.pickColor(11, 3, 1))
        assertEquals(blue, Core.pickColor(11, 3, 2))
        assertEquals(0, Core.pickColor(11, 3, 3))
        assertEquals(0, Core.pickColor(-1, 0, 2))
        assertTrue(Core.selectContiguousAt(2, 3, 5, 2, closeGap = 0))
        assertEquals(10, Core.info().selection?.width)
        assertTrue(Core.selectSimilarAt(11, 3, 5, 2))
        assertEquals(SelectionRect(10, 0, 4, 12), Core.info().selection)
        assertTrue(Core.deselect())
        assertTrue(Core.setLayerVisible(2, false))
        assertTrue(preview(sampling = 2))
        assertEquals(red, Core.pick(2, 3))
        assertEquals(0, Core.pick(11, 3))
        assertEquals(0, Core.pick(20, 3))
        assertTrue(Core.commitFillPreview())
        assertTrue(Core.setReferenceLayer(Core.info().layers[0].id, false))
        val snapshot = Core.info()
        assertEquals(id, snapshot.layers.first().uuid)
        assertFalse(preview(sampling = 2))
        assertFalse(Core.selectSimilarAt(11, 3, 5, 2))
        assertFalse(Core.selectContiguousAt(11, 3, 5, 2))
        assertEquals(0, Core.pickColor(11, 3, 2))
        assertEquals(snapshot, Core.info())
    }

    @Test fun previewRecalculatesFromTheOriginalCompositeAndMakesAtMostOneUndoStep() {
        val gray = 0xff606060.toInt()
        val colors = IntArray(20 * 12) { if (it % 20 < 10) black else gray }
        assertTrue(Core.replaceDocument(20, 12, listOf(paint), arrayOf(colors), 0))
        val original = Core.info()
        assertTrue(preview(sampling = 1))
        assertEquals(red, Core.pick(2, 3))
        assertEquals(gray, Core.pick(16, 5))
        assertFalse(Core.endStroke())
        assertFalse(Core.updateFillPreview(-1))
        assertFalse(Core.removeLayer(0))
        assertFalse(Core.setLayerOpacity(0, 12))
        assertFalse(Core.deselect())
        assertTrue(Core.updateFillPreview(60))
        assertEquals(red, Core.pick(16, 5))
        assertTrue(Core.updateFillPreview(1))
        assertEquals(gray, Core.pick(16, 5))
        assertTrue(Core.cancelFillPreview())
        assertEquals(original, Core.info())
        assertEquals(black, Core.pick(2, 3))
        assertTrue(preview())
        assertTrue(Core.updateFillPreview(60))
        assertTrue(Core.commitFillPreview())
        assertFalse(Core.commitFillPreview())
        assertEquals(1, Core.info().undoCount)
        assertEquals(red, Core.pick(16, 5))
        assertTrue(Core.undo())
        assertEquals(gray, Core.pick(16, 5))
        assertEquals(black, Core.pick(2, 3))
        assertTrue(Core.redo())
        assertEquals(red, Core.pick(16, 5))
        assertTrue(preview())
        assertTrue(Core.newDocument(8, 8, 0))
        assertFalse(Core.cancelFillPreview())
        assertFalse(Core.updateFillPreview(42))
        assertEquals(0, Core.pick(2, 3))
    }

    @Test fun patternKeepsCanvasPhaseTileAlphaAndSoftClipAcrossUndo() {
        val mask = ByteArray(16 * 12) { if (it % 16 < 2) 0 else if (it % 16 == 2) -128 else -1 }
        assertTrue(Core.replaceDocument(
            16, 12, listOf(paint), arrayOf(IntArray(mask.size)), 0,
            selections = listOf(StoredSelectionInfo("s", "Clip")), selectionMasks = arrayOf(mask),
        ))
        assertTrue(Core.loadSelection("s", 0))
        val tile = intArrayOf(red, 0, blue, -1)
        assertFalse(Core.beginFillPreview(0, 0, blue, 10, 0, 0, 0, 0, 1f))
        assertTrue(Core.beginFillPreview(3, 3, red, 10, 0, 0, 0, 0, .5f, "normal", tile, 2, 2))
        tile.fill(0)
        assertTrue(Core.updateFillPreview(20))
        assertEquals(0, Core.pick(1, 3))
        assertEquals(0x400000ff, Core.pick(2, 3))
        assertEquals(0x80ffffff.toInt(), Core.pick(3, 3))
        assertEquals(0x80ff0000.toInt(), Core.pick(4, 4))
        assertEquals(0, Core.pick(5, 4))
        assertTrue(Core.commitFillPreview())
        assertEquals(0x400000ff, Core.pick(2, 3))
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(2, 3))
        assertNotNull(Core.info().selection)
    }

    @Test fun blendMaskAndAlphaLockOnlyAffectEditablePixels() {
        assertTrue(Core.newDocument(12, 12, 0))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertTrue(Core.floodFillAt(3, 4, red, 10, 0, 0, 0, 0, 1f))
        assertEquals(0, Core.pick(3, 4))
        assertEquals(1, Core.info().undoCount)
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(Core.fill(3, 4, red))
        assertTrue(Core.floodFillAt(3, 4, blue, 10, 0, 0, 0, 0, 1f, "multiply"))
        assertEquals(black, Core.pick(3, 4))
        assertTrue(Core.editNode(0, NodeAction.AddMask, 1))
        assertTrue(Core.floodFillAt(3, 4, 0xff808080.toInt(), 10, 0, 0, 0, 0, 1f))
        assertEquals(0xff808080.toInt(), Core.pickColor(3, 4, 0))
        assertEquals(0x80000000.toInt(), Core.pick(3, 4))
    }

    @Test fun bucketGrowthUsesKritasRoundedFootprintBeforeFeathering() {
        val w = 15
        val center = 7 * w + 7
        val walls = IntArray(w * w) { if (it == center) 0 else black }
        assertTrue(Core.replaceDocument(w, w, listOf(paint, paint), arrayOf(walls, IntArray(w * w)), 1))
        assertTrue(Core.floodFillAt(7, 7, blue, 8, 1, 1, 0, 0, 1f))
        val pixels = IntArray(w * w).also { assertTrue(Core.readLayer(1, it)) }
        // A one-pixel grow reaches the four diagonal neighbors of an isolated point.
        for (y in 0 until w) for (x in 0 until w) {
            assertEquals(if (x in 6..8 && y in 6..8) blue else 0, pixels[y * w + x], "($x, $y)")
        }
    }

    @Test fun bucketFeatherUsesTheSameGaussianRampAsEnclosureAndSurvivesUndo() {
        val w = 23
        val walls = IntArray(w * w) { if (it % w in 6..16 && it / w in 6..16) 0 else black }
        val clear = IntArray(w * w)
        assertTrue(Core.replaceDocument(w, w, listOf(paint, paint), arrayOf(walls, clear), 1))
        fun pixels() = IntArray(w * w).also { assertTrue(Core.readLayer(1, it)) }
        assertTrue(Core.beginFillPreview(11, 11, red, 8, 1, 0, 2, 0, 1f))
        val preview = IntArray(w * w).also { assertTrue(Core.render(it)) }
        assertTrue(Core.updateFillPreview(100))
        assertTrue(Core.updateFillPreview(8))
        assertTrue(Core.commitFillPreview())
        assertContentEquals(preview, IntArray(w * w).also { assertTrue(Core.render(it)) })
        val filled = pixels()
        val expected = listOf(0, 39, 95, 160, 216, 255)
        assertEquals(expected, (3..8).map { filled[11 * w + it] ushr 24 })
        assertEquals(expected, (3..8).map { filled[it * w + 11] ushr 24 })
        assertEquals(100, filled[6 * w + 6] ushr 24)
        assertTrue(Core.undo())
        assertContentEquals(clear, pixels())
        assertTrue(Core.redo())
        assertContentEquals(filled, pixels())
    }

    @Test fun gapGrowShrinkAndFeatherApplyToTheProjectionBeforeSelectionClipping() {
        val w = 48
        val lines = IntArray(w * w) { if (it % w == 24 && it / w != 24) black else 0 }
        assertTrue(Core.replaceDocument(
            w, w, listOf(paint, paint), arrayOf(lines, IntArray(w * w)), 1,
        ))
        assertTrue(Core.floodFillAt(8, 16, blue, 16, 1, 0, 0, 0, 1f))
        assertEquals(blue, Core.pick(34, 16))
        assertTrue(Core.undo())
        assertTrue(Core.floodFillAt(8, 16, blue, 16, 1, 0, 0, 4, 1f))
        assertEquals(0, Core.pick(34, 16))
        assertEquals(blue, Core.pick(23, 16))
        assertEquals(black, Core.pick(24, 16))
        assertTrue(Core.undo())
        assertTrue(Core.floodFillAt(8, 16, blue, 16, 1, -4, 0, 4, 1f))
        assertEquals(0, Core.pick(23, 16))
        assertTrue(Core.undo())
        assertTrue(Core.setSelection(8, 4, 19, 30))
        assertTrue(Core.floodFillAt(8, 16, blue, 16, 1, 5, 0, 4, 1f))
        assertEquals(blue, Core.pick(26, 16))
        assertEquals(0, Core.pick(27, 16))
        assertEquals(0, Core.pick(7, 16))
        assertTrue(Core.undo())
        assertTrue(Core.floodFillAt(8, 16, blue, 16, 1, 0, 4, 4, 1f))
        assertTrue(Core.pick(23, 16) ushr 24 in 1..254)
        assertEquals(0, Core.pick(27, 16))
    }

    @Test fun noChangeUpdatesKeepPublishedTilesAndInvalidParametersNeverAlterState() {
        assertTrue(Core.newDocument(32, 24, 0))
        val rects = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(rects))
        val old = Core.info()
        assertFalse(preview(tolerance = Int.MIN_VALUE))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 65, 0, 0, 1f))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 0, 33, 0, 1f))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 0, 0, -1, 1f))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 0, 0, 0, Float.NaN))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 0, 0, 0, 1f, "missing"))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 0, 0, 0, 1f, "normal", intArrayOf(red), 2, 2))
        assertFalse(Core.beginFillPreview(2, 3, red, 1, 0, 0, 0, 0, 1f, "normal", IntArray(2049), 2049, 1))
        assertEquals(old, Core.info())
        assertTrue(preview())
        assertFalse(Core.readLayer(0, IntArray(32 * 24)))
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(Core.updateFillPreview(35))
        assertEquals(0, Core.beginRenderTiles(rects))
        assertTrue(Core.cancelFillPreview())
        assertEquals(1, Core.beginRenderTiles(rects))
        assertEquals(old, Core.info())
        assertEquals(0, Core.pick(2, 3))
    }

    @Test fun staircaseBoundaryHasTheSameSubpixelRampAsKrita() {
        val w = 24
        val line = IntArray(w * w) { if (it / w < 5 + it % w / 4) -1 else 0 }
        assertTrue(Core.replaceDocument(w, w, listOf(paint, paint), arrayOf(line, IntArray(w * w)), 1))
        assertTrue(Core.floodFillAt(3, 2, black, 16, 1, 0, 0, 0, 1f))
        val result = IntArray(w * w)
        assertTrue(Core.readLayer(1, result))
        assertEquals(listOf(0, 25, 76, 178, 229, 255), (5..10).map { result[6 * w + it] ushr 24 })
    }
}
