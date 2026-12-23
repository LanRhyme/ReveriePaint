// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class InfiniteTileWindowTest {
    @Test
    fun `high resolution windows stay bounded by the device allowance`() {
        assertEquals(36, InfiniteTileWindow.tileBudget(192L shl 20))
        assertEquals(48, InfiniteTileWindow.tileBudget(384L shl 20))
        assertEquals(64, InfiniteTileWindow.tileBudget(1024L shl 20))
        assertEquals(2, InfiniteTileWindow.viewport(null, 0, 0, 3392, 2400, 36, 1f)!!.sample)
    }

    @Test
    fun `tablet returns to full resolution at fit after zooming out`() {
        val budget = InfiniteTileWindow.tileBudget(512L shl 20)
        var w = InfiniteTileWindow.viewport(null, 0, 0, 6784, 4800, budget, 0.5f)!!
        assertEquals(2, w.sample)
        for (offset in -1024..1024 step 17) {
            w = InfiniteTileWindow.viewport(w, offset, offset, 3855 + offset, 2728 + offset, budget, 0.88f)!!
            assertEquals(1, w.sample)
            assertTrue(w.grid.tileCount <= budget)
        }
        assertEquals(1, InfiniteTileWindow.viewport(w, 0, 0, 3392, 2400, budget, 1f)!!.sample)
    }

    @Test
    fun `negative pixels and open edges round outwards`() {
        val w = InfiniteTileWindow.fit(null, -513, -1, 512, 513)!!
        assertEquals(-1024, w.left)
        assertEquals(-512, w.top)
        assertEquals(3, w.grid.cols)
        assertEquals(3, w.grid.rows)
        assertEquals(1, w.sample)
        assertSame(w, InfiniteTileWindow.fit(w, -514, -2, 511, 514))
        assertEquals(-1, w.localX(-1025))
        assertEquals(511, w.localY(-1))
    }

    @Test
    fun `huge viewport caps memory and preserves one pixel of dirty coverage`() {
        val w = InfiniteTileWindow.fit(null, Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)!!
        assertEquals(64, w.sample)
        assertEquals(64, w.grid.tileCount)
        assertEquals(0, w.localX(-InfiniteTileWindow.LIMIT))
        assertEquals(w.grid.width, w.localRight(InfiniteTileWindow.LIMIT))
        assertEquals(1, w.localRight(0) - w.localX(-1))
        assertEquals(1, w.localBottom(1) - w.localY(0))
        assertEquals(1, w.localRight(-124) - w.localX(-125))
    }

    @Test
    fun `distant coordinates do not increase allocation or reuse stale pixels`() {
        val a = InfiniteTileWindow.fit(null, 0, 0, 2048, 2048)!!
        val b = InfiniteTileWindow.fit(null, -102400, -102400, -100352, -100352)!!
        assertEquals(a.grid.tileCount, b.grid.tileCount)
        assertEquals(-1, b.reusableIndex(a, 1, 1))
        val c = InfiniteTileWindow.fit(null, 512, 0, 2560, 2048)!!
        assertEquals(a.grid.tileIndex(2, 1), c.reusableIndex(a, 1, 1))
        assertEquals(-1, c.reusableIndex(a, 0, 1))
        assertTrue(c.sourceLeft(1) == a.sourceLeft(2))
    }

    @Test
    fun `allocation fallback coarsens without losing the original window`() {
        val a = InfiniteTileWindow.fit(null, -501, -671, 1200, 1138)!!
        val b = a.withMinimumSample(null, 4)
        assertEquals(4, b.sample)
        assertTrue(b.grid.tileCount < a.grid.tileCount)
        assertTrue(b.left <= a.left && b.top <= a.top)
        assertTrue(b.left + b.grid.width * b.sample >= a.left + a.grid.width)
        assertSame(b, a.withMinimumSample(b, 4))
    }

    @Test
    fun `empty or out of bounds view is ignored`() {
        assertNull(InfiniteTileWindow.fit(null, 20, 30, 20, 40))
        assertNull(InfiniteTileWindow.fit(null, 200000, 0, 200001, 1))
    }

    @Test
    fun `panning by one pixel across a tile edge keeps the prefetched window`() {
        val a = InfiniteTileWindow.viewport(null, 0, 0, 1024, 1024)!!
        assertTrue(a.left < 0 && a.top < 0)
        assertSame(a, InfiniteTileWindow.viewport(a, -1, -1, 1023, 1023))
        assertSame(a, InfiniteTileWindow.viewport(a, 1, 1, 1025, 1025))
    }

    @Test
    fun `panning the same viewport cannot repeatedly toggle sampling at boundaries`() {
        var current = InfiniteTileWindow.viewport(null, 0, 0, 2800, 2400)!!
        val sample = current.sample
        for (offset in -1536..1536) {
            current = InfiniteTileWindow.viewport(current, offset, offset, 2800 + offset, 2400 + offset)!!
            assertEquals(sample, current.sample)
            assertTrue(current.grid.tileCount <= 36)
            assertTrue(current.left <= offset && current.top <= offset)
            assertTrue(current.left + current.grid.width * sample >= 2800 + offset)
            assertTrue(current.top + current.grid.height * sample >= 2400 + offset)
        }
    }

    @Test
    fun `pinch zoom has hysteresis between adjacent sample levels`() {
        val a = InfiniteTileWindow.viewport(null, 0, 0, 2500, 2300)!!
        val b = InfiniteTileWindow.viewport(a, 0, 0, 2580, 2300)!!
        val c = InfiniteTileWindow.viewport(b, 0, 0, 2500, 2300)!!
        val d = InfiniteTileWindow.viewport(c, 0, 0, 2200, 2000)!!
        assertEquals(1, a.sample)
        assertEquals(2, b.sample)
        assertEquals(2, c.sample)
        assertEquals(1, d.sample)
    }

    @Test
    fun `one negative dirty pixel touching a boundary invalidates both filter gutters`() {
        val w = InfiniteTileWindow.fit(null, -4096, -4096, 4096, 4096)!!
        val hits = IntArray(w.grid.tileCount * 2)
        val n = w.grid.buffersIntersecting(
            w.localX(-1), w.localY(-1), w.localRight(0), w.localBottom(0), hits,
        )
        assertEquals(4, n)
    }
}
