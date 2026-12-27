// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopTileMeterTest {
    @Test fun rateUsesElapsedTimeAndIdleWindowsKeepTheLastRealDuration() {
        val meter = DesktopTileMeter(0L)
        assertEquals(DesktopTileMeter.Reading(0, 0, 0), meter.sample(0L))
        meter.record(1_500_000L)
        meter.record(2_700_000L)
        assertEquals(DesktopTileMeter.Reading(2, 4, 2_700_000), meter.sample(500_000_000L))
        assertEquals(DesktopTileMeter.Reading(2, 0, 2_700_000), meter.sample(1_500_000_000L))
        repeat(18) { meter.record(400_000L) }
        assertEquals(DesktopTileMeter.Reading(20, 9, 400_000), meter.sample(3_500_000_000L))
    }

    @Test fun anImmediateReadDoesNotConsumeFramesBeforeTheClockAdvances() {
        val meter = DesktopTileMeter(100L)
        meter.record(42L)
        assertEquals(DesktopTileMeter.Reading(1, 0, 42), meter.sample(100L))
        assertEquals(DesktopTileMeter.Reading(1, 1, 42), meter.sample(1_000_000_100L))
    }
}
