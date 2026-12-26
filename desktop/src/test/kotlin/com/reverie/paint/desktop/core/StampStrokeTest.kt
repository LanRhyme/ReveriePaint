// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class StampStrokeTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private fun begin(
        x: Float = .5f, y: Float = .5f, pressure: Float = 1f, color: Int = -1, size: Float = 1f,
        width: Int = 1, height: Int = 1, mask: ByteArray = byteArrayOf(-1), spacing: Float = 1f,
        angle: Float = 0f, erase: Boolean = false, copies: FloatArray = floatArrayOf(),
    ) = Core.beginStampStroke(x, y, pressure, color, size, width, height, mask, spacing, angle, erase, copies)

    private fun move(vararg points: Float) = assertTrue(Core.moveStroke(points, points.size / 3))

    private fun pixels(): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.render(it)) }
    }

    private fun alphas() = pixels().map { it ushr 24 }.toIntArray()

    @Test
    fun rectangularTipRotatesClockwiseAboutItsCenter() {
        fun check(width: Int, height: Int, angle: Float, vararg expected: Int) {
            assertTrue(Core.newDocument(width, height, 0))
            val mask = byteArrayOf(-1, -128, 0, 0, 64, -1)
            assertTrue(begin(width / 2f, height / 2f, size = 3f, width = 3, height = 2, mask = mask, angle = angle))
            assertContentEquals(expected, alphas())
            assertTrue(Core.endStroke())
            assertContentEquals(expected, alphas())
        }
        check(3, 2, 0f, 255, 128, 0, 0, 64, 255)
        check(2, 3, 90f, 0, 255, 64, 128, 255, 0)
        check(2, 3, -90f, 0, 255, 128, 64, 255, 0)
        for (angle in listOf(-180f, 180f)) check(3, 2, angle, 255, 64, 0, 0, 128, 255)
    }

    @Test
    fun spacingContinuesAcrossCornersAndBatchesWithoutAnExtraTailDab() {
        assertTrue(Core.newDocument(3, 5, 0))
        val expected = IntArray(15).also { it[0] = -1; it[4] = -1; it[10] = -1 }
        assertTrue(begin(spacing = 2f))
        move(1.5f, .5f, 1f, 1.5f, 4.5f, 1f)
        assertContentEquals(expected, pixels())
        Core.cancelStroke()
        assertTrue(begin(spacing = 2f))
        move(1.5f, .5f, 1f)
        move(1.5f, 2f, 1f)
        move(1.5f, 4.5f, 1f)
        assertTrue(Core.endStroke())
        assertContentEquals(expected, pixels())
    }

    @Test
    fun copiesTransformTipAndPathAndRetainTheInitialArrays() {
        assertTrue(Core.newDocument(8, 5, 0))
        val mirror = floatArrayOf(-1f, 0f, 8f, 0f, 1f, 0f)
        val tip = byteArrayOf(-1, 64, -128, 0)
        assertTrue(begin(2f, 1f, size = 2f, width = 2, height = 2, mask = tip, angle = 90f, copies = mirror))
        tip.fill(0)
        mirror.fill(Float.NaN)
        move(2f, 3f, 1f)
        val rows = intArrayOf(0, 128, 255, 0, 0, 255, 128, 0, 0, 0, 64, 0, 0, 64, 0, 0)
        assertContentEquals(rows + rows + IntArray(8), alphas())
        Core.cancelStroke()
        val rotate = floatArrayOf(0f, -1f, 8f, 1f, 0f, 0f)
        assertTrue(begin(1f, 1.5f, size = 2f, width = 2, mask = byteArrayOf(-1, 0), copies = rotate))
        val expected = IntArray(40).also { it[8] = -1; it[6] = -1 }
        assertContentEquals(expected, pixels())
    }

    @Test
    fun enlargementInterpolatesTexelsAndReductionPreservesAverageCoverage() {
        assertTrue(Core.newDocument(6, 2, 0))
        assertTrue(begin(3f, 1f, size = 4f, width = 2, mask = byteArrayOf(-1, 0)))
        val row = intArrayOf(0, 255, 191, 64, 0, 0)
        assertContentEquals(row + row, alphas())
        Core.cancelStroke()
        val sparse = ByteArray(9).also { it[4] = -1 }
        assertTrue(begin(width = 3, height = 3, mask = sparse))
        assertEquals(28, Core.pick(0, 0) ushr 24)
        Core.cancelStroke()
        val stripes = ByteArray(512 * 512) { if (it % 2 == 0) -1 else 0 }
        assertTrue(begin(width = 512, height = 512, mask = stripes))
        assertEquals(128, Core.pick(0, 0) ushr 24)
        Core.cancelStroke()
        assertTrue(begin(size = .5f))
        assertEquals(64, Core.pick(0, 0) ushr 24)
        Core.cancelStroke()
        assertTrue(begin(x = 0f))
        assertEquals(128, Core.pick(0, 0) ushr 24)
    }

    @Test
    fun pressureScalesCoverageAndSizeAndInterpolatesAlongTheSegment() {
        assertTrue(Core.newDocument(11, 11, 0))
        assertTrue(begin(5.5f, 5.5f, pressure = 0f, size = 9f))
        assertTrue(pixels().all { it == 0 })
        move(5.5f, 5.5f, .25f)
        assertEquals(128, Core.pick(5, 5) ushr 24)
        assertEquals(0, Core.pick(8, 5))
        move(5.5f, 5.5f, 1f)
        assertEquals(-1, Core.pick(8, 5))
        Core.cancelStroke()
        assertTrue(begin(pressure = 0f))
        move(2.5f, .5f, 1f)
        assertContentEquals(intArrayOf(0, 60, 255, 0), alphas().copyOf(4))
    }

    @Test
    fun overlappingCopiesAndRepeatedDabsUseOneMaskAndOneUndoStep() {
        assertTrue(Core.newDocument(7, 2, 0))
        val before = Core.info()
        val reflection = floatArrayOf(-1f, 0f, 7f, 0f, 1f, 0f)
        val ink = 0x80442211.toInt()
        assertTrue(begin(color = ink, copies = reflection + reflection))
        move(6.5f, .5f, 1f, .5f, .5f, 1f)
        val expected = IntArray(7) { ink } + IntArray(7)
        assertContentEquals(expected, pixels())
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertEquals(before.revision, Core.info().revision)
        assertFalse(Core.info().canUndo)
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(expected, pixels())
    }

    @Test
    fun overlappingCopiesMatchTheMaximumOfIndependentImpressions() {
        assertTrue(Core.newDocument(63, 52, 0))
        val mask = ByteArray(89 * 91) { ((it % 89) * 2 + (it / 89) / 2).toByte() }
        val copies = FloatArray(8 * 6)
        val expected = IntArray(63 * 52)
        for (i in 0..8) {
            if (i > 0) floatArrayOf(1f, 0f, i.toFloat(), 0f, 1f, 0f).copyInto(copies, (i - 1) * 6)
            assertTrue(begin(28f + i, 24f, .8f, size = 48f, width = 89, height = 91, mask = mask, angle = 37f))
            alphas().forEachIndexed { index, value -> expected[index] = maxOf(expected[index], value) }
            Core.cancelStroke()
        }
        assertTrue(begin(28f, 24f, .8f, size = 48f, width = 89, height = 91, mask = mask, angle = 37f, copies = copies))
        assertContentEquals(expected, alphas())
    }

    @Test
    fun selectionAlphaLockAndErasingAffectOnlyEditablePixels() {
        val layer = LayerInfo(1, "Ink", true, 255, alphaLocked = true)
        val source = intArrayOf(-1, 0x40010203, 0x00223344, -1, -1)
        assertTrue(Core.replaceDocument(5, 1, listOf(layer), arrayOf(source), 0))
        assertTrue(Core.setSelection(1, 0, 3, 1))
        assertFalse(begin(erase = true))
        assertTrue(begin(2.5f, color = 0xff000000.toInt(), size = 5f))
        assertTrue(Core.endStroke())
        val expected = intArrayOf(-1, 0x40000000, source[2], 0xff000000.toInt(), -1)
        assertContentEquals(expected, IntArray(5).also { assertTrue(Core.readLayer(0, it)) })
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(begin(2.5f, color = 0x80ffffff.toInt(), size = 5f, erase = true, mask = byteArrayOf(-128)))
        assertContentEquals(intArrayOf(255, 48, 0, 191, 255), alphas())
        Core.cancelStroke()
        assertTrue(begin(2.5f, size = 5f, erase = true))
        assertTrue(Core.endStroke())
        assertContentEquals(intArrayOf(255, 0, 0, 0, 255), alphas())
        assertTrue(Core.undo())
        assertContentEquals(expected, IntArray(5).also { assertTrue(Core.readLayer(0, it)) })
        assertEquals(SelectionRect(1, 0, 3, 1), Core.info().selection)
    }

    @Test
    fun clippingExtremeCoordinatesPreservesPhaseAndIncludesOffscreenCopies() {
        assertTrue(Core.newDocument(17, 3, 0))
        assertTrue(begin(spacing = 2f))
        move(-1048576f, .5f, 1f, 1048576f, .5f, 1f)
        // The turn at -1048576 shifts the return dabs to 1.5, 3.5, ... .
        assertContentEquals(IntArray(51) { if (it == 0 || it < 17 && it % 2 == 1) -1 else 0 }, pixels())
        Core.cancelStroke()
        val shift = floatArrayOf(1f, 0f, -32768f, 0f, 1f, 1f)
        assertTrue(begin(copies = shift))
        move(32775.5f, .5f, 1f)
        assertContentEquals(IntArray(51) { if (it < 25) -1 else 0 }, pixels())
        Core.cancelStroke()
        assertTrue(begin(size = .5f, spacing = .05f))
        move(1048576f, 1048576f, 1f, -1048576f, -1048576f, 1f)
        assertEquals(64, Core.pick(2, 2) ushr 24)
    }

    @Test
    fun cancellationAndTransparentTipsPublishOnlyNecessaryDamage() {
        assertTrue(Core.newDocument(128, 128, 0))
        val rects = IntArray(32)
        val before = Core.info()
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(begin(mask = byteArrayOf(0)))
        move(45f, 45f, 1f)
        assertTrue(Core.endStroke())
        assertEquals(0, Core.beginRenderTiles(rects))
        assertTrue(begin(color = 0x00112233))
        move(78f, 37f, 1f)
        assertTrue(Core.endStroke())
        assertEquals(0, Core.beginRenderTiles(rects))
        assertTrue(begin(32f, 32f, size = 24f, spacing = 2f, angle = 45f))
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(rects[2] in 24..38 && rects[3] in 24..38)
        move(37f, 37f, 1f)
        assertEquals(0, Core.beginRenderTiles(rects))
        Core.cancelStroke()
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(pixels().all { it == 0 })
        assertEquals(before, Core.info())
    }

    @Test
    fun invalidSettingsAndBatchesAreRejectedWithoutMutatingTheStroke() {
        Core.closeDocument()
        assertFalse(begin())
        assertTrue(Core.newDocument(8, 8, 0))
        val before = Core.info()
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -181f)) {
            assertFalse(begin(x = bad))
            assertFalse(begin(y = bad))
            assertFalse(begin(size = bad))
            assertFalse(begin(pressure = bad))
            assertFalse(begin(spacing = bad))
            assertFalse(begin(angle = bad))
        }
        assertFalse(begin(x = 8f))
        assertFalse(begin(pressure = 1.01f))
        assertFalse(begin(size = .49f))
        assertFalse(begin(size = 1025f))
        assertFalse(begin(spacing = .049f))
        assertFalse(begin(spacing = 2.01f))
        assertFalse(begin(angle = 181f))
        assertFalse(begin(width = 0))
        assertFalse(begin(height = 513, mask = ByteArray(513)))
        assertFalse(begin(width = Int.MAX_VALUE, height = Int.MAX_VALUE))
        assertFalse(begin(mask = ByteArray(2)))
        assertFalse(begin(copies = floatArrayOf(1f)))
        assertFalse(begin(copies = floatArrayOf(1f, .1f, 1f, 0f, 1f, 0f)))
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
        val copies = FloatArray(71 * 6) { identity[it % 6] }
        assertFalse(begin(copies = copies + identity))
        assertEquals(before, Core.info())
        assertTrue(begin(copies = copies))
        assertFalse(begin(mask = byteArrayOf(0)))
        assertFalse(Core.moveStroke(floatArrayOf(2.5f, 1.5f, 1f, 1048577f, 0f, 1f), 2))
        move(1.5f, .5f, 1f)
        assertContentEquals(IntArray(64) { if (it < 2) -1 else 0 }, pixels())
        Core.cancelStroke()
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(begin())
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        assertFalse(begin())
    }
}
