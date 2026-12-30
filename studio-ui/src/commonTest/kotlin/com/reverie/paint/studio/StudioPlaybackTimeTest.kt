// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioPlaybackTimeTest {
    @Test fun preservesFractionalTimeAndDoesNotDoubleAdvanceWhenTheDeviceStalls() {
        val clock = PlaybackTime(24)
        assertEquals(0, clock.advance(500_000_000, 0))
        assertEquals(0, clock.advance(50_000_000, 41_666_666))
        assertEquals(1, clock.advance(50_000_000, 41_666_667))
        assertEquals(0, clock.advance(500_000_000, 41_666_660))
        assertEquals(0, clock.advance(500_000_000, 41_666_667))
        assertEquals(23, clock.advance(1, 1_000_000_000))
        assertEquals(6, clock.advance(250_000_000, null))
    }

    @Test fun ignoresDisplaySleepButCatchesUpToAPhysicalPlaybackClock() {
        val clock = PlaybackTime(60)
        assertEquals(15, clock.advance(20_000_000_000L, null))
        assertEquals(120, clock.advance(4_000_000_000L, 2_000_000_000L))
    }
}
