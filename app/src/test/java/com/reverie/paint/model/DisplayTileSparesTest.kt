// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayTileSparesTest {
    private val pool = DisplayTileSpares<Int>()

    @Test
    fun `render batches cannot advance cooling without another view draw`() {
        pool.reset(constrained = true, windowed = false, drawCount = 7)
        pool.retire(1)
        repeat(10) { pool.advance(7) }
        pool.advance(8)
        pool.retire(2)
        repeat(10) { pool.advance(9) }
        assertNull(pool.takeMatching { true })
        pool.advance(10)
        assertEquals(1, pool.takeMatching { true })
        assertNull(pool.takeMatching { true })
        pool.advance(11)
        assertEquals(2, pool.takeMatching { true })
    }

    @Test
    fun `a full redraw keeps bounded batches and never skips cooling on a draw count jump`() {
        pool.reset(constrained = true, windowed = false, drawCount = 0)
        repeat(100) { pool.retire(it) }
        pool.advance(40)
        repeat(100) { pool.retire(it + 100) }
        pool.advance(41)
        assertNull(pool.takeMatching { true })
        pool.advance(42)
        pool.advance(43)
        assertEquals((0..7).toList() + (100..103).toList(), drain())
    }

    @Test
    fun `larger devices keep the full pool and the infinite grid still caps each batch`() {
        for (windowed in listOf(false, true)) {
            pool.reset(constrained = false, windowed = windowed, drawCount = 0)
            repeat(60) { pool.retire(it) }
            for (frame in 1..3) pool.advance(frame)
            assertEquals(if (windowed) 8 else 24, drain().size)
        }
    }

    @Test
    fun `trimming cannot expose a cooling tile or carry it into another document`() {
        pool.reset(constrained = true, windowed = false, drawCount = 0)
        pool.retire(1)
        for (frame in 1..3) pool.advance(frame)
        pool.retire(2)
        pool.trim(aggressive = false)
        assertNull(pool.takeMatching { true })
        for (frame in 4..6) pool.advance(frame)
        assertEquals(2, pool.takeMatching { true })
        pool.retire(3)
        pool.trim(aggressive = true)
        for (frame in 7..9) pool.advance(frame)
        assertNull(pool.takeMatching { true })
        pool.retire(4)
        pool.advance(10)
        pool.reset(constrained = false, windowed = true, drawCount = 10)
        for (frame in 11..13) pool.advance(frame)
        assertNull(pool.takeMatching { true })
    }

    @Test
    fun `a full pool of edge tiles makes room for a different size after a miss`() {
        pool.reset(constrained = false, windowed = false, drawCount = 0)
        repeat(24) { pool.retire(300) }
        for (frame in 1..3) pool.advance(frame)
        assertNull(pool.takeMatching { it == 516 })
        pool.retire(516)
        for (frame in 4..6) pool.advance(frame)
        assertEquals(516, pool.takeMatching { it == 516 })
        assertEquals(23, drain().size)
    }

    private fun drain() = generateSequence { pool.takeMatching { true } }.toList()
}
