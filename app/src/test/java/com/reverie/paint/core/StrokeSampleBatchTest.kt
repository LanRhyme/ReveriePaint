// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeSampleBatchTest {
    private val batch = StrokeSampleBatch(4) {}.begin(100)
    private val points = FloatArray(4 * 7)
    private val times = LongArray(4)

    private fun StrokeSampleBatch.input(x: Float, ms: Long, terminal: Boolean = false) =
        push(x, 0f, .6f, 1f, 2f, 3f, ms, ms + 7, terminal)

    @Test
    fun `only last slice carries the terminal flag including merged slices`() {
        batch.input(1f, 101)
        batch.input(2f, 102)
        batch.input(3f, 105, true)
        assertEquals(1, batch.take(1, points, times))
        assertFalse(batch.takenEndsStroke)
        assertEquals(108L, batch.takenQueuedMs)
        assertEquals(0, batch.take(1, points, times, onlyWhole = true))
        assertEquals(2, batch.take(2, points, times, onlyWhole = true))
        assertTrue(batch.takenEndsStroke)
        assertEquals(3f, points[6], 0f)
        assertEquals(.005f, points[25], 0f)
        assertEquals(105L, times[1])
        assertEquals(0, batch.take(1, points, times))
        assertFalse(batch.takenEndsStroke)
    }

    @Test
    fun `pen down before prior end drains keeps coordinates time and scheduling isolated`() {
        batch.input(10f, 109, true)
        assertTrue(batch.markQueued())
        val next = batch.begin(200)
        assertNotSame(batch, next)
        assertTrue(next.input(44f, 215))
        assertTrue(next.markQueued())
        batch.run()
        assertTrue(next.queued)
        assertEquals(1, batch.take(4, points, times))
        assertTrue(batch.takenEndsStroke)
        assertEquals(10f, points[0], 0f)
        assertEquals(.009f, points[24], 0f)
        batch.release()
        assertSame(batch, batch.begin(300))
        assertEquals(1, next.take(4, points, times))
        assertFalse(next.takenEndsStroke)
        assertEquals(44f, points[0], 0f)
        assertEquals(.015f, points[24], 0f)
    }

    @Test
    fun `overflow preserves up and cancellation removes the terminal marker`() {
        for (i in 1..4) assertTrue(batch.input(i.toFloat(), 100L + i))
        assertFalse(batch.input(7f, 108, true))
        assertEquals(4, batch.take(4, points, times))
        assertEquals(7f, points[18], 0f)
        assertTrue(batch.takenEndsStroke)
        batch.input(10f, 121, true)
        batch.clear()
        assertEquals(0, batch.take(4, points, times))
        assertFalse(batch.takenEndsStroke)
        assertFalse(batch.markQueued())
    }
}
