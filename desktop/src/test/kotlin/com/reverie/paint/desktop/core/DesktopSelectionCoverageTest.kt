// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.SelectionShape
import kotlin.test.*

class DesktopSelectionCoverageTest {
    private val ink = 0xff2964ab.toInt()
    private val red = 0xffee0000.toInt()
    private val paint = LayerInfo(0, "Paint", true, 255)

    @AfterTest fun close() = Core.closeDocument()

    private fun open(w: Int, h: Int, data: IntArray, vararg masks: ByteArray) {
        assertTrue(Core.replaceDocument(
            w, h, listOf(paint), arrayOf(data), 0,
            selections = masks.indices.map { StoredSelectionInfo(it.toString(), "Mask $it") },
            selectionMasks = arrayOf(*masks),
        ))
        if (masks.isNotEmpty()) assertTrue(Core.loadSelection("0", 0))
    }

    private fun read(index: Int = 0, mask: Boolean = false): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    private fun capture(id: String = "current"): ByteArray {
        if (Core.storedSelections().any { it.id == id }) assertTrue(Core.updateSelection(id))
        else assertTrue(Core.saveSelection(id, id))
        return assertNotNull(Core.storedSelectionMask(id))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun faded(value: Int) = if (value == 0) 0 else (ink and 0xffffff) or (value shl 24)
    private fun unsigned(mask: ByteArray, i: Int) = mask[i].toInt() and 255

    @Test fun grayCoverageSurvivesLoadingAndCombinesUsingAndroidOpacityRules() {
        val a = bytes(1, 0, 127, 128, 254)
        val b = bytes(0, 7, 125, 180, 32)
        open(5, 1, IntArray(5) { ink }, a, b)
        assertIs<SelectionShape.Compound>(Core.info().selection?.shape)
        assertContentEquals(a, capture())
        val thumbnail = assertNotNull(Core.storedSelectionThumbnail("0"))
        assertNotEquals(0xffd8d2c6.toInt(), thumbnail[30])
        assertEquals(0xffd8d2c6.toInt(), thumbnail[40])
        val copy = IntArray(5)
        assertTrue(Core.copySelection(copy))
        assertContentEquals(IntArray(5) { faded(unsigned(a, it)) }, copy)
        for (mode in 1..3) {
            assertTrue(Core.loadSelection("0", 0))
            assertTrue(Core.loadSelection("1", mode))
            assertContentEquals(ByteArray(5) {
                val left = unsigned(a, it)
                val right = unsigned(b, it)
                when (mode) {
                    1 -> maxOf(left, right)
                    2 -> (left * (255 - right) + 127) / 255
                    else -> minOf(left, right)
                }.toByte()
            }, capture())
        }
        assertTrue(Core.loadSelection("0", 0))
        assertTrue(Core.invertSelection())
        assertContentEquals(ByteArray(5) { (255 - unsigned(a, it)).toByte() }, capture())
        assertTrue(Core.invertSelection())
        assertContentEquals(a, capture())
    }

    @Test fun featherAndShapeSlidersAlwaysUseTheRawBaselineIncludingAfterAnEmptyResult() {
        assertTrue(Core.newDocument(5, 1, 0))
        assertTrue(Core.setSelection(2, 0, 1, 1))
        assertTrue(Core.applySelectionModifiers(0, 0, 1))
        assertContentEquals(bytes(0, 85, 85, 85, 0), capture())
        assertTrue(Core.applySelectionModifiers(0, 0, 2))
        assertContentEquals(bytes(85, 64, 51, 64, 85), capture())
        assertTrue(Core.applySelectionModifiers(1, 0, 0))
        assertContentEquals(bytes(0, 255, 255, 255, 0), capture())
        assertTrue(Core.applySelectionModifiers(-1, 0, 0))
        assertNull(Core.info().selection)
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertEquals(SelectionRect(2, 0, 1, 1), Core.info().selection)
        val before = Core.info()
        assertFalse(Core.applySelectionModifiers(Int.MIN_VALUE, 0, 0))
        assertFalse(Core.applySelectionModifiers(0, 33, 0))
        assertFalse(Core.applySelectionModifiers(0, 0, -1))
        assertEquals(before, Core.info())
        assertTrue(Core.deselect())
        assertTrue(Core.applySelectionModifiers(0, 0, 1))
        assertNull(Core.info().selection)

        assertTrue(Core.newDocument(8, 8, 0))
        assertTrue(Core.setSelection(2, 2, 3, 3))
        assertTrue(Core.setSelection(7, 7, 1, 1, 1))
        assertTrue(Core.applySelectionModifiers(0, 1, 0))
        val cross = capture()
        assertEquals(5, cross.count { it != 0.toByte() })
        assertEquals(255, unsigned(cross, 3 * 8 + 4))
        assertEquals(0, unsigned(cross, 7 * 8 + 7))
        assertTrue(Core.selectEllipse(1, 1, 6, 6))
        assertTrue(Core.applySelectionModifiers(0, 0, 2))
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertEquals(SelectionShape.Ellipse, Core.info().selection?.shape)
    }

    @Test fun standaloneAdjustmentsAccumulateAndResetTheSliderBaselineWithoutDirtyingTheFile() {
        assertTrue(Core.newDocument(31, 1, 0))
        assertFalse(Core.adjustSelection(4, 0, 0))
        assertTrue(Core.setSelection(15, 0, 1, 1))
        assertTrue(Core.applySelectionModifiers(1, 0, 0))
        val original = Core.info()
        assertEquals(SelectionRect(14, 0, 3, 1), original.selection)
        assertTrue(Core.adjustSelection(4, 0, 0))
        assertTrue(Core.adjustSelection(4, 0, 0))
        assertEquals(original.copy(undoCount = 2, selection = SelectionRect(6, 0, 19, 1)), Core.info())
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertEquals(SelectionRect(6, 0, 19, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(SelectionRect(10, 0, 11, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(original.copy(redoCount = 2), Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.adjustSelection(-4, 0, 0))
        assertEquals(original.copy(undoCount = 2), Core.info())
        assertTrue(Core.adjustSelection(-4, 0, 0))
        assertNull(Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(original.copy(undoCount = 2, redoCount = 1), Core.info())
    }

    @Test fun standaloneSmoothingRemovesSpecksAndFillsNotchesAsOneUndoStep() {
        val row = ByteArray(15) { if (it == 0 || it in 4..6 || it in 8..10) (-1).toByte() else 0 }
        open(15, 1, IntArray(15) { ink }, row)
        val original = Core.info()
        assertTrue(Core.adjustSelection(0, 1, 0))
        val smoothed = original.copy(undoCount = 1, selection = SelectionRect(4, 0, 7, 1))
        assertEquals(smoothed, Core.info())
        assertTrue(Core.undo())
        assertEquals(original.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(smoothed, Core.info())
        assertContentEquals(row, Core.storedSelectionMask("0"))
        assertContentEquals(IntArray(15) { ink }, read())
    }

    @Test fun standaloneFeatherUsesCurrentCoverageAndInvalidArgumentsKeepTheLiveAndRawMasks() {
        assertTrue(Core.newDocument(5, 1, 0))
        assertTrue(Core.setSelection(2, 0, 1, 1))
        assertTrue(Core.applySelectionModifiers(0, 0, 1))
        val before = Core.info()
        assertFalse(Core.adjustSelection(0, 0, 0))
        assertFalse(Core.adjustSelection(1, 1, 0))
        assertFalse(Core.adjustSelection(0, 1, 1))
        assertFalse(Core.adjustSelection(-1, 0, 1))
        assertFalse(Core.adjustSelection(Int.MIN_VALUE, 0, 0))
        assertFalse(Core.adjustSelection(65, 0, 0))
        assertFalse(Core.adjustSelection(0, 33, 0))
        assertFalse(Core.adjustSelection(0, 0, -1))
        assertEquals(before, Core.info())
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertEquals(SelectionRect(2, 0, 1, 1), Core.info().selection)
        assertTrue(Core.adjustSelection(0, 0, 1))
        assertTrue(Core.adjustSelection(0, 0, 1))
        assertContentEquals(bytes(43, 57, 85, 57, 43), capture())
    }

    @Test fun softMoveCutPasteAndClearScaleStraightAlphaOnceAndDoNotAffectOtherPixels() {
        val alpha = bytes(1, 128, 254, 0, 0, 0)
        val seed = IntArray(6) { if (it < 3) ink else 0 }
        val remainder = intArrayOf(faded(254), faded(127), faded(1), 0, 0, 0)
        val part = intArrayOf(faded(1), faded(128), faded(254), 0, 0, 0)
        open(6, 1, seed, alpha)
        assertTrue(Core.clearLayer())
        assertContentEquals(remainder, read())
        assertTrue(Core.undo())
        assertTrue(Core.copySelectionToNewLayer(true, "Cut"))
        assertContentEquals(remainder, read())
        assertContentEquals(part, read(1))
        assertTrue(Core.undo())
        assertTrue(Core.moveSelection(3, 0))
        assertContentEquals(remainder.copyOfRange(0, 3) + part.copyOfRange(0, 3), read())
        assertContentEquals(bytes(0, 0, 0, 1, 128, 254), capture())
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(seed, read())
        open(6, 1, IntArray(6), alpha)
        assertTrue(Core.pasteSelection(0, 0, 6, 1, IntArray(6) { ink }))
        assertContentEquals(part, read())
        assertTrue(Core.deselect())
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.fill(0, 0, 0xff000000.toInt()))
        assertTrue(Core.loadSelection("0", 0))
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(6) { 0xff000000.toInt() or (unsigned(alpha, it) * 0x010101) }, read(mask = true))
    }

    @Test fun activeAndNamedCoverageHaveTheSameCoordinatesThroughCanvasEditsAndUndo() {
        val mask = bytes(0, 1, 0, 127, 180, 254)
        open(3, 2, IntArray(6), mask)
        assertTrue(Core.rotateCanvas(true))
        val rotated = bytes(127, 0, 180, 1, 254, 0)
        assertContentEquals(rotated, capture())
        assertContentEquals(rotated, Core.storedSelectionMask("0"))
        assertTrue(Core.resizeImage(4, 6, false))
        val doubled = ByteArray(24) { rotated[it / 8 * 2 + it % 4 / 2] }
        assertContentEquals(doubled, capture())
        assertContentEquals(doubled, Core.storedSelectionMask("0"))
        assertTrue(Core.resizeCanvas(5, 8, 1, 1))
        val translated = ByteArray(40) {
            if (it % 5 > 0 && it / 5 in 1..6) doubled[(it / 5 - 1) * 4 + it % 5 - 1] else 0
        }
        assertContentEquals(translated, capture())
        assertTrue(Core.cropCanvas(1, 1, 4, 6))
        assertContentEquals(doubled, capture())
        // Updating an identical named mask is a no-op. Undo the crop itself.
        assertTrue(Core.undo())
        assertContentEquals(translated, capture())
    }

    @Test fun wandIsContiguousAndSimilarScansTheWholeLayerAndBothCanSampleTheProjection() {
        val w = 28
        val h = 15
        val source = IntArray(w * h) { if (it % w in 10..16) ink else red }
        val opaque = IntArray(w * h) { ink }
        assertTrue(Core.replaceDocument(
            w, h, listOf(paint.copy(locked = true), paint.copy(name = "Above")), arrayOf(source, opaque), 0,
        ))
        assertTrue(Core.selectContiguousAt(4, 6, 8, sampleLayers = 0, closeGap = 0))
        val wand = capture()
        assertEquals(255, unsigned(wand, 6 * w + 4))
        assertEquals(0, unsigned(wand, 6 * w + 13))
        assertEquals(0, unsigned(wand, 6 * w + 23))
        assertTrue(Core.selectSimilarAt(4, 6, 8, sampleLayers = 0))
        assertContentEquals(ByteArray(w * h) { if (source[it] == red) -1 else 0 }, capture())
        assertTrue(Core.selectSimilarAt(4, 6, 8))
        assertEquals(SelectionRect(0, 0, w, h), Core.info().selection)
        assertTrue(Core.selectContiguousAt(4, 6, 8))
        assertEquals(255, unsigned(capture(), 6 * w + 23))
        val prior = Core.info()
        assertFalse(Core.selectContiguousAt(w, 1, 0))
        assertFalse(Core.selectSimilarAt(3, 1, 24, sampleLayers = 2))
        assertFalse(Core.selectContiguousAt(1, 1, -1))
        assertEquals(prior, Core.info())
    }

    @Test fun tolerancePreviewIsReversibleAndPostMergeSlidersModifyOnlyTheColorToolMask() {
        val source = IntArray(11) { ink }.apply {
            this[2] = red
            this[5] = red + 12
        }
        open(11, 1, source)
        assertTrue(Core.setSelection(9, 0, 1, 1))
        val old = Core.info()
        assertTrue(Core.beginSelectionPreview(true, 2, 0, 1, sampleLayers = 0))
        val narrow = Core.info()
        assertEquals(SelectionRect(2, 0, 1, 1), narrow.selection)
        assertTrue(Core.updateSelectionPreview(20))
        assertIs<SelectionShape.Compound>(Core.info().selection?.shape)
        assertTrue(Core.updateSelectionPreview(1))
        assertEquals(narrow, Core.info())
        assertFalse(Core.updateSelectionPreview(Int.MAX_VALUE))
        assertEquals(narrow, Core.info())
        assertTrue(Core.cancelSelectionPreview())
        assertEquals(old, Core.info())
        assertFalse(Core.commitSelectionPreview())
        assertTrue(Core.beginSelectionPreview(true, 2, 0, 1, sampleLayers = 0, mode = 1))
        assertTrue(Core.commitSelectionPreview())
        assertTrue(Core.applySelectionModifiers(1, 0, 0))
        assertContentEquals(bytes(0, 255, 255, 255, 0, 0, 0, 0, 0, 255, 0), capture())
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertContentEquals(bytes(0, 0, 255, 0, 0, 0, 0, 0, 0, 255, 0), capture())
        assertTrue(Core.beginSelectionPreview(false, 2, 0, 1, closeGap = 0))
        assertTrue(Core.newDocument(11, 1, 0))
        assertFalse(Core.commitSelectionPreview())
        assertNull(Core.info().selection)
    }

    @Test fun gapControlSealsAPinholeWithoutChangingTheSampledLayer() {
        val w = 48
        val source = IntArray(w * w) { if (it % w == 24 && it / w != 24) ink else 0 }
        open(w, w, source)
        assertTrue(Core.selectContiguousAt(10, 24, 8, closeGap = 0))
        assertTrue(unsigned(capture(), 24 * w + 38) > 127)
        assertTrue(Core.selectContiguousAt(10, 24, 8, closeGap = 4))
        assertEquals(0, unsigned(capture(), 24 * w + 38))
        assertContentEquals(source, read())
    }
}
