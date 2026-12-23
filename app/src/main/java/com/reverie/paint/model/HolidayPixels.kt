// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** A separate, temporary drawing. A digit selects one of the seven inks, a dot leaves a cell unlit. */
internal class HolidayPixels(day: StudioHoliday, val columns: Int) {
    init {
        require(columns in 12..24)
    }

    private val motif = when (day) {
        StudioHoliday.CHRISTMAS -> listOf(
            "...4...", "..232..", ".21512.", "..142..", ".25112.", "2142152", "...6...",
        )
        StudioHoliday.NEW_YEAR -> listOf(
            ".5.4.5.", "..4.4..", "5..3..5", ".43534.", "5..3..5", "..4.4..", ".5.4.5.",
        )
        StudioHoliday.SPRING -> listOf(
            "..444..", ".22222.", "1242421", "1242421", ".22222.", "..444..", "...2...",
        )
        StudioHoliday.APRIL -> listOf(
            "..5.5..", "4.5.5.4", "4.....4", "...5...", "..555..", ".55655.", ".55.55.",
        )
        StudioHoliday.MOON -> listOf(
            "..444..", ".44444.", "4444445", "4444455", "4444555", ".44555.", "..555..",
        )
        StudioHoliday.HALLOWEEN -> listOf(
            "...4...", ".56565.", "5555555", "5.555.5", "555.555", "6.5.5.6", ".66566.",
        )
    }

    private val side = when (day) {
        StudioHoliday.CHRISTMAS -> listOf(".....", ".....", "..2..", ".212.", "..1..", ".211.", "21211")
        StudioHoliday.NEW_YEAR -> listOf(".....", "..6..", ".2.2.", "62526", ".2.2.", "..6..", ".....")
        StudioHoliday.SPRING -> listOf("..3..", ".444.", ".212.", ".212.", ".444.", "..2..", ".....")
        StudioHoliday.APRIL -> listOf(".....", ".3.3.", "2...2", "..3..", ".333.", ".3.3.", ".....")
        StudioHoliday.MOON -> listOf(".....", "...5.", ".....", ".....", "..3..", ".332.", "22221")
        StudioHoliday.HALLOWEEN -> listOf(".....", ".2.2.", "..2..", ".....", "4...4", "2.2.2", "12121")
    }

    val inks = IntArray(columns * 7) { cell ->
        val x = cell % columns
        val y = cell / columns
        val center = x - (columns - 7) / 2
        val edge = minOf(x, columns - 1 - x)
        val digit = when {
            center in 0..6 -> motif[y][center]
            columns >= 19 && edge < 5 -> side[y][edge]
            else -> '.'
        }
        digit.digitToIntOrNull() ?: -1
    }

    fun cellAt(x: Float, y: Float): Int? {
        if (x !in 0f..1f || y !in 0f..1f || x == 1f || y == 1f) return null
        return (y * 7).toInt() * columns + (x * columns).toInt()
    }
}
