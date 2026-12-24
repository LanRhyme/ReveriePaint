// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfiniteTileDirtyTest {
    private val out = IntArray(4)

    @Test
    fun `small negative dirty region updates both sides of a sampled seam`() {
        val window = InfiniteTileWindow.fit(null, -2048, -2048, 2048, 0, 4)!!
        val dirty = intArrayOf(-1, -5, 2, 2)
        assertTrue(window.partialDirtyRegion(0, 0, dirty, 1, out))
        assertArrayEquals(intArrayOf(511, 510, 2, 2), out)
        assertTrue(window.partialDirtyRegion(1, 0, dirty, 1, out))
        assertArrayEquals(intArrayOf(1, 510, 2, 2), out)
    }

    @Test
    fun `second sampled column across a seam refreshes both tiles but the third only refreshes its own`() {
        val window = InfiniteTileWindow.fit(null, -2048, -2048, 2048, 0, 4)!!
        val dirty = intArrayOf(-8, -12, 1, 1)
        assertTrue(window.partialDirtyRegion(0, 0, dirty, 1, out))
        assertArrayEquals(intArrayOf(510, 509, 1, 1), out)
        assertTrue(window.partialDirtyRegion(1, 0, dirty, 1, out))
        assertArrayEquals(intArrayOf(0, 509, 1, 1), out)
        dirty[0] = -9
        assertFalse(window.partialDirtyRegion(1, 0, dirty, 1, out))
    }

    @Test
    fun `clips before merging and ignores stale slots`() {
        val window = InfiniteTileWindow.fit(null, 0, 0, 512, 512)!!
        val dirty = intArrayOf(-10, 32, 13, 2, 8, 24, 2, 2, 550, 450, 1, 1, 0, 0, 512, 512)
        assertTrue(window.partialDirtyRegion(0, 0, dirty, 3, out))
        assertArrayEquals(intArrayOf(0, 24, 10, 10), out)
        assertFalse(window.partialDirtyRegion(0, 0, dirty, 4, out))
    }

    @Test
    fun `fallback for empty and oversized regions but allow exactly half`() {
        val window = InfiniteTileWindow.fit(null, 0, 0, 512, 512)!!
        val dirty = intArrayOf(0, 0, 512, 256, 10, 256, 1, 1)
        assertFalse(window.partialDirtyRegion(0, 0, dirty, 0, out))
        assertTrue(window.partialDirtyRegion(0, 0, dirty, 1, out))
        assertFalse(window.partialDirtyRegion(0, 0, dirty, 2, out))
        assertFalse(window.partialDirtyRegion(0, 0, intArrayOf(0, 512, 1, 1), 1, out))
    }
}
