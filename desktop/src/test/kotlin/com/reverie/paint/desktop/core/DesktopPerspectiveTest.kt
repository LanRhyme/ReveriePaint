// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopPerspectiveTest {
    private val width = 16
    private val height = 8
    private val size = width * height
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val single = intArrayOf(0)
    private val box = intArrayOf(0, 1, 4, 4)
    private val trapezoid = floatArrayOf(6f, 0f, 10f, 0f, 12f, 8f, 4f, 8f)
    private val source = IntArray(size) { i ->
        if (i % width < 4 && i / width in 1..4) 0xff000000.toInt() or (i * 0x010203) else 0
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun open() {
        assertTrue(Core.replaceDocument(width, height, listOf(ink), arrayOf(source), 0))
        assertContentEquals(box, Core.transformBounds(single))
    }

    private fun pixels(layer: Int = 0) = IntArray(size).also { assertTrue(Core.readLayer(layer, it)) }
    private fun frame() = ByteArray(size * 4).also { assertTrue(Core.renderFrame(it)) }

    // Non-neutral affine values deliberately exercise the absolute document-coordinate contract.
    private fun preview(quad: FloatArray, nearest: Boolean = true, targets: IntArray = single, mode: Int = 0) =
        Core.renderLayersTransform(width, height, targets, box, 2f, 1f, .5f, 2f, 30f, nearest, mode, quad)

    private fun commit(quad: FloatArray, nearest: Boolean = true, targets: IntArray = single, mode: Int = 0) =
        Core.applyLayersTransform(targets, box, 2f, 1f, .5f, 2f, 30f, nearest, mode, quad)

    @Test fun sameLayerShearCopiesTheInkAndNeverLeavesTheOriginalSelectionCutOut() {
        open()
        assertTrue(Core.setSelection(0, 1, 4, 4))
        val original = Core.info()
        for (shift in listOf(-.5f, 0f)) for (mirrored in listOf(false, true)) {
            val left = shift + if (mirrored) 10f else 6f
            val right = shift + if (mirrored) 6f else 10f
            val q = floatArrayOf(left, 1f, right, 1f, right + 4f, 5f, left + 4f, 5f)
            val projected = assertNotNull(preview(q, mode = 2))
            assertContentEquals(source, pixels())
            assertTrue(commit(q, mode = 2))
            assertContentEquals(projected, frame())
            assertNull(Core.info().selection)
            val expected = source.copyOf()
            for (row in 0..3) for (x in 4 until width) {
                val start = (row + 1) * width
                // Invert this unit shear analytically. Exact texel boundaries sample their positive side.
                val local = (x + .5f) - (left + row + .5f)
                val column = kotlin.math.floor(if (mirrored) -local else local).toInt()
                if (column in 0..3) expected[start + x] = source[start + column]
            }
            assertContentEquals(expected, pixels())
            assertTrue(Core.undo())
            assertContentEquals(source, pixels())
            assertEquals(original.selection, Core.info().selection)
            assertTrue(Core.redo())
            assertContentEquals(expected, pixels())
            assertTrue(Core.undo())
        }
    }

    @Test fun copyAcceptsRoundingOnTheFarCornerButRejectsActualPerspective() {
        open()
        assertTrue(Core.setSelection(0, 1, 4, 4))
        val q = floatArrayOf(5f, 1f, 9f, 1f, 11f, 5f, 7f, 5f)
        val exact = assertNotNull(preview(q, mode = 2))
        q[4] += .000001f
        assertContentEquals(exact, preview(q, mode = 2))
        q[4] += .1f
        assertNull(preview(q, mode = 2))
        assertFalse(commit(q, mode = 2))
        assertContentEquals(source, pixels())
    }

    // With the width doubling from 4 to 8, the source's halfway row projects to y = 8/3.
    // A fifth column represents selection coverage beyond the content bounds.
    private fun sourceIndex(i: Int, columns: Int = 4, flip: Boolean = false): Int? {
        val x = i % width + .5
        val y = i / width + .5
        val u = ((if (flip) width - x else x) - 6 + y / 4) / (1 + y / 8)
        val v = 8 * y / (8 + y)
        return if (u < 0 || u >= columns) null else (1 + v.toInt()) * width + u.toInt()
    }

    @Test fun bothWindingsProjectEveryTexelByPerspectiveAndKeepPreviewReadOnly() {
        val flipped = floatArrayOf(10f, 0f, 6f, 0f, 4f, 8f, 12f, 8f)
        for (flip in listOf(false, true)) {
            open()
            val quad = if (flip) flipped else trapezoid
            val before = Core.info()
            val expected = IntArray(size) { i -> sourceIndex(i, flip = flip)?.let { source[it] } ?: 0 }
            val projected = assertNotNull(preview(quad))
            assertContentEquals(source, pixels())
            assertEquals(before, Core.info())
            assertTrue(commit(quad))
            assertContentEquals(expected, pixels())
            assertContentEquals(projected, frame())
            assertNull(Core.info().selection)
        }
    }

    @Test fun smoothingInterpolatesInteriorColorsAndClipsAtTheDocumentEdge() {
        open()
        val quad = trapezoid.copyOf().also { it[4] = 20f }
        val smooth = assertNotNull(preview(quad, nearest = false))
        assertFalse(smooth.contentEquals(assertNotNull(preview(quad))))
        assertTrue(commit(quad, nearest = false))
        assertContentEquals(smooth, frame())
        val result = pixels()
        assertTrue(result.last() ushr 24 > 0)
        assertTrue(result.any { it ushr 24 == 255 && it !in source })
        assertTrue(result.any { it ushr 24 in 1..254 })
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
    }

    @Test fun softMaskHolesAndEmptyMarginsFollowTheSharedPivotAndCutClearsTheSelection() {
        val red = 0xffff0000.toInt()
        val blue = 0xff0000ff.toInt()
        val lower = IntArray(size) { if (it / width in 1..4 && it % width < 2) red else 0 }
        val upper = IntArray(size) { if (it / width in 1..4 && it % width in 2..3) blue else 0 }
        val blank = IntArray(size)
        val mask = ByteArray(size)
        for (y in 1..4) byteArrayOf(-1, -128, 64, -1, 17).copyInto(mask, y * width)
        mask[2 * width + 1] = 0
        val targets = intArrayOf(2, 1, 0)
        for (mode in listOf(0, 1)) {
            assertTrue(Core.replaceDocument(
                width, height, listOf(ink, ink, ink), arrayOf(lower, upper, blank), 0,
                selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(mask),
            ))
            assertTrue(Core.loadSelection("soft", 0))
            assertContentEquals(box, Core.transformBounds(targets, mode))
            val before = Core.info()
            val projected = assertNotNull(preview(trapezoid, targets = targets, mode = mode))
            assertEquals(before, Core.info())
            assertTrue(commit(trapezoid, targets = targets, mode = mode))
            val after = Core.info()
            assertEquals(before.undoCount + 1, after.undoCount)
            assertContentEquals(projected, frame())
            assertContentEquals(blank, pixels(2))
            val a = pixels(0)
            val b = pixels(1)
            assertEquals(0x7fff0000, a[width + 1])
            assertEquals(red, a[2 * width + 1])
            assertEquals(0xbf0000ff.toInt(), b[width + 2])
            assertEquals(0x80ff0000.toInt(), a[7])
            assertEquals(0, a[width + 7])
            assertEquals(0x400000ff, b[8])
            assertEquals(blue, b[9])
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(lower, pixels(0))
            assertContentEquals(upper, pixels(1))
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            assertContentEquals(projected, frame())
            if (mode == 0) {
                assertTrue(Core.saveSelection("mapped", "Mapped"))
                val expected = ByteArray(size) { i -> sourceIndex(i, columns = 5)?.let { mask[it] } ?: 0 }
                assertContentEquals(expected, Core.storedSelectionMask("mapped"))
            } else {
                assertNull(after.selection)
            }
            assertContentEquals(mask, Core.storedSelectionMask("soft"))
        }
    }

    @Test fun selectionExtendingAcrossTheVanishingLineStaysOnTheVisibleSide() {
        open()
        assertTrue(Core.setSelection(0, 1, 4, 7))
        assertContentEquals(box, Core.transformBounds(single))
        // Widening from 1 to 9 puts the projective pole at document y = 5.5 in the empty margin.
        // Extending through it would incorrectly select rows above the top edge of the trapezoid.
        val quad = floatArrayOf(7.5f, 4f, 8.5f, 4f, 12.5f, 6f, 3.5f, 6f)
        val projected = assertNotNull(preview(quad))
        assertTrue(commit(quad))
        assertContentEquals(projected, frame())
        assertTrue(Core.saveSelection("mapped", "Mapped"))
        val mapped = assertNotNull(Core.storedSelectionMask("mapped"))
        assertTrue((0 until 4 * width).all { mapped[it] == 0.toByte() })
        for (y in 4 until height) assertEquals((-1).toByte(), mapped[y * width + 8])
        assertEquals(0, pixels()[7 * width + 8])
    }

    @Test fun integralTranslationMatchesAffineTransformAndIdentityPreservesRedo() {
        open()
        assertTrue(Core.setSelection(0, 1, 4, 4))
        assertTrue(Core.applyLayersTransform(single, box, 2f, 1f, 1f, 1f, 0f, false))
        val expected = pixels()
        val selection = Core.info().selection
        assertTrue(Core.undo())
        val before = Core.info()
        val identity = floatArrayOf(0f, 1f, 4f, 1f, 4f, 5f, 0f, 5f)
        assertTrue(commit(identity, nearest = false))
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        val moved = floatArrayOf(2f, 2f, 6f, 2f, 6f, 6f, 2f, 6f)
        val projected = assertNotNull(preview(moved, nearest = false))
        assertTrue(commit(moved, nearest = false))
        assertContentEquals(expected, pixels())
        assertContentEquals(projected, frame())
        assertEquals(selection, Core.info().selection)
    }

    @Test fun malformedQuadsCopyModeAndStaleBoundsNeverMutateTheDocument() {
        open()
        assertTrue(Core.setSelection(0, 1, 4, 4))
        val before = Core.info()
        for (bad in listOf(
            floatArrayOf(), trapezoid.copyOf(7), trapezoid.copyOf(9), FloatArray(8),
            trapezoid.copyOf().also { it[2] = Float.NaN },
            trapezoid.copyOf().also { it[5] = Float.POSITIVE_INFINITY },
            trapezoid.copyOf().also { it[4] = 1048577f },
            floatArrayOf(0f, 0f, 4f, 0f, 2f, 0f, 0f, 4f),
            floatArrayOf(0f, 0f, 4f, 0f, 1f, 1f, 0f, 4f),
            floatArrayOf(0f, 0f, 4f, 4f, 4f, 0f, 0f, 4f),
        )) {
            assertNull(preview(bad), bad.contentToString())
            assertFalse(commit(bad), bad.contentToString())
        }
        assertNull(preview(trapezoid, mode = 2))
        assertFalse(commit(trapezoid, mode = 2))
        assertFalse(commit(floatArrayOf(18f, 0f, 22f, 0f, 24f, 8f, 16f, 8f)))
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        assertNotNull(preview(trapezoid))
        assertTrue(Core.setSelection(1, 1, 3, 4))
        val changed = Core.info()
        assertFalse(commit(trapezoid))
        assertEquals(changed, Core.info())
        assertContentEquals(source, pixels())
    }
}
