// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

class CreationStatisticsTest {
    @Test
    fun sharedActivityCountsCurrentStreakAcrossMonthBoundariesAndExcludesFutureDates() {
        val root = JSONObject()
        val history = listOf("2025-01-01", "2025-01-02", "2025-12-30", "2025-12-31", "2026-01-01", "2026-01-03")
        history.forEach { CreationStatistics.addActivity(root, it, strokes = 250, seconds = 30) }
        val stats = CreationStatistics.summary(root, "2026-01-01", emptyList())
        assertEquals(3, stats.currentStreakDays)
        assertEquals(3, stats.longestStreakDays)
        assertEquals(4, stats.activeDaysPastYear)
        assertEquals(1500L, stats.totalStrokes)
        assertEquals(180L, stats.totalDurationSeconds)
        assertEquals(3, CreationStatistics.computeStreaks(history.toSet(), "2026-01-02").first)
    }

    @Test
    fun oldCountersCanBeReadAndIncrementedWithoutNegativeTotalsOrOverflow() {
        val root = JSONObject("""{"daily":{"2024-01-01":{"strokes":-1,"canvasesCreated":-4}}}""")
        CreationStatistics.addActivity(root, "2024-01-01", Int.MAX_VALUE, Long.MAX_VALUE, Int.MAX_VALUE)
        CreationStatistics.addActivity(root, "2024-01-01", 3, 2, 1)
        CreationStatistics.addActivity(root, "2024-01-02", 0, 70, 1)
        val stats = CreationStatistics.summary(root, "2024-01-02", emptyList())
        assertEquals(Int.MAX_VALUE.toLong(), stats.totalStrokes)
        assertEquals(Long.MAX_VALUE, stats.totalDurationSeconds)
        assertEquals(Int.MAX_VALUE, stats.totalCanvases)
    }

    @Test
    fun ratioAndPresetRankingsUseAndroidLimitsAndIgnoreMalformedEntries() {
        val root = JSONObject()
        repeat(8) { index -> repeat(index) { CreationStatistics.addBrush(root, "brush$index") } }
        CreationStatistics.addBrush(root, "  ")
        val sizes = listOf(640 to 480, 1600 to 1200, 1280 to 720, 1921 to 1080, 0 to 0, 64 to 64, 2 to 3, 3 to 2)
        val stats = CreationStatistics.summary(root, "2026-12-26", sizes)
        assertEquals(sizes.size, stats.totalCanvases)
        assertEquals(listOf("4:3" to 2, "16:9" to 2, "1:1" to 1, "2:3" to 1), stats.topAspectRatios)
        assertEquals((7 downTo 3).map { "brush$it" to it }, stats.topBrushes)
    }
}
