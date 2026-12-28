// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class LayerTransformTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()

    @AfterTest
    fun close() = Core.closeDocument()

    private fun open(w: Int, h: Int, data: IntArray) {
        val layers = listOf(LayerInfo(1, "Paint", true, 255))
        assertTrue(Core.replaceDocument(w, h, layers, arrayOf(data), 0))
    }

    private fun pixels(layer: Int = 0): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.readLayer(layer, it)) }
    }

    private fun frame(): ByteArray {
        val info = Core.info()
        return ByteArray(info.width * info.height * 4).also { assertTrue(Core.renderFrame(it)) }
    }

    private fun transform(
        tx: Float = 0f, ty: Float = 0f, sx: Float = 1f, sy: Float = 1f,
        angle: Float = 0f, nearest: Boolean = false,
    ) = Core.applyTransform(tx, ty, sx, sy, angle, nearest)

    private fun preview(
        width: Int = 1, height: Int = 1, tx: Float = 0f, ty: Float = 0f,
        sx: Float = 1f, sy: Float = 1f, angle: Float = 0f, nearest: Boolean = false,
    ) = Core.renderTransformPreview(width, height, tx, ty, sx, sy, angle, nearest)

    @Test
    fun integerTranslationsAgreeWithMoveSelectionEvenWithOverlapAndHiddenRgb() {
        val original = IntArray(11 * 7) { i -> if (i % 7 == 0) 0x00123456 else i * 0x27239921 }
        for ((dx, dy) in listOf(1 to 0, -1 to 1, 4 to 2, -2 to -1)) {
            fun reset() {
                open(11, 7, original)
                assertTrue(Core.setSelection(2, 1, 5, 4))
            }
            reset()
            assertTrue(Core.moveSelection(dx, dy))
            val expected = pixels()
            val selection = Core.info().selection
            for (nearest in listOf(false, true)) {
                reset()
                val before = Core.info()
                val display = preview(11, 7, dx.toFloat(), dy.toFloat(), nearest = nearest)
                assertTrue(transform(dx.toFloat(), dy.toFloat(), nearest = nearest))
                assertContentEquals(expected, pixels())
                assertContentEquals(assertNotNull(display), frame())
                assertEquals(selection, Core.info().selection)
                val after = Core.info()
                assertTrue(Core.undo())
                assertEquals(before.copy(redoCount = 1), Core.info())
                assertContentEquals(original, pixels())
                assertTrue(Core.redo())
                assertEquals(after, Core.info())
                assertContentEquals(expected, pixels())
            }
        }
    }

    @Test
    fun quarterTurnsAndMirrorsAreExactAndDoNotCreateASelection() {
        val original = IntArray(9) { 0xff000001.toInt() + it }
        fun check(sx: Float, sy: Float, angle: Float, vararg order: Int) {
            for (nearest in listOf(false, true)) {
                open(3, 3, original)
                assertTrue(transform(sx = sx, sy = sy, angle = angle, nearest = nearest))
                assertContentEquals(IntArray(9) { original[order[it] - 1] }, pixels())
                assertNull(Core.info().selection)
                assertTrue(Core.undo())
                assertContentEquals(original, pixels())
            }
        }
        check(1f, 1f, 90f, 7, 4, 1, 8, 5, 2, 9, 6, 3)
        check(1f, 1f, -90f, 3, 6, 9, 2, 5, 8, 1, 4, 7)
        check(-1f, 1f, 0f, 3, 2, 1, 6, 5, 4, 9, 8, 7)
        check(1f, -1f, 0f, 7, 8, 9, 4, 5, 6, 1, 2, 3)
        for (angle in listOf(-180f, 180f)) check(1f, 1f, angle, 9, 8, 7, 6, 5, 4, 3, 2, 1)
    }

    @Test
    fun signedScalingPrecedesClockwiseRotationAndTranslationAboutTheSelectionCenter() {
        val original = IntArray(50)
        intArrayOf(red, green, blue).copyInto(original, 12)
        original[23] = -1
        open(10, 5, original)
        assertTrue(Core.setSelection(2, 1, 3, 1))
        assertTrue(transform(tx = 3f, ty = 1f, sx = -1f, angle = 90f))
        val expected = IntArray(50)
        expected[16] = blue
        expected[26] = green
        expected[36] = red
        expected[23] = -1
        assertContentEquals(expected, pixels())
        assertEquals(SelectionRect(6, 1, 1, 3), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(SelectionRect(2, 1, 3, 1), Core.info().selection)
    }

    @Test
    fun fractionalSinglePixelUsesAssociatedCoverageAndCompositesOverTheUncutArea() {
        open(4, 1, intArrayOf(green, red, blue, 0))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        assertTrue(transform(tx = .5f))
        assertContentEquals(intArrayOf(green, 0x80ff0000.toInt(), 0xff80007f.toInt(), 0), pixels())
        assertTrue(Core.saveSelection("a", "Half"))
        assertContentEquals(byteArrayOf(0, -128, -128, 0), Core.storedSelectionMask("a"))
        open(2, 2, intArrayOf(red, 0, 0, 0))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(transform(.5f, .5f))
        assertContentEquals(IntArray(4) { 0x40ff0000 }, pixels())
        assertTrue(Core.undo())
        assertTrue(transform(.51f, .51f, nearest = true))
        assertContentEquals(intArrayOf(0, 0, 0, red), pixels())
    }

    @Test
    fun nearestDiagonalTiesConsistentlyUseThePositiveSideOfATexelBoundary() {
        val data = IntArray(64) { blue }.also { it[4 * 8 + 6] = red }
        for (angle in listOf(-45f, 45f)) {
            open(8, 8, data)
            assertTrue(transform(sx = 2f, sy = .5f, angle = angle, nearest = true))
            assertEquals(red, Core.pick(7, if (angle < 0) 0 else 7))
        }
    }

    @Test
    fun rotatingOneSelectedPixelPreservesItsTotalCoverage() {
        open(3, 3, IntArray(9).also { it[4] = red })
        assertTrue(Core.setSelection(1, 1, 1, 1))
        assertTrue(transform(angle = 45f))
        val alpha = pixels().map { it ushr 24 }
        assertEquals(listOf(0, 11, 0, 11, 211, 11, 0, 11, 0), alpha)
        assertEquals(255, alpha.sum())
        assertTrue(Core.saveSelection("a", "Rotated"))
        assertContentEquals(alpha.map { it.toByte() }.toByteArray(), Core.storedSelectionMask("a"))
    }

    @Test
    fun smoothEnlargementDoesNotBorrowHiddenOrUnselectedColor() {
        open(6, 1, intArrayOf(green, 0, red, 0x0000ff00, 0, blue))
        assertTrue(Core.setSelection(2, 0, 2, 1))
        assertTrue(transform(sx = 2f))
        assertContentEquals(intArrayOf(green, red, 0xbfff0000.toInt(), 0x40ff0000, 0, blue), pixels())
        assertEquals(SelectionRect(1, 0, 4, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertTrue(transform(sx = 2f, nearest = true))
        assertContentEquals(intArrayOf(green, red, red, 0, 0, blue), pixels())
    }

    @Test
    fun reductionIntegratesEveryCoveredSourcePixel() {
        open(4, 1, intArrayOf(red, 0x0000ff00, blue, 0))
        assertTrue(transform(tx = .5f, sx = .25f))
        assertContentEquals(intArrayOf(0, 0, 0x80800080.toInt(), 0), pixels())
        assertTrue(Core.undo())
        assertTrue(transform(tx = .5f, sx = .25f, nearest = true))
        assertContentEquals(intArrayOf(0, 0, blue, 0), pixels())
        open(100, 100, IntArray(10000) { if (it % 2 == 0) red else blue })
        assertTrue(transform(.5f, .5f, .01f, -.01f))
        val shrunk = pixels()
        assertEquals(1, shrunk.count { it != 0 })
        assertEquals(0xff800080.toInt(), shrunk[5050])
    }

    @Test
    fun axisAlignedPartialClipRestoresTheOriginalSelectionOnUndo() {
        open(5, 1, intArrayOf(red, blue, green, 0, 0))
        assertTrue(Core.setSelection(0, 0, 3, 1))
        val before = Core.info()
        assertTrue(transform(tx = -2f))
        assertContentEquals(intArrayOf(green, 0, 0, 0, 0), pixels())
        assertEquals(SelectionRect(0, 0, 1, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(before.selection, Core.info().selection)
        assertTrue(Core.redo())
        assertEquals(SelectionRect(0, 0, 1, 1), Core.info().selection)
    }

    @Test
    fun anOverlappingBoundingBoxAloneCannotCommitAnOffCanvasQuad() {
        open(4, 4, IntArray(16) { red })
        assertTrue(Core.setSelection(0, 0, 4, 4))
        val before = Core.info()
        for (nearest in listOf(false, true)) {
            // The bounding box crosses both axes near the origin, but the diamond misses the canvas.
            assertContentEquals(ByteArray(64), preview(4, 4, -4f, -4f, angle = 45f, nearest = nearest))
            assertFalse(transform(-4f, -4f, angle = 45f, nearest = nearest))
            assertFalse(transform(tx = 4f, nearest = nearest))
            assertFalse(transform(ty = -4f, nearest = nearest))
            assertEquals(before, Core.info())
            assertTrue(pixels().all { it == red })
        }
        assertTrue(transform(-2.75f, -2.75f, angle = 45f, nearest = true))
        assertEquals(SelectionRect(0, 0, 1, 1), Core.info().selection)
        assertContentEquals(IntArray(16) { if (it == 0) red else 0 }, pixels())
    }

    @Test
    fun previewReachesEmptyTilesAndMatchesTheAppliedProjectionAcrossBlendModes() {
        val w = 133
        val h = 67
        val source = Array(4) { n -> IntArray(w * h) { (it + n * 851) * 0x34179521 } }
        source[1].fill(0)
        for (y in 8..19) for (x in 4..12) source[1][y * w + x] = (y * 31 + x) * 0x951223
        val rects = IntArray(32)
        for ((index, mode) in Core.BLEND_MODES.withIndex()) {
            val layers = listOf(
                LayerInfo(1, "Base", true, 215),
                LayerInfo(2, "Active", true, 189, blendMode = mode),
                LayerInfo(3, "Hidden", false, 255),
                LayerInfo(4, "Top", true, 111, blendMode = "overlay"),
            )
            assertTrue(Core.replaceDocument(w, h, layers, source, 1))
            assertTrue(Core.setSelection(4, 8, 9, 12))
            val before = Core.info()
            val nearest = index % 2 == 1
            fun project(width: Int, height: Int) = assertNotNull(
                preview(width, height, 109.75f, 42.5f, -2.5f, .71f, 33f, nearest),
            )
            val expected = project(w, h)
            assertEquals(1, Core.beginRenderTiles(rects))
            val small = project(43, 31)
            assertEquals(0, Core.beginRenderTiles(rects))
            assertEquals(before, Core.info())
            assertContentEquals(source[1], pixels(1))
            assertTrue(transform(109.75f, 42.5f, -2.5f, .71f, 33f, nearest))
            assertContentEquals(expected, frame(), mode)
            assertTrue(pixels(1).withIndex().any { (i, color) -> color != 0 && i % w >= 64 })
            val reduced = ByteArray(small.size) { byte ->
                val x = (2 * (byte / 4 % 43) + 1) * w / 86
                val y = (2 * (byte / 4 / 43) + 1) * h / 62
                expected[(y * w + x) * 4 + byte % 4]
            }
            assertContentEquals(reduced, small)
            for (i in listOf(0, 2, 3)) assertContentEquals(source[i], pixels(i))
            val after = Core.info()
            assertEquals(before.layers, after.layers)
            assertTrue(Core.undo())
            assertEquals(before.selection, Core.info().selection)
            assertContentEquals(source[1], pixels(1))
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            assertContentEquals(expected, frame())
        }
    }

    @Test
    fun identityAndUnchangedResultsKeepHistoryAndDamage() {
        val initial = intArrayOf(red, 0x00123456, 0, 0)
        open(4, 1, initial)
        assertTrue(transform(tx = 1f))
        assertTrue(Core.undo())
        val before = Core.info()
        val rects = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(transform())
        assertTrue(transform(sx = -1f, sy = -1f, angle = 180f))
        assertContentEquals(frame(), preview(4, 1))
        assertEquals(before, Core.info())
        assertContentEquals(initial, pixels())
        assertEquals(0, Core.beginRenderTiles(rects))
        assertTrue(Core.redo())
        open(3, 3, IntArray(9) { green })
        assertTrue(transform(angle = -90f))
        assertFalse(Core.info().canUndo)
    }

    @Test
    fun translatingAnEmptySelectionChangesOnlyTheMaskAndHistory() {
        val initial = intArrayOf(red, 0x00123456, 0, 0)
        for (useTransform in listOf(false, true)) {
            open(4, 1, initial)
            val rects = IntArray(32)
            assertEquals(1, Core.beginRenderTiles(rects))
            val before = Core.info()
            assertTrue(Core.setSelection(2, 0, 1, 1))
            val selected = before.copy(selection = SelectionRect(2, 0, 1, 1), undoCount = 1)
            assertEquals(selected, Core.info())
            assertTrue(if (useTransform) transform(tx = 1f) else Core.moveSelection(1, 0))
            val moved = before.copy(selection = SelectionRect(3, 0, 1, 1), undoCount = 2)
            assertEquals(moved, Core.info())
            assertTrue(Core.undo())
            assertEquals(selected.copy(redoCount = 1), Core.info())
            assertTrue(Core.redo())
            assertEquals(moved, Core.info())
            assertContentEquals(initial, pixels())
            assertEquals(0, Core.beginRenderTiles(rects))
        }
    }

    @Test
    fun tinyAndExtremeGeometryRemainBounded() {
        open(1, 1, intArrayOf(red))
        val large = assertNotNull(preview(512, 512, sx = 16f, sy = -16f, angle = 45f))
        assertEquals(512 * 512 * 4, large.size)
        assertContentEquals(byteArrayOf(0, 0, -1, -1), large.copyOf(4))
        assertContentEquals(ByteArray(4), preview(tx = -32768f, ty = 32768f))
        assertFalse(transform(tx = 32768f, ty = -32768f))
        open(Core.MAX_SIDE, 1, IntArray(Core.MAX_SIDE) { if (it == 0) blue else 0 })
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(transform(tx = Core.MAX_SIDE - 1f))
        assertEquals(blue, Core.pick(Core.MAX_SIDE - 1, 0))
        assertEquals(SelectionRect(Core.MAX_SIDE - 1, 0, 1, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(blue, Core.pick(0, 0))
    }

    @Test
    fun invalidOrUneditableTransformsAreRejectedWithoutDisturbingAnActiveStroke() {
        fun reject(tx: Float = 0f, ty: Float = 0f, sx: Float = 1f, sy: Float = 1f, angle: Float = 0f) {
            assertNull(preview(1, 1, tx, ty, sx, sy, angle))
            assertFalse(transform(tx, ty, sx, sy, angle))
        }
        Core.closeDocument()
        reject()
        open(2, 1, intArrayOf(red, blue))
        val before = Core.info()
        for (bad in listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, 32769f, -32769f)) {
            reject(tx = bad)
            reject(ty = bad)
            reject(sx = bad)
            reject(sy = bad)
            reject(angle = bad)
        }
        for (bad in listOf(0f, -.009f, .009f, -16.01f, 16.01f)) {
            reject(sx = bad)
            reject(sy = bad)
        }
        for (angle in listOf(-180.1f, 180.1f)) reject(angle = angle)
        for (size in listOf(Int.MIN_VALUE, 0, 513, Int.MAX_VALUE)) {
            assertNull(preview(width = size))
            assertNull(preview(height = size))
        }
        assertEquals(before, Core.info())
        assertTrue(Core.beginStroke(.5f, .5f, 1f, -1, 1f, Core.ROUND))
        val display = frame()
        reject()
        assertContentEquals(display, frame())
        Core.cancelStroke()
        assertTrue(Core.setLayerAlphaLocked(0, true))
        reject()
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(Core.setLayerLocked(0, true))
        reject()
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        reject()
    }
}
