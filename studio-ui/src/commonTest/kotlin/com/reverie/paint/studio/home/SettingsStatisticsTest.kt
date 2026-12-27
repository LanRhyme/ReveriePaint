// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.model.DailyActivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SettingsStatisticsTest {
    @Test
    fun heatmapStartsOnMondayAndRetainsLeapDayAcrossBothScreens() {
        val today = "2024-02-29"
        val dates = activityCalendar(today, 52, "en-US", "yyyy-MM-dd")
        assertEquals(52, dates.weeks.size)
        assertEquals(364, dates.weeks.flatten().distinct().size)
        assertEquals("2024-02-26", dates.weeks.last().first())
        assertEquals(today, dates.weeks.last()[3])
        assertEquals("2024-03-03", dates.weeks.last().last())
        assertEquals(today, dates.displayDate(today))
        val levels = CreationStatsSummary(
            dailyActivities = listOf(
                DailyActivity("2024-02-26", strokes = 4000),
                DailyActivity(today, strokes = 20),
                DailyActivity("2024-03-02", strokes = 5000),
            ).associateBy { it.date },
            asOfDate = today,
        ).activityLevels()
        assertEquals(24, levels.size)
        assertEquals(listOf(4, 0, 0, 1, 0, 0, 0), levels.last())
    }

    @Test
    fun crowdedFirstMonthLeavesTheNextLabelVisible() {
        val dates = activityCalendar("2026-01-04", 2, "en-US", "yyyy-MM-dd")
        assertEquals("2026-01-04", dates.weeks.last().last())
        val split = activityCalendar("2026-01-05", 2, "en-US", "yyyy-MM-dd")
        assertFalse(0 in split.monthHeaders)
        assertEquals("Jan", split.monthHeaders[1])
    }

    @Test
    fun strokeCountsKeepTheFullValueForSelectedDaysAndUseLocalUnitsForLargeTotals() {
        assertEquals("9,999", formatStrokeCount(9999, "en-US", "%.1fk"))
        assertEquals("25.0k", formatStrokeCount(25000, "en-US", "%.1fk"))
        assertEquals("2.5万", formatStrokeCount(25000, "zh-CN", "%.1f万"))
        assertEquals("25,000", formatStrokeCount(25000, "en-US"))
    }
}
