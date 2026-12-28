// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.SelectionShape
import kotlin.test.*

class DesktopSelectionShapeTest {
    private val red = 0xffff0000.toInt()
    private val cyan = 0xff00ffff.toInt()
    private val w = 128
    private val h = 64
    private val lasso = intArrayOf(0, 0, 128, 0, 128, 64, 72, 64, 72, 18, 56, 18, 56, 64, 0, 64)

    @AfterTest fun close() = Core.closeDocument()

    private fun pixels(mask: Boolean = false) =
        IntArray(w * h).also { assertTrue(Core.readLayer(0, it, mask)) }

    private fun frame() = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }

    private fun inside(i: Int) = i % w !in 56..71 || i / w < 18

    private fun savedCoverage(id: String): IntArray {
        assertTrue(Core.saveSelection(id, id))
        val mask = assertNotNull(Core.storedSelectionMask(id))
        return IntArray(mask.size) { mask[it].toInt() and 255 }
    }

    @Test fun diagonalCoverageClipsCopyAndClearAndSurvivesUndo() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, cyan))
        assertTrue(Core.selectLasso(intArrayOf(8, 8, 48, 8, 8, 48)))
        val selection = assertNotNull(Core.info().selection)
        assertIs<SelectionShape.Lasso>(selection.shape)
        val coverage = savedCoverage("triangle")
        val edge = 28 * w + 27
        assertEquals(255, coverage[edge - 1])
        assertEquals(128, coverage[edge])
        assertEquals(0, coverage[edge + 1])
        val copy = IntArray(40 * 40)
        assertTrue(Core.copySelection(copy))
        assertEquals(128, copy[(28 - 8) * 40 + 27 - 8] ushr 24)
        assertTrue(Core.clearLayer())
        val cleared = pixels()
        assertContentEquals(IntArray(w * h) { 255 - coverage[it] }, IntArray(w * h) { cleared[it] ushr 24 })
        assertTrue(Core.undo())
        assertContentEquals(IntArray(w * h) { cyan }, pixels())
        assertEquals(selection, Core.info().selection)
        assertContentEquals(coverage, savedCoverage("restored"))
    }

    @Test fun thinTriangleReplacesPreviousSelectionEvenWhenNoPixelCenterIsInside() {
        assertTrue(Core.newDocument(64, 64, 0))
        assertTrue(Core.setSelection(0, 0, 2, 2))
        val previous = Core.info().selection
        val thin = intArrayOf(10, 10, 30, 31, 51, 51)
        assertTrue(Core.selectLasso(thin))
        assertEquals(
            SelectionRect(10, 10, 41, 41, SelectionShape.Lasso(listOf(0, 0, 20, 21, 41, 41))),
            Core.info().selection,
        )
        val coverage = savedCoverage("thin")
        assertEquals(0, coverage[0])
        assertTrue(coverage.max() in 1..254)
        // Triangle area is 20.5 square pixels, with at most two rounded samples per row.
        assertTrue(kotlin.math.abs(coverage.sum() - 20.5 * 255) <= 41)
        assertTrue(Core.undo()) // Save
        assertTrue(Core.undo()) // Select
        assertEquals(previous, Core.info().selection)
        // Enclose-and-fill uses a hard seed mask before its own edge filtering on Android.
        assertFalse(Core.encloseAndFill(thin, red, 1, 0, 0, 0, 0, 0, 0, true, false))
        assertEquals(previous, Core.info().selection)
    }

    @Test fun crossedAndRepeatedPathsUseOddEvenCoverageRegardlessOfDirection() {
        assertTrue(Core.newDocument(5, 5, 0))
        val bow = intArrayOf(0, 0, 5, 5, 0, 5, 5, 0)
        assertTrue(Core.selectLasso(bow))
        val coverage = savedCoverage("bow")
        assertContentEquals(intArrayOf(
            128, 255, 255, 255, 128,
            0, 128, 255, 128, 0,
            0, 0, 128, 0, 0,
            0, 128, 255, 128, 0,
            128, 255, 255, 255, 128,
        ), coverage)
        assertTrue(Core.selectLasso(intArrayOf(5, 0, 0, 5, 5, 5, 0, 0)))
        assertContentEquals(coverage, savedCoverage("reverse"))
        val before = Core.info()
        assertFalse(Core.selectLasso(bow + bow))
        assertEquals(before, Core.info())
    }

    @Test fun diagonalEdgesCombineWithSoftCoverageUsingTheAndroidMaskRules() {
        val soft = byteArrayOf(80, 80, 192.toByte(), 80)
        assertTrue(Core.replaceDocument(
            2, 2, listOf(LayerInfo(0, "Paint", true, 255)), arrayOf(IntArray(4)), 0,
            selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(soft),
        ))
        val triangle = intArrayOf(0, 0, 2, 0, 0, 2) // 255, 128, 128, 0
        for ((mode, expected) in listOf(
            1 to intArrayOf(255, 128, 192, 80),
            2 to intArrayOf(0, 40, 96, 80),
            3 to intArrayOf(80, 80, 128, 0),
        )) {
            assertTrue(Core.loadSelection("soft", 0))
            assertTrue(Core.selectLasso(triangle, mode))
            assertContentEquals(expected, savedCoverage("mode$mode"))
        }
        assertContentEquals(soft, Core.storedSelectionMask("soft"))
    }

    @Test fun shallowEdgeSpanningMaximumWidthHasASmoothRampUpToTheCanvasBoundary() {
        val width = 8192
        assertTrue(Core.newDocument(width, 1, 0))
        assertTrue(Core.selectLasso(intArrayOf(0, 0, width, 0, width, 1)))
        val coverage = savedCoverage("ramp")
        assertContentEquals(IntArray(width) { ((2 * it + 1) * 255 + width) / (2 * width) }, coverage)
    }

    @Test fun concaveLassoSpansTilesAndFullCanvasBoundsWithoutLeakingIntoTheNotch() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, cyan))
        assertTrue(Core.selectLasso(lasso))
        val outline = SelectionShape.Lasso(lasso.toList())
        val selection = SelectionRect(0, 0, w, h, outline)
        assertEquals(selection, Core.info().selection)
        assertFalse(Core.fill(61, 32, red))
        assertTrue(Core.fill(0, 0, red))
        val painted = IntArray(w * h) { if (inside(it)) red else cyan }
        assertContentEquals(painted, pixels())
        val copy = IntArray(w * h)
        assertTrue(Core.copySelection(copy))
        assertContentEquals(IntArray(w * h) { if (inside(it)) red else 0 }, copy)
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(w * h) { if (inside(it)) 0 else cyan }, pixels())
        assertTrue(Core.pasteSelection(0, 0, w, h, IntArray(w * h) { red }))
        assertContentEquals(painted, pixels())
        assertEquals(selection, Core.info().selection)
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(painted, pixels())
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.fill(0, 0, 0xff000000.toInt()))
        assertContentEquals(IntArray(w * h) { if (inside(it)) 0xff000000.toInt() else -1 }, pixels(true))
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(w * h) { -1 }, pixels(true))
        assertTrue(Core.deselect())
        assertTrue(Core.fill(0, 0, 0xff000000.toInt()))
        assertTrue(Core.selectLasso(lasso))
        // Android's explicit mask panel commands reset/invert the entire mask, unlike selection clear.
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        assertContentEquals(IntArray(w * h) { -1 }, pixels(true))
        assertTrue(Core.undo())
        assertTrue(Core.editNode(0, NodeAction.ClearMask))
        assertContentEquals(IntArray(w * h) { -1 }, pixels(true))
        assertContentEquals(painted, pixels())
    }

    @Test fun brushStampGradientWarpAndKritaPaintopsClipTheirLiveAndCommittedProjection() {
        fun exercise(start: () -> Boolean) {
            assertTrue(Core.newDocument(w, h, 0))
            val seed = IntArray(w * h) { if (it % 4 == 0) cyan else 0 }
            assertTrue(Core.pasteSelection(0, 0, w, h, seed))
            assertTrue(Core.selectLasso(lasso))
            assertTrue(start())
            assertTrue(Core.moveStroke(floatArrayOf(96f, 32f, 1f), 1))
            val live = frame()
            assertTrue(Core.endStroke())
            val committed = pixels()
            assertTrue(committed.indices.any { committed[it] != seed[it] })
            assertTrue(committed.indices.all { inside(it) || committed[it] == seed[it] })
            assertContentEquals(live, frame())
            assertTrue(Core.undo())
            assertContentEquals(seed, pixels())
            assertEquals(SelectionShape.Lasso(lasso.toList()), Core.info().selection?.shape)
        }
        exercise { Core.beginStroke(30f, 32f, 1f, red, 40f, Core.ROUND) }
        exercise { Core.beginStroke(30f, 32f, 1f, -1, 40f, Core.ERASER) }
        exercise {
            Core.beginStampStroke(30f, 32f, 1f, red, 40f, 1, 1, byteArrayOf(-1), .1f, 0f, false, floatArrayOf())
        }
        exercise { Core.beginGradientStroke(30f, 32f, 0, 0, floatArrayOf(0f, 1f), intArrayOf(red, cyan)) }
        exercise { Core.beginLiquify(30f, 32f, 1f, 28f) }
        if (Core.hasKritaBrushes()) {
            exercise {
                assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
                Core.beginPresetStroke(30f, 32f, 1f, red, 40f, 1f, 0f, .12f, false, floatArrayOf())
            }
        }
    }

    @Test fun tinyAndNarrowEllipsesFollowPainterAlpha8Coverage() {
        // Qt 5.15 QImage::Format_Alpha8, Antialiasing, white brush, no pen, drawEllipse(QRect).
        // Allow a small difference in curve flattening and subpixel rounding.
        fun check(width: Int, height: Int, reference: IntArray) {
            assertTrue(Core.newDocument(width, height, 0))
            assertTrue(Core.selectEllipse(0, 0, width, height))
            assertEquals(SelectionShape.Ellipse, Core.info().selection?.shape)
            val coverage = savedCoverage("ellipse")
            assertEquals(reference.size, coverage.size)
            for (i in reference.indices) {
                assertEquals(reference[i].toDouble(), coverage[i].toDouble(), 8.0, "${width}x$height pixel $i")
                assertEquals(coverage[i], coverage[coverage.lastIndex - i])
            }
        }
        check(1, 1, intArrayOf(198))
        check(2, 2, IntArray(4) { 201 })
        check(3, 3, intArrayOf(115, 230, 115, 230, 255, 230, 115, 230, 115))
        check(4, 4, intArrayOf(
            76, 232, 232, 76,
            232, 255, 255, 232,
            232, 255, 255, 232,
            76, 232, 232, 76,
        ))
        check(4, 1, intArrayOf(153, 231, 231, 153))
        val left = intArrayOf(17, 50, 84, 118, 152, 182, 190, 196, 201, 206, 212, 218, 223, 228, 234, 240, 245, 250)
        check(37, 1, left + 255 + left.reversedArray())
        val half = intArrayOf(35, 104, 171, 194, 205, 217, 228, 239, 251)
        check(18, 1, half + half.reversedArray())
        val top = intArrayOf(
            19, 56, 92, 108, 121, 133, 146, 159, 171, 183, 187, 190, 193, 197, 200, 203,
            206, 209, 212, 215, 218, 221, 225, 228, 231, 234, 237, 240, 243, 247, 250, 253,
        )
        check(1, 65, top + 255 + top.reversedArray())
    }

    @Test fun ellipseTouchingCanvasEdgesPreservesCoverageOnCopyClearUndoAndReload() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, cyan))
        val area = SelectionRect(w - 19, h - 13, 19, 13, SelectionShape.Ellipse)
        assertTrue(Core.selectEllipse(area.x, area.y, area.width, area.height))
        assertEquals(area, Core.info().selection)
        val coverage = savedCoverage("ellipse")
        val copy = IntArray(area.width * area.height)
        assertTrue(Core.copySelection(copy))
        for (i in coverage.indices) {
            val x = i % w - area.x
            val y = i / w - area.y
            val alpha = if (x < 0 || y < 0) 0 else copy[y * area.width + x] ushr 24
            assertEquals(coverage[i], alpha)
        }
        assertTrue(coverage.any { it in 1..254 })
        assertEquals(0, coverage.last())
        assertEquals(255, coverage[(h - 7) * w + w - 10])
        assertTrue(Core.clearLayer())
        val erased = pixels()
        assertContentEquals(IntArray(w * h) { 255 - coverage[it] }, IntArray(w * h) { erased[it] ushr 24 })
        assertTrue(Core.undo())
        assertEquals(area, Core.info().selection)
        assertContentEquals(IntArray(w * h) { cyan }, pixels())
        assertTrue(Core.redo())
        assertContentEquals(erased, pixels())
        assertTrue(Core.deselect())
        assertTrue(Core.loadSelection("ellipse", 0))
        assertEquals(area, Core.info().selection)
        assertContentEquals(coverage, savedCoverage("reloaded"))
    }

    @Test fun overlappingEllipsesCombineFractionalPixelsByMaskMode() {
        assertTrue(Core.newDocument(5, 4, 0))
        assertTrue(Core.selectEllipse(0, 0, 4, 4))
        val left = savedCoverage("left")
        assertTrue(Core.selectEllipse(1, 0, 4, 4))
        val right = savedCoverage("right")
        for (mode in 1..3) {
            assertTrue(Core.loadSelection("left", 0))
            assertTrue(Core.selectEllipse(1, 0, 4, 4, mode))
            val expected = IntArray(left.size) {
                when (mode) {
                    1 -> maxOf(left[it], right[it])
                    2 -> (left[it] * (255 - right[it]) + 127) / 255
                    else -> minOf(left[it], right[it])
                }
            }
            assertContentEquals(expected, savedCoverage("mode$mode"))
        }
    }

    @Test fun ellipseClipsToneAndFilterPreviewsAndLayerSwitches() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.selectEllipse(52, 20, 24, 24))
        val area = SelectionRect(52, 20, 24, 24, SelectionShape.Ellipse)
        assertEquals(area, Core.info().selection)
        val coverage = savedCoverage("ellipse")
        assertTrue(coverage.any { it in 1..254 })
        val expected = IntArray(w * h) {
            val amount = coverage[it]
            0xff000000.toInt() or ((255 - amount) shl 16) or (amount * 0x0101)
        }
        val code = LayerAdjustment.Invert.encode()
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, h, 0, code))
        assertTrue(Core.applyPixelFilter(0, code))
        assertContentEquals(expected, pixels())
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        val table = IntArray(256) { (255 - it) * 0x010101 }
        assertContentEquals(preview, Core.renderTonePreview(w, h, table, false, 255))
        assertTrue(Core.applyTone(table, false, 255))
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        assertTrue(Core.filterLayer(Core.INVERT))
        assertContentEquals(expected, pixels())
        assertTrue(Core.addLayer("Other"))
        assertEquals(area, Core.info().selection)
        assertTrue(Core.fill(64, 32, -1))
        assertEquals(red, Core.pick(52, 20))
        assertEquals(-1, Core.pick(64, 32))
        assertTrue(Core.selectLayer(0))
        assertEquals(area, Core.info().selection)
    }

    @Test fun translatedLassoAndUndoRestoreTheOutlineAndRespectGaps() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, cyan))
        val xy = intArrayOf(2, 4, 18, 4, 18, 12, 10, 12, 10, 20, 2, 20)
        assertTrue(Core.selectLasso(xy))
        val from = assertNotNull(Core.info().selection)
        assertEquals(SelectionShape.Lasso(listOf(0, 0, 16, 0, 16, 8, 8, 8, 8, 16, 0, 16)), from.shape)
        assertTrue(Core.fill(2, 4, red))
        assertTrue(Core.moveSelection(24, 3))
        val to = from.copy(x = 26, y = 7)
        assertEquals(to, Core.info().selection)
        assertEquals(0, Core.pick(2, 4))
        assertEquals(cyan, Core.pick(14, 16))
        assertEquals(red, Core.pick(26, 7))
        assertEquals(cyan, Core.pick(38, 19))
        assertTrue(Core.undo())
        assertEquals(from, Core.info().selection)
        assertEquals(red, Core.pick(2, 4))
        assertTrue(Core.redo())
        assertEquals(to, Core.info().selection)
        assertTrue(Core.undo())
        val lassoState = Core.info()
        assertTrue(lassoState.canRedo)
        assertTrue(Core.selectEllipse(1, 1, 16, 16))
        val ellipse = lassoState.copy(
            selection = SelectionRect(1, 1, 16, 16, SelectionShape.Ellipse),
            undoCount = lassoState.undoCount + 1, redoCount = 0,
        )
        assertEquals(ellipse, Core.info())
        assertFalse(Core.redo())
        assertTrue(Core.undo())
        assertEquals(lassoState, Core.info())
        assertEquals(from, Core.info().selection)
        assertEquals(red, Core.pick(2, 4))
        assertTrue(Core.redo())
        assertEquals(ellipse, Core.info())
        assertEquals(red, Core.pick(2, 4))
    }

    @Test fun invalidOutlinesAreAtomicAndShapeDoesNotSurviveReplacement() {
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.fill(0, 0, cyan))
        assertTrue(Core.selectEllipse(0, 0, w, h))
        val before = Core.info()
        for (bad in listOf(
            intArrayOf(), intArrayOf(1, 1, 2, 2), intArrayOf(1, 1, 2, 2, 3, 3),
            intArrayOf(1, 1, 2, 2, 3, 1, 4), intArrayOf(0, 0, Int.MAX_VALUE, 12, 8, 7),
            IntArray(SelectionShape.MAX_POINTS * 2 + 2),
        )) assertFalse(Core.selectLasso(bad))
        assertFalse(Core.selectEllipse(-1, 0, 2, 2))
        assertFalse(Core.selectEllipse(0, 0, Int.MAX_VALUE, h))
        assertFalse(Core.selectEllipse(0, 0, w, 0))
        assertNull(Core.renderTransformPreview(w, h, 1f, 0f, 1f, 0f, 0f, true))
        // The bounding box touches one pixel but the ellipse is completely off canvas.
        assertFalse(Core.applyTransform(127f, 63f, 1f, 1f, 0f, true))
        assertFalse(Core.resizeCanvas(40, 30, w, 0))
        assertFalse(Core.resizeImage(40, 0, false))
        assertEquals(before, Core.info())
        assertContentEquals(IntArray(w * h) { cyan }, pixels())
        assertTrue(Core.setSelection(0, 0, w, h))
        assertEquals(SelectionShape.Rectangle, Core.info().selection?.shape)
        assertTrue(Core.selectLasso(lasso))
        assertTrue(Core.deselect())
        assertNull(Core.info().selection)
        assertTrue(Core.selectLasso(lasso))
        assertTrue(Core.newDocument(w, h, 0))
        assertNull(Core.info().selection)
        assertTrue(Core.fill(0, 0, -1))
        assertContentEquals(IntArray(w * h) { -1 }, pixels())
    }
}
