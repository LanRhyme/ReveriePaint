// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.reverienook.revo.ui.RevoMotion

class StudioNewsPagesTest {
    @Test
    fun `auto advance from the last page moves forward one slot showing the first article`() {
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Fast)) {
            val pages = StudioNewsPages(4)
            assertEquals(4, pages.pageCount)
            assertEquals(3, pages.next(2, motion))
            assertFalse(pages.repeatingFirst)
            assertEquals(4, pages.next(3, motion))
            assertEquals(5, pages.pageCount)
            assertEquals(0, pages.itemIndex(4))
            assertEquals(3, pages.itemIndex(3))
            assertTrue(pages.finish(4))
            assertEquals(4, pages.pageCount)
            assertNull(pages.itemIndex(4))
            assertEquals(1, pages.next(0, motion))
        }
    }

    @Test
    fun `interruption keeps the real page chosen by a drag or dot tap`() {
        for (settled in 0..2) {
            val pages = StudioNewsPages(3)
            assertEquals(3, pages.next(2, RevoMotion.Smooth))
            assertFalse(pages.finish(settled))
            assertFalse(pages.repeatingFirst)
            assertEquals(settled, pages.itemIndex(settled))
            assertEquals(3, pages.pageCount)
        }
    }

    @Test
    fun `disabled motion wraps immediately without adding a page`() {
        val pages = StudioNewsPages(2)
        assertEquals(1, pages.next(0, RevoMotion.Off))
        assertEquals(0, pages.next(1, RevoMotion.Off))
        assertEquals(2, pages.pageCount)
        assertFalse(pages.repeatingFirst)
        assertNull(pages.itemIndex(2))
    }

    @Test
    fun `empty or replaced feeds never expose invalid indices`() {
        val empty = StudioNewsPages(0)
        assertNull(empty.itemIndex(0))
        assertEquals(0, empty.next(0, RevoMotion.Fast))
        val single = StudioNewsPages(1)
        assertEquals(0, single.next(0, RevoMotion.Smooth))
        assertEquals(1, single.pageCount)
        assertNull(single.itemIndex(1))
        assertNull(single.itemIndex(-1))
        assertEquals(0, single.next(12, RevoMotion.Smooth))
    }
}
