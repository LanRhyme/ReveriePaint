// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TemporaryToolPressTest {
    @Test fun nativeTimeDistinguishesDelayedShortTapsAndQueuedLongPressesOnBothPlatforms() {
        for (start in listOf(42L, 1_750_000_000_000L)) {
            for (threshold in ShortcutBehavior.holdRange) {
                val short = TemporaryToolPress(100L, start)
                short.release(900L, start + threshold - 1)
                assertFalse(short.shouldRestore(threshold))
                val long = TemporaryToolPress(100L, start)
                long.release(100L, start + threshold)
                assertTrue(long.shouldRestore(threshold))
            }
        }
    }

    @Test fun missingOrReversedNativeTimeUsesBothDispatchTimesAndOnlyTheFirstRelease() {
        for ((start, end) in listOf(null to 820L, 820L to null, 0L to 820L, 820L to 819L)) {
            val press = TemporaryToolPress(40L, start)
            assertFalse(press.released)
            press.release(319L, end)
            assertTrue(press.released)
            press.release(320L, 1_100L)
            assertFalse(press.shouldRestore(280))
            assertTrue(press.shouldRestore(279))
        }
    }

    @Test fun shortPressRestoresAfterUseOrInterruption() {
        val press = TemporaryToolPress(100L, 720L)
        assertTrue(press.shouldRestore(280, force = true))
        press.used = true
        press.release(100L, 720L)
        assertTrue(press.shouldRestore(280))
    }
}
