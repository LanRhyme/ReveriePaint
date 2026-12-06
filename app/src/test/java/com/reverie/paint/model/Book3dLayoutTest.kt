/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 画集 3D 翻页版式与翻页过渡单测。
 *
 * 重点回归"翻过去的那张纸背面必须是下一对开的左页"这条不变量: 纸背贴错会让翻页过程中
 * 露出上一页或空白页。
 */
class Book3dLayoutTest {

    @Test
    fun `openings pair pages two by two`() {
        val layout = Book3dLayout(5)
        assertEquals(3, layout.openings.size)
        assertEquals(Book3dOpening(0, 1), layout.openings[0])
        assertEquals(Book3dOpening(2, 3), layout.openings[1])
        assertEquals(Book3dOpening(4, Book3dLayout.BLANK), layout.openings[2])
    }

    @Test
    fun `empty album has no openings`() {
        val layout = Book3dLayout(0)
        assertTrue(layout.openings.isEmpty())
        assertEquals(Book3dLayout.BLANK, layout.face(0, true))
        assertTrue(layout.dependencies(0).isEmpty())
    }

    @Test
    fun `turning the right page reveals the next opening left page on its back`() {
        val layout = Book3dLayout(6)
        // 第 0 对开右页 (第1页) 翻到左边后, 背面必须是第 1 对开的左页 (第2页)
        assertEquals(layout.face(1, left = true), layout.reverseFace(0, left = false))
        // 第 1 对开左页 (第2页) 翻回右边后, 正面是第 0 对开的右页 (第1页)
        assertEquals(layout.face(0, left = false), layout.reverseFace(1, left = true))
    }

    @Test
    fun `reverse face is blank outside the book`() {
        val layout = Book3dLayout(2)
        assertEquals(Book3dLayout.BLANK, layout.reverseFace(0, left = true))
        assertEquals(Book3dLayout.BLANK, layout.reverseFace(1, left = false))
    }

    @Test
    fun `dependencies cover both faces and both paper backs`() {
        val layout = Book3dLayout(6)
        assertEquals(listOf(2, 3, 1, 4), layout.dependencies(1))
    }

    @Test
    fun `dependencies skip blank pages`() {
        val layout = Book3dLayout(5)
        // 末对开右页为空, 依赖里不应出现 -1
        assertFalse(layout.dependencies(2).contains(Book3dLayout.BLANK))
        assertEquals(listOf(4, 3), layout.dependencies(2))
    }

    @Test
    fun `paper aspect falls back to a4 when sizes are missing`() {
        assertEquals(1.414f, Book3dLayout.paperAspect(emptyList()), 0.001f)
        assertEquals(1.414f, Book3dLayout.paperAspect(listOf(0 to 0)), 0.001f)
    }

    @Test
    fun `paper aspect uses the median ratio`() {
        val sizes = listOf(1000 to 1000, 1000 to 2000, 1000 to 1500)
        assertEquals(1.5f, Book3dLayout.paperAspect(sizes), 0.001f)
    }

    @Test
    fun `paper aspect keeps extreme canvas ratios`() {
        assertEquals(3f, Book3dLayout.paperAspect(listOf(1000 to 3000)), 0.001f)
        assertEquals(0.5f, Book3dLayout.paperAspect(listOf(2000 to 1000)), 0.001f)
    }

    @Test
    fun `paper aspect is clamped to printable range`() {
        assertEquals(4f, Book3dLayout.paperAspect(listOf(1000 to 5000)), 0.001f)
        assertEquals(0.25f, Book3dLayout.paperAspect(listOf(5000 to 1000)), 0.001f)
    }

    @Test
    fun `turn transition eases from start to end`() {
        val transition = Book3dTurnTransition(start = 0f, end = 1f, startedAtNanos = 0L, destination = 1)
        assertEquals(0f, transition.valueAt(0L), 0.0001f)
        assertEquals(1f, transition.valueAt(transition.durationNanos), 0.0001f)
        assertTrue(transition.valueAt(transition.durationNanos / 2) > 0.5f)
        assertTrue(transition.isComplete(transition.durationNanos))
        assertFalse(transition.isComplete(transition.durationNanos / 2))
    }

    @Test
    fun `turn transition never overshoots its range`() {
        val transition = Book3dTurnTransition(start = -0.5f, end = 0f, startedAtNanos = 100L, destination = null)
        assertEquals(-0.5f, transition.valueAt(50L), 0.0001f)
        assertEquals(0f, transition.valueAt(100L + transition.durationNanos * 3), 0.0001f)
    }

    @Test
    fun `short turns still take the minimum duration`() {
        assertEquals(200_000_000L, Book3dTurnTransition.durationFor(0.05f))
        assertEquals(450_000_000L, Book3dTurnTransition.durationFor(1f))
    }

    @Test
    fun `turn from rest eases in as well as out`() {
        val transition = Book3dTurnTransition(start = 0f, end = 1f, startedAtNanos = 0L, destination = 1, fromRest = true)
        // 缓入: 前四分之一时间几乎还没动
        assertTrue(transition.valueAt(transition.durationNanos / 4) < 0.1f)
        assertEquals(0.5f, transition.valueAt(transition.durationNanos / 2), 0.01f)
        assertEquals(1f, transition.valueAt(transition.durationNanos), 0.0001f)
    }

    @Test
    fun `flicked turn keeps its momentum from the first frame`() {
        val transition = Book3dTurnTransition(start = 0f, end = 1f, startedAtNanos = 0L, destination = 1)
        // 缓出: 一开始就走得很快
        assertTrue(transition.valueAt(transition.durationNanos / 4) > 0.5f)
    }

    // ---------- 封面与封底 ----------

    @Test
    fun `book without cover is just the artworks`() {
        val slots = bookSlots(3, withCover = false)
        assertEquals(3, slots.size)
        assertTrue(slots.all { it.kind == Book3dSlotKind.ARTWORK })
    }

    @Test
    fun `cover book starts closed with the first artwork as the cover`() {
        val slots = bookSlots(4, withCover = true)
        assertEquals(8, slots.size)
        assertEquals(Book3dSlotKind.NONE, slots[0].kind)
        assertEquals(Book3dSlot(Book3dSlotKind.ARTWORK, 0), slots[1])
        val layout = Book3dLayout(slots.size)
        // 合上的书: 左边没有纸, 右边就是排最前面的那幅作品
        assertEquals(Book3dSlotKind.NONE, slots[layout.face(0, left = true)].kind)
        assertEquals(Book3dSlot(Book3dSlotKind.ARTWORK, 0), slots[layout.face(0, left = false)])
    }

    @Test
    fun `opening the cover reveals the second artwork on its back`() {
        val slots = bookSlots(4, withCover = true)
        val layout = Book3dLayout(slots.size)
        val back = layout.reverseFace(0, left = false)
        assertEquals(Book3dSlotKind.ARTWORK, slots[back].kind)
        assertEquals(1, slots[back].artworkIndex)
    }

    @Test
    fun `back cover is always a blank page on the left with no paper on the right`() {
        for (count in 1..6) {
            val slots = bookSlots(count, withCover = true)
            val layout = Book3dLayout(slots.size)
            val last = layout.openings.lastIndex
            assertEquals(Book3dSlotKind.BLANK, slots[layout.face(last, left = true)].kind)
            assertEquals(Book3dSlotKind.NONE, slots[layout.face(last, left = false)].kind)
        }
    }
}
