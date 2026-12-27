// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.RasterMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class DesktopProjectStatsTest {
    @Test
    fun editsWakeTheClockButOnlyCommittedStrokesAdvanceTheCounter() {
        val stats = DesktopProjectStats()
        stats.load(RasterMetadata(600, 800L, 42, 50L), revision = 9, now = 1000)
        stats.changed(9, true, 1200)
        stats.tick(2200)
        assertEquals(RasterMetadata(600, 800L, 42, 50L), stats.snapshot())
        stats.changed(10, true, 2250)
        stats.tick(3250)
        stats.changed(9, false, 3500)
        stats.tick(4250)
        assertEquals(RasterMetadata(600, 800L, 43, 52L), stats.snapshot())
        stats.load(RasterMetadata(), revision = 10, now = 4820)
        stats.tick(5250)
        assertEquals(RasterMetadata(300, 4820L, 0, 0L), stats.snapshot())
    }

    @Test
    fun saveAndRecoveryVersionsIncludeMixingWithoutAdvancingStrokeStatistics() {
        val stats = DesktopProjectStats()
        stats.load(RasterMetadata(), revision = 7, now = 1000)
        val original = stats.version(7)
        val input = stats.snapshot()
        stats.pigmentMixing = true
        val checkpoint = stats.version(7)
        assertNotEquals(original, checkpoint)
        assertEquals(input.copy(pigmentMixing = true), stats.snapshot())
        assertNotEquals(checkpoint, stats.version(8))
        stats.pigmentMixing = false
        assertEquals(original, stats.version(7))
        assertEquals(input.copy(pigmentMixing = false), stats.snapshot())
        stats.load(input, revision = 8, now = 1000)
        assertEquals(input, stats.snapshot())
    }

    @Test
    fun integerBoundariesDoNotWrapToNegativeValues() {
        val stats = DesktopProjectStats()
        val full = RasterMetadata(1200, 1, Int.MAX_VALUE, Long.MAX_VALUE)
        stats.load(full, revision = 1, now = 100)
        stats.changed(2, true, 1000)
        stats.tick(3000)
        assertEquals(full, stats.snapshot())
    }
}
