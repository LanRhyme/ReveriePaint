// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioHolidayTest {
    @Test
    fun `adjacent celebration days share one gift`() {
        assertEquals(StudioHoliday.CHRISTMAS, StudioHoliday.onDate("2026-12-24"))
        assertEquals(StudioHoliday.CHRISTMAS, StudioHoliday.onDate("2026-12-25"))
        assertEquals(StudioHoliday.NEW_YEAR, StudioHoliday.onDate("2026-12-31"))
        assertEquals(StudioHoliday.NEW_YEAR, StudioHoliday.onDate("2027-01-01"))
        assertEquals(StudioHoliday.APRIL, StudioHoliday.onDate("2027-04-01"))
        assertEquals(StudioHoliday.HALLOWEEN, StudioHoliday.onDate("2027-10-31"))
    }

    @Test
    fun `lunar events shift each year and stop at the table boundary`() {
        assertEquals(StudioHoliday.SPRING, StudioHoliday.onDate("2026-02-17"))
        assertEquals(StudioHoliday.SPRING, StudioHoliday.onDate("2027-02-06"))
        assertEquals(StudioHoliday.MOON, StudioHoliday.onDate("2026-09-25"))
        assertEquals(StudioHoliday.MOON, StudioHoliday.onDate("2027-09-15"))
        assertEquals(StudioHoliday.MOON, StudioHoliday.onDate("2100-09-18"))
        assertNull(StudioHoliday.onDate("2101-09-18"))
        assertEquals(StudioHoliday.NEW_YEAR, StudioHoliday.onDate("2101-01-01"))
    }

    @Test
    fun `ordinary days and malformed keys have no visitor`() {
        for (date in listOf("", "bad", "xxxx-12-24", "2026-12-23", "2026-12-26", "2027-01-02", "2027-02-07")) {
            assertNull(StudioHoliday.onDate(date))
        }
    }

    @Test
    fun `a bundle replaces just the missing gift and a plain palette never offers a brush`() {
        for (day in StudioHoliday.entries) {
            assertEquals(HolidayGiftAction.SAVED, day.giftAction(hasPalette = true, hasBrush = true))
            assertEquals(HolidayGiftAction.SAVE_PALETTE, day.giftAction(hasPalette = false, hasBrush = true))
            if (day.tip != null) {
                assertEquals(HolidayGiftAction.SAVE_BRUSH, day.giftAction(hasPalette = true, hasBrush = false))
                assertEquals(HolidayGiftAction.SAVE_BOTH, day.giftAction(hasPalette = false, hasBrush = false))
            } else {
                assertEquals(HolidayGiftAction.SAVED, day.giftAction(hasPalette = true, hasBrush = false))
                assertEquals(HolidayGiftAction.SAVE_PALETTE, day.giftAction(hasPalette = false, hasBrush = false))
            }
        }
    }

    @Test
    fun `each visitor has an independent palette with seven usable colors`() {
        val holidays = StudioHoliday.entries
        assertEquals(holidays.size, holidays.map { it.paletteId }.distinct().size)
        for (holiday in holidays) {
            assertEquals(7, holiday.swatches.distinct().size)
            assertTrue(holiday.swatches.all { it.matches(Regex("#[0-9A-F]{6}")) })
        }
        assertEquals(listOf("Fireworks.png", "InkPaw.png"), holidays.mapNotNull { it.tip })
    }
}
