// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.EncloseFillRegionMode
import kotlin.test.*

/** Reference fixture measured through Android arm64-v8a JNI at a8e2400c. */
class DesktopEncloseFillTest {
    private val outline = intArrayOf(3, 3, 61, 3, 61, 61, 3, 61)
    private val gray = 0xff808080.toInt()
    private val red = 0xffb04030.toInt()
    private val plane = LayerInfo(0, "Ink", true, 255)

    @AfterTest fun close() = Core.closeDocument()

    private fun open(hole: Boolean = false, erase: Boolean = false, hidden: Boolean = false) {
        val lines = IntArray(64 * 64) {
            val x = it % 64
            val y = it / 64
            when {
                hole && x in 31..32 && y == 10 -> 0
                x in 25..38 && y in 25..38 -> gray
                x in 10..53 && y in 10..53 && (x == 10 || x == 53 || y == 10 || y == 53) -> 0xff000000.toInt()
                else -> 0
            }
        }
        val paper = plane.copy(isBackground = true, locked = true)
        val source = plane.copy(isReference = true, visible = !hidden, locked = hidden, opacity = if (hidden) 0 else 255)
        assertTrue(Core.replaceDocument(
            64, 64, listOf(paper, source, plane),
            arrayOf(IntArray(4096) { -1 }, lines, IntArray(4096) { if (erase) red else 0 }), 2,
        ))
    }

    private fun pixels(index: Int = 2) = IntArray(4096).also { assertTrue(Core.readLayer(index, it)) }

    private fun apply(
        mode: Int = 0, contour: Boolean = false, sampling: Int = 1, grow: Int = 0, blur: Int = 0,
        gap: Int = 0, erase: Boolean = false, points: IntArray = outline, ink: Int = red,
    ) = Core.encloseAndFill(points, ink, 16, sampling, grow, blur, gap, mode, gray, contour, erase)

    private fun checkResult(before: IntArray, expected: Int, partial: Int = 0, sum: Int = expected * 255) {
        val after = pixels()
        val alpha = after.map { kotlin.math.abs((it ushr 24) - (before[0] ushr 24)) }
        val measured = listOf(alpha.count { it > 0 }, alpha.count { it in 1..254 }, alpha.sum())
        assertEquals(listOf(expected, partial, sum), measured)
        if (before.contentEquals(after)) {
            assertFalse(Core.info().canUndo)
        } else {
            assertTrue(Core.undo())
            assertContentEquals(before, pixels())
            assertTrue(Core.redo())
            assertContentEquals(after, pixels())
        }
    }

    @Test fun fourMethodsWithAndWithoutContourMatchAndroid() {
        for (contour in listOf(false, true)) {
            val counts = if (contour) listOf(3364, 2996, 196, 3168) else listOf(1936, 1568, 196, 1740)
            for (mode in EncloseFillRegionMode.entries) {
                open()
                val before = pixels()
                assertTrue(apply(mode.methodValue, contour))
                checkResult(before, counts[mode.id])
                pixels().forEachIndexed { i, value ->
                    val x = i % 64
                    val y = i / 64
                    val inside = if (contour) 3..60 else 10..53
                    val frame = x in 10..53 && y in 10..53 && (x == 10 || x == 53 || y == 10 || y == 53)
                    val block = x in 25..38 && y in 25..38
                    val selected = x in inside && y in inside && when (mode) {
                        EncloseFillRegionMode.ALL -> true
                        EncloseFillRegionMode.TRANSPARENT -> !frame && !block
                        EncloseFillRegionMode.SPECIFIC_COLOR -> block
                        EncloseFillRegionMode.EXCEPT_SPECIFIC_COLOR -> !block
                    }
                    assertEquals(if (selected) red else 0, value, "$mode contour=$contour at ($x,$y)")
                }
            }
        }
    }

    @Test fun currentIsEmptyAndHiddenReferenceCanPaintAndErase() {
        open()
        val empty = pixels()
        assertTrue(apply(sampling = 0))
        checkResult(empty, 0)
        for (erase in listOf(false, true)) {
            open(erase = erase, hidden = true)
            val before = pixels()
            val reference = pixels(1)
            assertTrue(apply(sampling = 2, erase = erase))
            checkResult(before, 1936)
            assertContentEquals(reference, pixels(1))
        }
    }

    @Test fun growHasTheAndroidRoundedBorder() {
        open()
        val before = pixels()
        assertTrue(apply(grow = 2))
        checkResult(before, 2300, 168, 574980)
    }

    @Test fun shrinkAndFeatherMatchAndroid() {
        open()
        val before = pixels()
        assertTrue(apply(grow = -2))
        checkResult(before, 1600)
        open()
        assertTrue(apply(blur = 3))
        checkResult(before, 2500, 1056, 493680)
    }

    @Test fun twoPixelOpeningLeaksUntilGapReachesTwo() {
        for (gap in listOf(0, 1, 2, 4)) {
            open(hole = true)
            val before = pixels()
            assertTrue(apply(mode = 2, gap = gap))
            if (gap < 2) checkResult(before, 0) else checkResult(before, 1568, 22, 398184)
        }
    }

    @Test fun onlyExplicitPaperIsProtectedEvenIfAnOldFileMarkedItUnlocked() {
        fun checkPaper(index: Int) {
            assertTrue(Core.selectLayer(index))
            val info = Core.info()
            assertTrue(info.layers[index].locked)
            val before = pixels(index)
            assertFalse(Core.setLayerLocked(index, false))
            assertFalse(Core.setLayerAlphaLocked(index, true))
            assertFalse(apply(contour = true))
            assertEquals(info, Core.info())
            assertContentEquals(before, pixels(index))
        }

        assertTrue(Core.newDocument(64, 64))
        checkPaper(0)
        val white = IntArray(4096) { -1 }
        val ordinary = plane.copy(name = "Paper", locked = true)
        assertTrue(Core.replaceDocument(
            64, 64, listOf(ordinary, plane.copy(isBackground = true)), arrayOf(white, white), 1,
        ))
        checkPaper(1)
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertTrue(apply(contour = true))
        assertEquals(red, pixels(0)[32 * 64 + 32])
        assertContentEquals(white, pixels(1))
        assertTrue(Core.undo())
        assertContentEquals(white, pixels(0))
    }

    @Test fun invalidCommandsAreAtomicAndTheLiveSelectionClipsTheResult() {
        open()
        assertTrue(Core.setSelection(20, 20, 10, 10))
        val info = Core.info()
        assertFalse(apply(mode = 3))
        assertFalse(apply(sampling = 3))
        assertFalse(apply(gap = 33))
        assertFalse(apply(points = outline.copyOf(7)))
        assertFalse(apply(points = outline.copyOf().also { it[0] = -1 }))
        assertFalse(apply(points = intArrayOf(1, 1, 2, 2, 3, 3)))
        assertEquals(info, Core.info())
        assertTrue(apply(ink = 0x80b04030.toInt()))
        assertEquals(100, pixels().count { it ushr 24 == 128 })
        assertEquals(info.selection, Core.info().selection)
        assertTrue(Core.setLayerAlphaLocked(2, true))
        assertFalse(apply(erase = true))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(apply())
    }
}
