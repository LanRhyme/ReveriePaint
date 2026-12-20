/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.*
import org.junit.Test

class GamepadHistoryTest {
    private val axes = GamepadHistory()
    private fun move(x: Float, device: Int = 7) = axes.record(5, device, x, 0f, 0f, 0f, 0f, 0f)

    @Test fun `default and released axes are neutral and samples are detached`() {
        assertEquals(GamepadAxes(), axes.snapshot())
        assertTrue(move(-0.8f))
        assertFalse(move(-0.8f))
        val first = axes.snapshot()
        first.leftX = 0f
        assertFalse(axes.neutral)
        assertTrue(move(0f))
        assertEquals(listOf(-0.8f, 0f), axes.poll(0, 64).events.map { it.leftX })
        assertTrue(axes.neutral)
    }

    @Test fun `fast flick and release survive in the same poll even with a small page`() {
        move(1f)
        move(0f)
        val first = axes.poll(0, 1)
        assertEquals(1L, first.seq)
        assertFalse(first.events.single().neutral)
        assertTrue(first.current.neutral)
        val second = axes.poll(first.seq, 1)
        assertTrue(second.events.single().neutral)
        assertEquals(2L, second.seq)
        assertTrue(axes.poll(second.seq, 64).events.isEmpty())
    }

    @Test fun `invalid values never propagate non-finite coordinates into JSON`() {
        axes.record(123, 99, Float.NaN, 4f, -2f, Float.NEGATIVE_INFINITY, -1f, 2f)
        assertEquals(GamepadAxes(1, 123, 99, 0f, 1f, -1f, 0f, 0f, 1f), axes.snapshot())
        assertTrue(move(0f, 10))
        assertTrue(move(0f, 11))
        assertEquals(11, axes.deviceId)
    }

    @Test fun `overflow is detectable and pagination does not skip events`() {
        repeat(150) { move(if (it % 2 == 0) 1f else -1f) }
        val result = axes.poll(0, Int.MAX_VALUE)
        assertTrue(result.dropped)
        assertEquals((23L..150L).toList(), result.events.map { it.seq })
        assertFalse(axes.poll(22, 32).dropped)
        assertEquals(150L, axes.poll(Long.MAX_VALUE, 128).seq)
        assertEquals(1, axes.poll(22, 0).events.size)
    }

    @Test fun `focus loss drops old pushes and document switch forgets device and history`() {
        move(0.8f)
        assertTrue(axes.release(20))
        assertFalse(axes.release(21))
        val released = axes.poll(0, 64)
        assertTrue(released.dropped)
        assertTrue(released.events.single().neutral)
        assertEquals(-1, released.current.deviceId)
        axes.clear()
        assertEquals(GamepadAxes(), axes.snapshot())
        assertTrue(axes.poll(2, 64).events.isEmpty())
        assertTrue(axes.poll(2, 64).dropped)
    }
}
