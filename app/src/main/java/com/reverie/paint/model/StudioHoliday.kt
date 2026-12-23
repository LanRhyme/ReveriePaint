// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

internal enum class HolidayGiftAction { SAVE_PALETTE, SAVE_BRUSH, SAVE_BOTH, SAVED }

internal enum class StudioHoliday(val paletteId: String, colors: String, val tip: String? = null) {
    CHRISTMAS("holiday_fir", "112943 226453 72B8A4 E8F8FF F4C976 DE4955 8B253C"),
    NEW_YEAR("holiday_sparks", "191444 503493 B584FF FA618C FF9855 FFE391 6EE9ED", "Fireworks.png"),
    SPRING("holiday_lantern", "651831 B62334 EE4737 FF9661 FFD064 FFF0BE 248477"),
    APRIL("holiday_paws", "242335 605471 9A90B6 D7CCE7 FFF1DF FFAD91 E66782", "InkPaw.png"),
    MOON("holiday_moon", "14233F 305283 6598B4 C4E4DE FFF4CD FAD075 CE7A37"),
    HALLOWEEN("holiday_ghost", "211834 493164 9456AD E7D5FF 9ADED1 FFB545 E56129");

    val swatches = colors.split(' ').map { "#$it" }

    fun giftAction(hasPalette: Boolean, hasBrush: Boolean): HolidayGiftAction = when {
        tip != null && !hasBrush -> if (hasPalette) HolidayGiftAction.SAVE_BRUSH else HolidayGiftAction.SAVE_BOTH
        hasPalette -> HolidayGiftAction.SAVED
        else -> HolidayGiftAction.SAVE_PALETTE
    }

    companion object {
        /** The studio already refreshes its local yyyy-MM-dd key once a minute. */
        fun onDate(day: String): StudioHoliday? {
            if (day.length != 10 || day[4] != '-' || day[7] != '-') return null
            val year = day.take(4).toIntOrNull() ?: return null
            val dates = lunarDates.getOrNull(year - 2020)
            return when (day.takeLast(5)) {
                "12-24", "12-25" -> CHRISTMAS
                "12-31", "01-01" -> NEW_YEAR
                "04-01" -> APRIL
                "10-31" -> HALLOWEEN
                dates?.substringBefore(' ') -> SPRING
                dates?.substringAfter(' ') -> MOON
                else -> null
            }
        }
    }
}

// 正月初一、八月十五。香港天文台公历与农历对照表，避免旧系统日历的闰月与朔日误差。
// https://www.hko.gov.hk/tc/gts/time/conversion.htm
private val lunarDates = arrayOf(
    "01-25 10-01", "02-12 09-21", "02-01 09-10", "01-22 09-29", "02-10 09-17", // 2020
    "01-29 10-06", "02-17 09-25", "02-06 09-15", "01-26 10-03", "02-13 09-22", // 2025
    "02-03 09-12", "01-23 10-01", "02-11 09-19", "01-31 09-08", "02-19 09-27", // 2030
    "02-08 09-16", "01-28 10-04", "02-15 09-24", "02-04 09-13", "01-24 10-02", // 2035
    "02-12 09-20", "02-01 09-10", "01-22 09-28", "02-10 09-17", "01-30 10-05", // 2040
    "02-17 09-25", "02-06 09-15", "01-26 10-04", "02-14 09-22", "02-02 09-11", // 2045
    "01-23 09-30", "02-11 09-19", "02-01 09-07", "02-19 09-26", "02-08 09-16", // 2050
    "01-28 10-05", "02-15 09-24", "02-04 09-13", "01-24 10-02", "02-12 09-21", // 2055
    "02-02 09-09", "01-21 09-28", "02-09 09-17", "01-29 10-06", "02-17 09-25", // 2060
    "02-05 09-15", "01-26 10-03", "02-14 09-23", "02-03 09-11", "01-23 09-29", // 2065
    "02-11 09-19", "01-31 09-08", "02-19 09-26", "02-07 09-16", "01-27 10-05", // 2070
    "02-15 09-24", "02-05 09-12", "01-24 10-01", "02-12 09-20", "02-02 09-10", // 2075
    "01-22 09-28", "02-09 09-17", "01-29 10-06", "02-17 09-26", "02-06 09-14", // 2080
    "01-26 10-03", "02-14 09-22", "02-03 09-11", "01-24 09-29", "02-10 09-18", // 2085
    "01-30 09-08", "02-18 09-27", "02-07 09-16", "01-27 10-05", "02-15 09-24", // 2090
    "02-05 09-13", "01-25 09-30", "02-12 09-20", "02-01 09-09", "01-21 09-29", // 2095
    "02-09 09-18", // 2100
)
