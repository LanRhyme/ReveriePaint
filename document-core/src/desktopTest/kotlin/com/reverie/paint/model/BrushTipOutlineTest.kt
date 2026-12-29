// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrushTipOutlineTest {
    @Test fun normalizesOnlyTheCoveredBoundsAndKeepsSoftEdges() {
        val mask = ByteArray(9 * 5)
        byteArrayOf(1, 127, -128, -1).copyInto(mask, 9 + 1)
        val before = mask.copyOf()
        val outline = BrushTipOutline.trace(9, 5, mask).single()
        assertContentEquals(floatArrayOf(-1f, -.25f, 1f, -.25f, 1f, .25f, -1f, .25f), outline)
        assertContentEquals(before, mask)
    }

    @Test fun preservesTheConcaveCornerAndSeparatesDiagonalIslands() {
        val elbow = BrushTipOutline.trace(2, 2, byteArrayOf(1, 1, 1, 0)).single()
        assertContentEquals(floatArrayOf(-1f, -1f, 1f, -1f, 1f, 0f, 0f, 0f, 0f, 1f, -1f, 1f), elbow)
        val islands = BrushTipOutline.trace(2, 2, byteArrayOf(1, 0, 0, 1))
        assertEquals(2, islands.size)
        assertContentEquals(floatArrayOf(-1f, -1f, 0f, -1f, 0f, 0f, -1f, 0f), islands[0])
        assertContentEquals(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), islands[1])
    }

    @Test fun holeWindsOppositeTheOuterEdgeAndTheIslandInsideIt() {
        val mask = ByteArray(25) { i ->
            if (i / 5 == 0 || i / 5 == 4 || i % 5 == 0 || i % 5 == 4 || i == 12) 1 else 0
        }
        val rings = BrushTipOutline.trace(5, 5, mask)
        assertEquals(3, rings.size)
        assertContentEquals(floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f), rings[0])
        assertContentEquals(floatArrayOf(-.6f, -.6f, -.6f, .6f, .6f, .6f, .6f, -.6f), rings[1])
        assertContentEquals(floatArrayOf(-.2f, -.2f, .2f, -.2f, .2f, .2f, -.2f, .2f), rings[2])
    }

    @Test fun rejectsInvalidInputsAndChecksSideAndAreaLimitsBeforeTracing() {
        fun fallback(w: Int, h: Int, mask: ByteArray) = assertTrue(BrushTipOutline.trace(w, h, mask).isEmpty())
        fallback(0, 1, ByteArray(0))
        fallback(-1, -1, byteArrayOf(1))
        fallback(Int.MAX_VALUE, Int.MAX_VALUE, byteArrayOf(1))
        fallback(2, 1, byteArrayOf(1))
        fallback(1, 1, byteArrayOf(1, 1))
        fallback(3, 3, ByteArray(9))
        fallback(2049, 1, ByteArray(2049) { 1 })
        fallback(2048, 129, ByteArray(2048 * 129) { 1 })
        val solid = ByteArray(2048 * 128) { 1 }
        assertEquals(8, BrushTipOutline.trace(2048, 128, solid).single().size)
    }

    @Test fun returnsNoPartialResultWhenThePolygonOrVertexBudgetIsExceeded() {
        val dots = ByteArray(1025) { if (it < 1024 && it % 2 == 0) 1 else 0 }
        assertEquals(512, BrushTipOutline.trace(1025, 1, dots).size)
        dots[1024] = 1
        assertTrue(BrushTipOutline.trace(1025, 1, dots).isEmpty())

        // Each of 16 disconnected combs has 511 horizontal runs along its top and two bottom corners.
        val combs = ByteArray(511 * 48) { i ->
            val row = i / 511 % 3
            if (row == 1 || row == 0 && i % 511 % 2 == 0) 1 else 0
        }
        assertEquals(16384, BrushTipOutline.trace(511, 48, combs).sumOf { it.size / 2 })
        combs[47 * 511 + 1] = 1
        assertTrue(BrushTipOutline.trace(511, 48, combs).isEmpty())
    }
}
