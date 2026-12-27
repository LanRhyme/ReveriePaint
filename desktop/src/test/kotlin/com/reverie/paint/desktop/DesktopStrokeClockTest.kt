// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import kotlin.test.*

class DesktopStrokeClockTest {
    @Test fun movingPointerResetsDwellAndTimestampsStayMonotonicAcrossBatches() {
        val clock = DesktopStrokeClock(2000, 33, 10f, 20f, .4f, now = 0)
        assertFalse(clock.tick(32_000_000))
        assertTrue(clock.tick(40_000_000))
        assertEquals(40, clock.elapsedMs)
        assertTrue(clock.tick(72_000_000))
        assertEquals(72, clock.elapsedMs)
        assertEquals(72, clock.sample(40f, 50f, .7f, 2060, now = 74_000_000))
        assertEquals(40f, clock.x)
        assertEquals(.7f, clock.pressure)
        assertFalse(clock.tick(106_000_000))
        assertTrue(clock.tick(107_000_000))
        assertEquals(105, clock.elapsedMs)
        assertTrue(clock.tick(5_000_000_000L))
        assertEquals(205, clock.elapsedMs)
        assertFalse(clock.tick(5_000_000_000L))
    }

    @Test fun aNormalBrushOnlyUsesPointerEvents() {
        val clock = DesktopStrokeClock(600, 0, 1f, 1f, 1f, now = 0)
        assertFalse(clock.tick(1_000_000_000))
        assertEquals(20, clock.sample(4f, 5f, 1f, 620))
        assertEquals(20, clock.sample(6f, 5f, 1f, 619))
        assertEquals(35, clock.sample(6f, 5f, 1f, 635))
    }
}
