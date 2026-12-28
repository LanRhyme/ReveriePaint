// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class GradientStrokeTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()
    private val ends = floatArrayOf(0f, 1f)
    private val grayscale = intArrayOf(black, -1)

    @AfterTest
    fun close() = Core.closeDocument()

    private fun pixels(): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.render(it)) }
    }

    private fun move(x: Float, y: Float) {
        assertTrue(Core.moveStroke(floatArrayOf(x, y, 1f), 1))
    }

    private fun gray(channel: Int) = black or (channel * 0x010101)

    @Test
    fun linearAndSymmetricSpreadsIncludeTheNegativeSideOfTheAnchor() {
        assertTrue(Core.newDocument(13, 1, 0))
        fun check(kind: Int, repeat: Int, vararg channels: Int) {
            assertTrue(Core.beginGradientStroke(4.5f, .5f, kind, repeat, ends, grayscale))
            move(8.5f, .5f)
            assertContentEquals(IntArray(channels.size) { gray(channels[it]) }, pixels())
            Core.cancelStroke()
        }
        check(0, 0, 0, 0, 0, 0, 0, 64, 128, 191, 255, 255, 255, 255, 255)
        check(0, 1, 0, 64, 128, 191, 0, 64, 128, 191, 0, 64, 128, 191, 0)
        check(0, 2, 255, 191, 128, 64, 0, 64, 128, 191, 255, 191, 128, 64, 0)
        check(3, 0, 255, 191, 128, 64, 0, 64, 128, 191, 255, 255, 255, 255, 255)
        for (repeat in 1..2) check(3, repeat, 255, 191, 128, 64, 0, 64, 128, 191, 255, 191, 128, 64, 0)
        for (kind in listOf(1, 4)) {
            check(kind, 1, 0, 191, 128, 64, 0, 64, 128, 191, 0, 64, 128, 191, 0)
            check(kind, 2, 255, 191, 128, 64, 0, 64, 128, 191, 255, 191, 128, 64, 0)
        }
    }

    @Test
    fun radialAndDiamondUseDifferentDistanceMetricsAndDiamondFollowsTheDragAxes() {
        assertTrue(Core.newDocument(10, 10, 0))
        assertTrue(Core.beginGradientStroke(4.5f, 4.5f, 1, 0, ends, grayscale))
        move(8.5f, 4.5f)
        assertEquals(gray(202), Core.pick(7, 5))
        Core.cancelStroke()
        assertTrue(Core.beginGradientStroke(4.5f, 4.5f, 4, 0, ends, grayscale))
        move(8.5f, 4.5f)
        assertEquals(gray(255), Core.pick(7, 5))
        move(7.5f, 8.5f)
        assertEquals(gray(214), Core.pick(4, 7))
        assertEquals(-1, Core.pick(7, 8))
        Core.cancelStroke()
        assertTrue(Core.beginGradientStroke(4.5f, 4.5f, 4, 1, ends, grayscale))
        move(7.5f, 8.5f)
        assertEquals(black, Core.pick(7, 8))
        assertEquals(gray(51), Core.pick(8, 6))
    }

    @Test
    fun conicalMatchesTheQtCounterclockwiseTurnAndIgnoresSpread() {
        assertTrue(Core.newDocument(11, 11, 0))
        for (repeat in 0..2) {
            assertTrue(Core.beginGradientStroke(5.5f, 5.5f, 2, repeat, ends, grayscale))
            move(9.5f, 5.5f)
            assertEquals(-1, Core.pick(10, 5))
            assertEquals(gray(64), Core.pick(5, 0))
            assertEquals(gray(128), Core.pick(0, 5))
            assertEquals(gray(191), Core.pick(5, 10))
            assertEquals(gray(223), Core.pick(10, 10))
            assertEquals(gray(32), Core.pick(10, 0))
            move(5.5f, 9.5f)
            assertEquals(-1, Core.pick(5, 0))
            assertEquals(gray(191), Core.pick(10, 5))
            Core.cancelStroke()
        }
    }

    @Test
    fun stopsPadBothEndsUseAssociatedColorAndSurviveUndoRedo() {
        assertTrue(Core.newDocument(9, 1, 0))
        val initial = Core.info().revision
        val positions = floatArrayOf(.25f, .5f, .75f)
        val colors = intArrayOf(red, 0x0000ff00, blue)
        assertTrue(Core.beginGradientStroke(.5f, .5f, 0, 0, positions, colors))
        positions.fill(0f)
        colors.fill(0)
        move(8.5f, .5f)
        val expected = intArrayOf(red, red, red, 0x80ff0000.toInt(), 0, 0x800000ff.toInt(), blue, blue, blue)
        assertContentEquals(expected, pixels())
        assertTrue(Core.endStroke())
        assertContentEquals(expected, IntArray(9).also { assertTrue(Core.readLayer(0, it)) })
        assertTrue(Core.undo())
        assertEquals(initial, Core.info().revision)
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(expected, pixels())
    }

    @Test
    fun adjacentStopsCloserThanOneTableEntryRemainDistinct() {
        assertTrue(Core.newDocument(3, 1, 0))
        val stops = floatArrayOf(.49999f, .5f, .50001f)
        assertTrue(Core.beginGradientStroke(.5f, .5f, 0, 0, stops, intArrayOf(red, blue, black)))
        move(2.5f, .5f)
        assertContentEquals(intArrayOf(red, blue, black), pixels())
        Core.cancelStroke()
        val many = FloatArray(64) { it / 63f }
        assertTrue(Core.beginGradientStroke(.5f, .5f, 0, 0, many, IntArray(64) { gray(it * 4) }))
        move(2.5f, .5f)
        assertContentEquals(intArrayOf(black, gray(126), gray(252)), pixels())
    }

    @Test
    fun selectionAlphaLockZeroLengthAndCancellationPreserveTheCommittedImage() {
        val source = IntArray(21) { 0x40223344 }
        source[10] = 0x00112233
        val layer = LayerInfo(1, "Paint", true, 255, alphaLocked = true)
        assertTrue(Core.replaceDocument(7, 3, listOf(layer), arrayOf(source), 0))
        assertTrue(Core.setSelection(2, 1, 3, 1))
        val before = Core.info()
        for (kind in 0..4) {
            assertTrue(Core.beginGradientStroke(.5f, 1.5f, kind, 2, ends, intArrayOf(red, blue)))
            move(4.5f, 1.5f)
            assertEquals(0x40223344, Core.pick(0, 1))
            assertEquals(0, Core.pick(3, 1))
            assertEquals(0x40, Core.pick(4, 1) ushr 24)
            assertNotEquals(source[11], Core.pick(4, 1))
            move(.5f, 1.5f)
            assertTrue(Core.endStroke())
            assertEquals(before, Core.info())
            assertContentEquals(source, IntArray(21).also { assertTrue(Core.readLayer(0, it)) })
        }
        assertTrue(Core.beginGradientStroke(.5f, .5f, 4, 0, ends, grayscale))
        move(3.5f, 2.5f)
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertContentEquals(source, IntArray(21).also { assertTrue(Core.readLayer(0, it)) })
    }

    @Test
    fun twoStopLinearAndRadialRampsStayPixelIdenticalToTheLegacyBrushes() {
        assertTrue(Core.newDocument(127, 65, 0))
        val colors = intArrayOf(0xc01324ab.toInt(), 0x27112736)
        for ((kind, brush) in listOf(Core.LINEAR_GRADIENT, Core.RADIAL_GRADIENT).withIndex()) {
            assertTrue(Core.beginGradientStroke(7.5f, 14f, kind, 0, ends, colors))
            move(89.25f, 38f)
            val result = pixels()
            Core.cancelStroke()
            assertTrue(Core.beginStroke(7.5f, 14f, 1f, colors[0], 2f, brush, colors[1]))
            move(89.25f, 38f)
            assertContentEquals(result, pixels())
            Core.cancelStroke()
        }
    }

    @Test
    fun paddedDiamondsLimitDamageWhileRepeatsInvalidateTheWholeSelection() {
        assertTrue(Core.newDocument(128, 96, 0))
        assertTrue(Core.setSelection(20, 10, 80, 75))
        val rects = IntArray(32)
        val selection = intArrayOf(20, 10, 80, 75)
        assertEquals(1, Core.beginRenderTiles(rects))
        for (repeat in 0..2) {
            assertTrue(Core.beginGradientStroke(48.5f, 44.5f, 4, repeat, ends, grayscale))
            move(56.5f, 44.5f)
            assertEquals(1, Core.beginRenderTiles(rects))
            assertContentEquals(selection, rects.copyOf(4))
            move(60.5f, 44.5f)
            assertEquals(1, Core.beginRenderTiles(rects))
            val expected = if (repeat == 0) intArrayOf(36, 32, 25, 25) else selection
            assertContentEquals(expected, rects.copyOf(4))
            Core.cancelStroke()
            assertEquals(1, Core.beginRenderTiles(rects))
        }
        assertTrue(Core.beginGradientStroke(48.5f, 44.5f, 2, 1, ends, grayscale))
        move(56.5f, 44.5f)
        assertEquals(1, Core.beginRenderTiles(rects))
        move(60.5f, 44.5f)
        assertEquals(0, Core.beginRenderTiles(rects))
    }

    @Test
    fun incrementalPreviewMatchesFreshProjectionForEveryKindAndRepeat() {
        assertTrue(Core.newDocument(137, 81, 0))
        assertTrue(Core.setSelection(11, 8, 118, 68))
        val stops = floatArrayOf(.03f, .34f, .7f, .95f)
        val colors = intArrayOf(0xf2123322.toInt(), 0x20123667, 0x0000ff00, 0x8000ff00.toInt())
        for (kind in 0..4) for (repeat in 0..2) {
            fun begin() = assertTrue(Core.beginGradientStroke(61.25f, 28.5f, kind, repeat, stops, colors))
            begin()
            move(-34f, 4f)
            pixels()
            move(61.25f, 50.5f)
            pixels()
            move(85.25f, 22.5f)
            val incremental = pixels()
            Core.cancelStroke()
            begin()
            move(85.25f, 22.5f)
            assertTrue(Core.endStroke())
            assertContentEquals(incremental, pixels(), "kind $kind repeat $repeat")
            assertTrue(Core.undo())
        }
    }

    @Test
    fun shiftedGradientCanStartBeyondTheCanvasEdge() {
        Core.closeDocument()
        assertTrue(Core.newDocument(4, 4, 0))
        assertTrue(Core.beginGradientStroke(-1.5f, .5f, 0, 0, ends, intArrayOf(0xff000000.toInt(), -1)))
        move(2.5f, .5f)
        assertTrue(Core.endStroke())
        assertEquals(0xff808080.toInt(), Core.pick(0, 0))
        assertEquals(-1, Core.pick(3, 0))
        assertTrue(Core.undo())
    }

    @Test
    fun rejectsMalformedStopsAndInvalidConfigurationsBeforeStartingAStroke() {
        fun begin(p: FloatArray = ends, c: IntArray = grayscale, kind: Int = 0, repeat: Int = 0, x: Float = 0f) =
            Core.beginGradientStroke(x, 0f, kind, repeat, p, c)
        Core.closeDocument()
        assertFalse(begin())
        assertTrue(Core.newDocument(4, 4, 0))
        val before = Core.info()
        for (bad in listOf(
            floatArrayOf(), floatArrayOf(.5f), floatArrayOf(0f, 0f), floatArrayOf(.8f, .2f),
            floatArrayOf(-.1f, .1f), floatArrayOf(0f, 1.01f), floatArrayOf(Float.NaN, .8f),
            floatArrayOf(.9f, Float.POSITIVE_INFINITY), FloatArray(65) { it / 64f },
        )) assertFalse(begin(bad, IntArray(bad.size)))
        assertFalse(begin(c = intArrayOf(blue)))
        for (id in listOf(-1, 5, Int.MAX_VALUE)) assertFalse(begin(kind = id))
        for (id in listOf(-1, 3, Int.MAX_VALUE)) assertFalse(begin(repeat = id))
        for (x in listOf(Float.NaN, -1048577f, 1048577f, Float.POSITIVE_INFINITY)) assertFalse(begin(x = x))
        assertEquals(before, Core.info())
        assertTrue(begin())
        assertFalse(begin())
        assertFalse(Core.moveStroke(floatArrayOf(2f, 2f, 1f, Float.NaN, 1f, 1f), 2))
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(begin())
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        assertFalse(begin())
    }
}
