// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AutoSaveTimingTest {
    @Test
    fun periodicWaitsForPenUpAndTakesPriorityWhenBothAreDue() {
        assertNull(autoSaveTrigger(299_999, 8_000, 5, 0, false))
        assertNull(autoSaveTrigger(300_000, 7_999, 5, 60, true))
        assertEquals(AutoSaveTrigger.Periodic, autoSaveTrigger(300_000, 8_000, 5, 0, false))
        assertEquals(AutoSaveTrigger.Periodic, autoSaveTrigger(300_000, 15_000, 5, 60, true))
    }

    @Test
    fun earlyCheckpointNeedsActivityAndBothCooldowns() {
        assertNull(autoSaveTrigger(59_999, 15_000, 5, 60, true))
        assertNull(autoSaveTrigger(60_000, 14_999, 5, 60, true))
        assertNull(autoSaveTrigger(60_000, 15_000, 5, 59, false))
        assertEquals(AutoSaveTrigger.Idle, autoSaveTrigger(60_000, 15_000, 5, 60, false))
        assertEquals(AutoSaveTrigger.Idle, autoSaveTrigger(60_000, 15_000, 5, 0, true))
    }

    @Test
    fun invalidIntervalsAndNegativeElapsedTimesAreNeverDue() {
        assertNull(autoSaveTrigger(600_000, 30_000, 0, 61, true))
        assertNull(autoSaveTrigger(600_000, 30_000, Int.MAX_VALUE, 0, false))
        assertNull(autoSaveTrigger(-1, 30_000, 5, 60, true))
        assertNull(autoSaveTrigger(600_000, -1, 5, 60, true))
    }
}
