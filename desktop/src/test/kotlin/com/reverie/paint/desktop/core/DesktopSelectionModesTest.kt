// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.UndoLimits
import kotlin.random.Random
import kotlin.test.*

class DesktopSelectionModesTest {
    private val w = 16
    private val h = 12
    private val ink = 0xff234567.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun pixels(index: Int) = IntArray(w * h).also { assertTrue(Core.readLayer(index, it)) }

    private fun create() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, ink))
    }

    @Test fun liveMaskRevisionSurvivesPaintAndPreviewButChangesWithSelectionHistory() {
        create()
        val before = Core.info()
        val empty = Core.selectionRevision()
        assertTrue(Core.setSelection(2, 3, 7, 5))
        val selected = Core.selectionRevision()
        assertNotEquals(empty, selected)
        assertEquals(before.revision, Core.info().revision)
        assertTrue(Core.clearLayer())
        assertEquals(selected, Core.selectionRevision())
        assertTrue(Core.undo())
        assertEquals(selected, Core.selectionRevision())
        assertTrue(Core.beginSelectionPreview(false, 0, 0, 1))
        assertEquals(selected, Core.selectionRevision())
        assertTrue(Core.cancelSelectionPreview())
        assertEquals(selected, Core.selectionRevision())
        assertTrue(Core.undo())
        val undone = Core.selectionRevision()
        assertNotEquals(selected, undone)
        assertNull(Core.info().selection)
        assertTrue(Core.redo())
        val restored = Core.selectionRevision()
        assertNotEquals(undone, restored)
        assertNotEquals(selected, restored)
        assertEquals(SelectionRect(2, 3, 7, 5), Core.info().selection)
        assertTrue(Core.newDocument(w, h, 0))
        assertNotEquals(restored, Core.selectionRevision())
    }

    @Test fun movingASelectionChangesItsRevisionButEditingTheSavedListDoesNot() {
        create()
        assertTrue(Core.setSelection(1, 2, 4, 5))
        val selected = Core.selectionRevision()
        assertTrue(Core.saveSelection("a", "Saved"))
        assertTrue(Core.renameSelection("a", "Renamed"))
        assertTrue(Core.undo())
        assertEquals(selected, Core.selectionRevision())
        assertTrue(Core.moveSelection(5, 0))
        val moved = Core.selectionRevision()
        assertNotEquals(selected, moved)
        assertEquals(SelectionRect(6, 2, 4, 5), Core.info().selection)
        assertTrue(Core.undo())
        val restored = Core.selectionRevision()
        assertNotEquals(moved, restored)
        assertEquals(SelectionRect(1, 2, 4, 5), Core.info().selection)
        assertTrue(Core.redo())
        assertNotEquals(restored, Core.selectionRevision())
        assertEquals(SelectionRect(6, 2, 4, 5), Core.info().selection)
    }

    private fun checkMask(expected: BooleanArray) =
        checkMask(IntArray(expected.size) { if (expected[it]) 255 else 0 })

    private fun inkWithAlpha(alpha: Int) = if (alpha == 0) 0 else (alpha shl 24) or (ink and 0xffffff)

    /** Independently rasterize contours using even-odd crossings through pixel centers. */
    private fun checkMask(expected: IntArray) {
        val area = Core.info().selection
        val selected = expected.indices.filter { expected[it] != 0 }
        if (selected.isEmpty()) {
            assertNull(area)
            return
        }
        assertNotNull(area)
        assertEquals(selected.minOf { it % w }, area.x)
        assertEquals(selected.minOf { it / w }, area.y)
        assertEquals(selected.maxOf { it % w } + 1, area.x + area.width)
        assertEquals(selected.maxOf { it / w } + 1, area.y + area.height)
        val copy = IntArray(area.width * area.height)
        assertTrue(Core.copySelection(copy))
        val coverage = BooleanArray(copy.size)
        if (area.shape == SelectionShape.Rectangle) {
            coverage.fill(true)
        } else {
            val xy = assertIs<SelectionShape.Compound>(area.shape).xy
            var first = 0
            for (end in 0..xy.size step 2) {
                if (end < xy.size && xy[end] >= 0) continue
                assertTrue(end - first >= 8)
                var prev = end - 2
                for (i in first until end step 2) {
                    val x = xy[i]
                    val y = xy[i + 1]
                    assertTrue(x in 0..area.width && y in 0..area.height)
                    assertTrue(x == xy[prev] || y == xy[prev + 1])
                    for (row in minOf(y, xy[prev + 1]) until maxOf(y, xy[prev + 1])) {
                        for (col in 0 until x) {
                            val at = row * area.width + col
                            coverage[at] = !coverage[at]
                        }
                    }
                    prev = i
                }
                first = end + 2
            }
        }
        for (i in copy.indices) {
            val want = expected[(area.y + i / area.width) * w + area.x + i % area.width]
            assertEquals(want != 0, coverage[i])
            assertEquals(inkWithAlpha(want), copy[i])
        }
    }

    @Test fun disjointIslandsDiagonalContactAndHolesRoundTripThroughContoursAndPixelReadback() {
        create()
        val base = Core.info()
        val selection = BooleanArray(w * h)
        fun rect(x: Int, y: Int, width: Int, height: Int, mode: Int) {
            assertTrue(Core.setSelection(x, y, width, height, mode))
            for (i in selection.indices) {
                val inside = i % w in x until x + width && i / w in y until y + height
                selection[i] = when (mode) {
                    1 -> selection[i] || inside
                    2 -> selection[i] && !inside
                    3 -> selection[i] && inside
                    else -> inside
                }
            }
            checkMask(selection)
        }
        rect(1, 1, 7, 7, 3)
        rect(1, 1, 7, 7, 2)
        rect(1, 1, 7, 7, 1)
        rect(2, 2, 3, 3, 2)
        rect(8, 8, 4, 4, 1)
        rect(14, 1, 2, 3, 1)
        rect(0, 0, 13, 10, 3)
        val random = Random(117)
        repeat(64) {
            val x = random.nextInt(w)
            val y = random.nextInt(h)
            rect(x, y, random.nextInt(1, w - x + 1), random.nextInt(1, h - y + 1), random.nextInt(1, 4))
            assertTrue(Core.invertSelection())
            for (i in selection.indices) selection[i] = !selection[i]
            checkMask(selection)
        }
        assertTrue(Core.deselect())
        assertTrue(Core.invertSelection())
        assertEquals(SelectionRect(0, 0, w, h), Core.info().selection)
        assertTrue(Core.invertSelection())
        assertNull(Core.info().selection)
        assertEquals(base.copy(undoCount = UndoLimits.DEFAULT), Core.info())
    }

    @Test fun selectionsUndoBeforeThePaintBelowThemAndOnlyActualChangesDiscardRedo() {
        create()
        val painted = Core.info()
        assertTrue(Core.setSelection(1, 2, 5, 6))
        val rectangle = painted.copy(undoCount = 2, selection = SelectionRect(1, 2, 5, 6))
        assertEquals(rectangle, Core.info())
        assertTrue(Core.selectEllipse(1, 2, 5, 6))
        val ellipse = rectangle.copy(undoCount = 3, selection = SelectionRect(1, 2, 5, 6, SelectionShape.Ellipse))
        assertEquals(ellipse, Core.info())
        assertTrue(Core.invertSelection())
        val inverted = Core.info()
        assertEquals(ellipse.copy(undoCount = 4, selection = inverted.selection), inverted)
        assertTrue(Core.deselect())
        assertTrue(Core.deselect())
        assertEquals(painted.copy(undoCount = 5), Core.info())
        assertTrue(Core.undo())
        assertEquals(inverted.copy(redoCount = 1), Core.info())
        assertTrue(Core.undo())
        assertEquals(ellipse.copy(redoCount = 2), Core.info())
        assertTrue(Core.selectEllipse(1, 2, 5, 6))
        assertEquals(ellipse.copy(redoCount = 2), Core.info())
        assertTrue(Core.undo())
        assertEquals(rectangle.copy(redoCount = 3), Core.info())
        assertTrue(Core.undo())
        assertEquals(painted.copy(redoCount = 4), Core.info())
        assertContentEquals(IntArray(w * h) { ink }, pixels(0))
        assertTrue(Core.undo())
        assertContentEquals(IntArray(w * h), pixels(0))
        assertTrue(Core.redo())
        assertEquals(painted.copy(redoCount = 4), Core.info())
        assertTrue(Core.selectLasso(intArrayOf(2, 2, 8, 2, 5, 8)))
        val triangle = Core.info()
        assertIs<SelectionShape.Lasso>(triangle.selection?.shape)
        assertEquals(painted.copy(undoCount = 2, selection = triangle.selection), triangle)
        assertFalse(Core.redo())
        assertTrue(Core.undo())
        assertEquals(painted.copy(redoCount = 1), Core.info())
    }

    @Test fun ellipseAndLassoCombineWithoutExposingTheEnclosedPixelsToEdits() {
        create()
        assertTrue(Core.selectEllipse(3, 3, 4, 4))
        val cut = IntArray(16)
        assertTrue(Core.copySelection(cut))
        assertTrue(cut.any { (it ushr 24) in 1..254 })
        val polygon = intArrayOf(2, 2, 14, 2, 14, 7, 9, 7, 9, 10, 2, 10)
        assertTrue(Core.selectLasso(polygon))
        assertTrue(Core.selectEllipse(3, 3, 4, 4, 2))
        val expected = IntArray(w * h) {
            val x = it % w
            val y = it / w
            when {
                x !in 2..13 || y !in 2..9 || (x >= 9 && y >= 7) -> 0
                x in 3..6 && y in 3..6 -> 255 - (cut[(y - 3) * 4 + x - 3] ushr 24)
                else -> 255
            }
        }
        checkMask(expected)
        val before = Core.info()
        assertFalse(Core.setSelection(0, 0, 1, 1, -1))
        assertFalse(Core.selectEllipse(0, 0, 6, 6, 4))
        assertFalse(Core.selectLasso(polygon, Int.MAX_VALUE))
        assertFalse(Core.selectLasso(intArrayOf(0, 0, 5, 5, 9, 9), 1))
        assertFalse(Core.moveSelection(-3, 0, copy = true))
        assertEquals(before, Core.info())
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(w * h) { inkWithAlpha(255 - expected[it]) }, pixels(0))
        assertTrue(Core.undo())
        assertTrue(Core.selectLasso(polygon, 3))
        checkMask(expected)
        assertTrue(Core.selectLasso(polygon, 2))
        assertNull(Core.info().selection)
    }

    @Test fun unchangedCombinationsPreserveCurvesAndOversizedContourSetsFailAtomically() {
        create()
        assertTrue(Core.selectEllipse(3, 3, 4, 4))
        val ellipse = Core.info()
        assertTrue(Core.setSelection(4, 4, 1, 1, 1))
        assertTrue(Core.setSelection(0, 0, 2, 2, 2))
        assertTrue(Core.setSelection(0, 0, w, h, 3))
        assertEquals(ellipse, Core.info())

        // Cross two combs. The resulting checkerboard has over 60,000 separate islands.
        assertTrue(Core.newDocument(512, 512, 0))
        fun comb(transpose: Boolean) = buildList {
            fun vertex(x: Int, y: Int) {
                add(if (transpose) y else x)
                add(if (transpose) x else y)
            }
            vertex(0, 0)
            vertex(512, 0)
            for (x in 511 downTo 1 step 2) {
                vertex(x, 1)
                vertex(x, 512)
                vertex(x - 1, 512)
                vertex(x - 1, 1)
            }
        }.toIntArray()
        assertTrue(Core.selectLasso(comb(false)))
        val before = Core.info()
        assertFalse(Core.selectLasso(comb(true), 3))
        assertEquals(before, Core.info())
    }

    @Test fun copyAndCutCreateSiblingsInsideTheGroupAndUndoBothLayersAndSelectionTogether() {
        for (cut in listOf(false, true)) {
            create()
            assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
            assertTrue(Core.selectLayer(0))
            assertTrue(Core.setSelection(2, 2, 7, 7))
            assertTrue(Core.setSelection(4, 3, 2, 4, 2))
            val before = Core.info()
            val want = BooleanArray(w * h) {
                it % w in 2..8 && it / w in 2..8 && !(it % w in 4..5 && it / w in 3..6)
            }
            val name = "Selection 🎨"
            assertTrue(Core.copySelectionToNewLayer(cut, name))
            val after = Core.info()
            assertEquals(before.undoCount + 1, after.undoCount)
            assertNull(after.selection)
            assertEquals(1, after.active)
            assertEquals(1, after.layers[1].node.depth)
            assertEquals(name, after.layers[1].name)
            assertContentEquals(IntArray(w * h) { if (cut && want[it]) 0 else ink }, pixels(0))
            assertContentEquals(IntArray(w * h) { if (want[it]) ink else 0 }, pixels(1))
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(IntArray(w * h) { ink }, pixels(0))
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
        }
    }

    @Test fun copyOnMoveUsesOriginalPixelsForOverlapAndLeavesHolesUntouched() {
        assertTrue(Core.newDocument(w, h, 0))
        val source = IntArray(w * h) { if (it % w < 8) ink + it else 0 }
        assertTrue(Core.pasteSelection(0, 0, w, h, source))
        assertTrue(Core.setSelection(0, 0, 8, 6))
        assertTrue(Core.setSelection(2, 2, 3, 2, 2))
        val before = Core.info()
        assertTrue(Core.moveSelection(4, 0, copy = true))
        assertEquals(before.selection?.copy(x = 4), Core.info().selection)
        assertContentEquals(IntArray(w * h) {
            if (it % w in 4..11 && it / w < 6 && !(it % w in 6..8 && it / w in 2..3)) source[it - 4]
            else source[it]
        }, pixels(0))
        assertTrue(Core.undo())
        assertContentEquals(source, pixels(0))
        assertEquals(before.selection, Core.info().selection)
    }

    @Test fun copyingFromAnAlphaLockedLayerReadsTheOriginalWithoutChangingItsCoverage() {
        assertTrue(Core.newDocument(w, h, 0))
        val source = IntArray(w * h) { 0x80234567.toInt() + it }
        assertTrue(Core.pasteSelection(0, 0, w, h, source))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertTrue(Core.setSelection(2, 1, 4, 4))
        val before = Core.info()
        assertFalse(Core.copySelectionToNewLayer(true, "Cut"))
        assertFalse(Core.moveSelection(2, 2, copy = true))
        assertEquals(before, Core.info())
        assertTrue(Core.copySelectionToNewLayer(false, "Copy"))
        assertContentEquals(source, pixels(0))
        assertContentEquals(IntArray(w * h) {
            if (it % w in 2..5 && it / w in 1..4) source[it] else 0
        }, pixels(1))
        assertTrue(Core.info().layers[0].alphaLocked)
        assertFalse(Core.info().layers[1].alphaLocked)
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(source, pixels(0))
    }

    @Test fun lockedPaintCanOnlyCopySelectedPixelsToANewUnlockedSibling() {
        create()
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setLayerLocked(0, true))
        assertTrue(Core.setSelection(2, 1, 4, 4))
        val before = Core.info()
        val source = pixels(0)
        assertFalse(Core.copySelectionToNewLayer(true, "Cut"))
        assertFalse(Core.moveSelection(2, 2, copy = true))
        assertEquals(before, Core.info())
        assertTrue(Core.copySelectionToNewLayer(false, "Copy"))
        val after = Core.info()
        assertEquals(1, after.active)
        assertNull(after.selection)
        assertEquals(before.layers[0], after.layers[0])
        assertFalse(after.layers[1].locked)
        assertEquals(1, after.layers[1].node.depth)
        assertContentEquals(source, pixels(0))
        assertContentEquals(IntArray(w * h) {
            if (it % w in 2..5 && it / w in 1..4) ink else 0
        }, pixels(1))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(source, pixels(0))
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
    }

    @Test fun invalidTargetsCannotCutCopyOrLoseTheExistingSelection() {
        fun rejected() {
            val before = Core.info()
            assertFalse(Core.copySelectionToNewLayer(false, "Copy"))
            assertFalse(Core.copySelectionToNewLayer(true, "Cut"))
            assertEquals(before, Core.info())
        }
        create()
        rejected()
        assertTrue(Core.setSelection(2, 1, 4, 4))
        assertTrue(Core.setLayerLocked(0, true))
        assertTrue(Core.setLayerVisible(0, false))
        rejected()
        assertTrue(Core.setLayerVisible(0, true))
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertFalse(Core.moveSelection(2, 2, copy = true))
        rejected()
        assertTrue(Core.addLayer("Empty"))
        rejected()
        assertTrue(Core.editNode(1, NodeAction.Group, name = "Group"))
        rejected()
    }

    @Test fun copyingALockedSourceStillRequiresAnEditableParent() {
        create()
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setLayerLocked(0, true))
        assertTrue(Core.setSelection(2, 1, 4, 4))
        assertTrue(Core.setLayerLocked(1, true))
        assertFalse(Core.copySelectionToNewLayer(false, "Copy"))
        assertTrue(Core.setLayerLocked(1, false))
        assertTrue(Core.setLayerVisible(1, false))
        assertFalse(Core.copySelectionToNewLayer(false, "Copy"))
        assertNotNull(Core.info().selection)
        assertEquals(2, Core.info().layers.size)
    }
}
