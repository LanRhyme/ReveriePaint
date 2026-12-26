// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class PaintingActivityClockTest {
    @Test
    fun noTimeBeforeFirstActionOrAfterReset() {
        val timer = PaintingActivityClock()
        assertEquals(0L, timer.tick(1000L))
        assertEquals(0L, timer.tick(2000L))
        timer.activity(2001L)
        assertEquals(0L, timer.tick(2900L))
        timer.reset()
        assertEquals(0L, timer.tick(3400L))
        timer.activity(4000L)
        assertEquals(0L, timer.tick(4200L))
        assertEquals(1L, timer.tick(5000L))
    }

    @Test
    fun oneMinuteWindowIsInclusiveAndResumesAtActivity() {
        val timer = PaintingActivityClock()
        timer.activity(1000L)
        repeat(60) { assertEquals(1L, timer.tick(2000L + it * 1000L)) }
        assertEquals(0L, timer.tick(62000L))
        timer.activity(63400L)
        assertEquals(0L, timer.tick(64000L))
        timer.activity(64020L)
        assertEquals(1L, timer.tick(64400L))
    }

    @Test
    fun dropSchedulerPausesWithoutDiscardingTheFraction() {
        val timer = PaintingActivityClock()
        timer.activity(100L)
        assertEquals(0L, timer.tick(800L))
        assertEquals(0L, timer.tick(2801L))
        assertEquals(1L, timer.tick(3101L))
        assertEquals(2L, timer.tick(5101L))
        assertEquals(0L, timer.tick(4800L))
        assertEquals(1L, timer.tick(5800L))
    }
}
