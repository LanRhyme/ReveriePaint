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

    @Test fun foregroundFillCombinesBrushOpacityColorAlphaAndSoftSelectionOnlyOnce() {
        val mask = bytes(255, 0, 128, 0, 255)
        open(5, 1, IntArray(5), mask)
        val before = Core.info()
        assertFalse(Core.fillLayerForeground(0, ink, Float.NaN))
        assertFalse(Core.fillLayerForeground(0, ink, 1.1f))
        assertTrue(Core.fillLayerForeground(0, ink, 0f))
        assertTrue(Core.fillLayerForeground(0, 0, 1f))
        assertEquals(before, Core.info())
        assertTrue(Core.fillLayerForeground(0, faded(128), .5f))
        val result = read()
        assertEquals(listOf(64, 0, 32, 0, 64), result.map { it ushr 24 })
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertTrue(Core.undo())
        assertContentEquals(IntArray(5), read())
        assertTrue(Core.redo())
        assertContentEquals(result, read())
        assertContentEquals(mask, capture())
    }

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
    }

    @Test fun invertThresholdsAt128AndUndoRestoresTheOriginalSoftValues() {
        val original = bytes(1, 0, 127, 128, 254)
        open(5, 1, IntArray(5) { ink }, original)
        val before = Core.info()
        assertTrue(Core.invertSelection())
        val inverse = before.copy(undoCount = 2, selection = SelectionRect(0, 0, 3, 1))
        assertEquals(inverse, Core.info())
        val copy = IntArray(3)
        assertTrue(Core.copySelection(copy))
        assertContentEquals(IntArray(3) { ink }, copy)
        assertTrue(Core.invertSelection())
        assertEquals(before.copy(undoCount = 3, selection = SelectionRect(3, 0, 2, 1)), Core.info())
        assertTrue(Core.undo())
        assertEquals(inverse.copy(redoCount = 1), Core.info())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 2), Core.info())
        val restored = IntArray(5)
        assertTrue(Core.copySelection(restored))
        assertContentEquals(IntArray(5) { faded(unsigned(original, it)) }, restored)
        assertTrue(Core.redo())
        assertEquals(inverse.copy(redoCount = 1), Core.info())
    }

    @Test fun loadingSoftMasksWithIdenticalContoursTracksCoverageAndLeavesStoredSlotsAlone() {
        val a = bytes(20, 27, 33)
        val b = bytes(20, 28, 33)
        open(3, 1, IntArray(3) { ink }, a, b)
        val first = Core.info()
        assertEquals(1, first.undoCount)
        fun checkClip(mask: ByteArray) {
            val copy = IntArray(3)
            assertTrue(Core.copySelection(copy))
            assertContentEquals(IntArray(3) { faded(unsigned(mask, it)) }, copy)
        }
        checkClip(a)
        assertTrue(Core.loadSelection("1", 0))
        val second = first.copy(undoCount = 2)
        assertEquals(second, Core.info())
        checkClip(b)
        assertTrue(Core.undo())
        assertTrue(Core.loadSelection("0", 0))
        assertEquals(first.copy(redoCount = 1), Core.info())
        checkClip(a)
        assertTrue(Core.redo())
        assertEquals(second, Core.info())
        checkClip(b)
        assertContentEquals(a, Core.storedSelectionMask("0"))
        assertContentEquals(b, Core.storedSelectionMask("1"))
    }

    @Test fun repeatedSliderValueIsANoopAndClearingTheMaskIsUndoable() {
        assertTrue(Core.newDocument(7, 1, 0))
        assertTrue(Core.setSelection(3, 0, 1, 1))
        val point = Core.info()
        assertTrue(Core.applySelectionModifiers(1, 0, 0))
        val grown = point.copy(undoCount = 2, selection = SelectionRect(2, 0, 3, 1))
        assertEquals(grown, Core.info())
        assertTrue(Core.applySelectionModifiers(1, 0, 0))
        assertEquals(grown, Core.info())
        assertTrue(Core.applySelectionModifiers(-1, 0, 0))
        assertEquals(grown.copy(selection = null, undoCount = 3), Core.info())
        assertTrue(Core.undo())
        assertEquals(grown.copy(redoCount = 1), Core.info())
        assertTrue(Core.undo())
        assertEquals(point.copy(redoCount = 2), Core.info())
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
        assertEquals(2, original.undoCount)
        assertEquals(SelectionRect(14, 0, 3, 1), original.selection)
        assertTrue(Core.adjustSelection(4, 0, 0))
        assertTrue(Core.adjustSelection(4, 0, 0))
        val expanded = original.copy(undoCount = original.undoCount + 2, selection = SelectionRect(6, 0, 19, 1))
        assertEquals(expanded, Core.info())
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertEquals(expanded, Core.info())
        assertTrue(Core.undo())
        assertEquals(SelectionRect(10, 0, 11, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(original.copy(redoCount = 2), Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.adjustSelection(-4, 0, 0))
        assertEquals(original.copy(undoCount = original.undoCount + 2), Core.info())
        assertTrue(Core.adjustSelection(-4, 0, 0))
        assertNull(Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(original.copy(undoCount = original.undoCount + 2, redoCount = 1), Core.info())
    }

    @Test fun standaloneSmoothingRemovesSpecksAndFillsNotchesAsOneUndoStep() {
        val row = ByteArray(15) { if (it == 0 || it in 4..6 || it in 8..10) (-1).toByte() else 0 }
        open(15, 1, IntArray(15) { ink }, row)
        val original = Core.info()
        assertTrue(Core.adjustSelection(0, 1, 0))
        assertEquals(1, original.undoCount)
        val smoothed = original.copy(undoCount = original.undoCount + 1, selection = SelectionRect(4, 0, 7, 1))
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

    @Test fun toleranceDragPublishesOneUndoStepAndCancellationPreservesRedo() {
        open(5, 1, intArrayOf(ink, red, ink, red + 12, ink))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val before = Core.info()
        assertTrue(Core.beginSelectionPreview(true, 1, 0, 1, sampleLayers = 0))
        assertTrue(Core.updateSelectionPreview(20))
        val preview = Core.info()
        assertIs<SelectionShape.Compound>(preview.selection?.shape)
        assertEquals(before.copy(selection = preview.selection), preview)
        assertTrue(Core.commitSelectionPreview())
        val committed = preview.copy(undoCount = before.undoCount + 1)
        assertEquals(committed, Core.info())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.beginSelectionPreview(true, 1, 0, 20, sampleLayers = 0))
        assertTrue(Core.updateSelectionPreview(1))
        assertTrue(Core.cancelSelectionPreview())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(committed, Core.info())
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
        val combined = Core.info()
        assertEquals(old.undoCount + 1, combined.undoCount)
        assertTrue(Core.undo())
        assertEquals(old.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(combined, Core.info())
        // Only the color match at x=2 should grow. The original x=9 is outside the adjustable baseline.
        assertTrue(Core.applySelectionModifiers(1, 0, 0))
        assertContentEquals(bytes(0, 255, 255, 255, 0, 0, 0, 0, 0, 255, 0), capture())
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertContentEquals(bytes(0, 0, 255, 0, 0, 0, 0, 0, 0, 255, 0), capture())
        assertTrue(Core.beginSelectionPreview(false, 2, 0, 1, closeGap = 0))
        assertTrue(Core.newDocument(11, 1, 0))
        assertFalse(Core.commitSelectionPreview())
        assertNull(Core.info().selection)
    }

    @Test fun featheredWandUsesAndroidRowAveragesAcrossPreviewUndoAndRedo() {
        val w = 31
        val h = 22
        val source = IntArray(w * h) { if (it % w < 4 && it / w < 17) red else ink }
        open(w, h, source)
        val before = Core.info()
        fun displayed() = ByteArray(w * h).also { assertTrue(Core.renderSelectionMask(it, w, h)) }

        assertTrue(Core.beginSelectionPreview(false, 1, 2, 8, sampleLayers = 0, feather = 4, closeGap = 0))
        val first = displayed()
        assertTrue(Core.updateSelectionPreview(100))
        assertTrue(Core.updateSelectionPreview(8))
        assertContentEquals(first, displayed())
        assertTrue(Core.cancelSelectionPreview())
        assertEquals(before, Core.info())

        assertTrue(Core.beginSelectionPreview(false, 1, 2, 8, sampleLayers = 0, feather = 4, closeGap = 0))
        assertTrue(Core.commitSelectionPreview())
        assertContentEquals(first, displayed())
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertTrue(Core.undo())
        assertNull(Core.info().selection)
        assertTrue(Core.redo())
        assertContentEquals(first, displayed())
        // At the bottom edge Android's accumulated row averages round this half step down.
        assertEquals(42, unsigned(capture(), 18 * w + 4))
        assertContentEquals(first.map { (255 - (it.toInt() and 255)).toByte() }.toByteArray(), capture())
    }

    @Test fun gapDistanceClosesOffsetLineEndsOnlyWhenWithinReach() {
        val w = 17
        val source = IntArray(w * w) {
            val x = it % w
            val y = it / w
            if ((x == 7 && y <= 6) || (x == 9 && y >= 10)) ink else 0
        }
        open(w, w, source)
        // Three empty rows and two columns of lateral offset give a squared gap distance of 13.
        assertTrue(Core.selectContiguousAt(2, 8, 8, closeGap = 3))
        assertEquals(255, unsigned(capture(), 8 * w + 14))
        assertTrue(Core.selectContiguousAt(2, 8, 8, closeGap = 4))
        val sealed = capture()
        assertEquals(0, unsigned(sealed, 8 * w + 14))
        assertEquals(255, unsigned(sealed, 8 * w + 2))
        assertContentEquals(source, read())
    }

    @Test fun closingGapsPreservesTaperedTips() {
        val w = 17
        val wedge = IntArray(w * w) {
            if (it % w + 2 * kotlin.math.abs(it / w - 8) <= 14) red else 0
        }
        open(w, w, wedge)
        assertTrue(Core.selectContiguousAt(3, 8, 8, closeGap = 0))
        val tip = capture()
        assertTrue(Core.selectContiguousAt(3, 8, 8, closeGap = 4))
        assertContentEquals(tip, capture())
    }

    @Test fun startingInAPinholeExitsOnOnlyOneSide() {
        val w = 17
        open(w, w, IntArray(w * w) { if (it % w == 8 && it / w != 8) ink else 0 })
        assertTrue(Core.selectContiguousAt(8, 8, 8, closeGap = 4))
        val fromGap = capture()
        assertEquals(255, unsigned(fromGap, 8 * w + 2))
        assertEquals(0, unsigned(fromGap, 8 * w + 14))
    }

    @Test fun wandPreviewAndBucketShareGapDistancesAcrossTileBoundaries() {
        val w = 131
        val source = IntArray(w * w) {
            val x = it % w
            val y = it / w
            if ((x == 61 && y <= 58) || (x == 67 && y >= 70)) ink else 0
        }
        val far = 63 * w + 114
        val near = 63 * w + 20
        open(w, w, source)
        // 11 empty rows and a lateral offset of 6 straddle both tile axes.
        assertTrue(Core.beginSelectionPreview(false, 20, 63, 8, closeGap = 13))
        assertTrue(Core.updateSelectionPreview(12))
        assertTrue(Core.commitSelectionPreview())
        val selected = capture()
        assertEquals(255, unsigned(selected, near))
        assertEquals(0, unsigned(selected, far))

        open(w, w, source)
        for (gap in listOf(12, 13, 32)) {
            assertTrue(Core.floodFillAt(20, 63, red, 8, 0, 0, 0, gap, 1f))
            val painted = read()
            assertEquals(red, painted[near])
            assertEquals(if (gap == 12) red else 0, painted[far])
            assertTrue(Core.undo())
            assertContentEquals(source, read())
        }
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
