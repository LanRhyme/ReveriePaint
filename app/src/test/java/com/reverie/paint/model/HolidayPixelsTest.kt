// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidayPixelsTest {
    @Test
    fun `every grid width preserves the central picture and uses only available inks`() {
        for (day in StudioHoliday.entries) {
            val reference = HolidayPixels(day, 13)
            for (columns in 12..24) {
                val picture = HolidayPixels(day, columns)
                assertEquals(columns * 7, picture.inks.size)
                assertTrue(picture.inks.all { it == -1 || it in day.swatches.indices })
                assertTrue(picture.inks.any { it >= 0 })
                for (y in 0..6) for (x in 0..6) {
                    assertEquals(
                        reference.inks[y * 13 + 3 + x],
                        picture.inks[y * columns + (columns - 7) / 2 + x],
                    )
                }
            }
        }
    }

    @Test
    fun `a tap maps to the drawn cell and never wraps to the next row`() {
        val picture = HolidayPixels(StudioHoliday.CHRISTMAS, 22)
        assertEquals(0, picture.cellAt(0f, 0f))
        assertEquals(153, picture.cellAt(0.999f, 0.999f))
        assertEquals(77, picture.cellAt(0.5f, 0.5f))
        for (outside in listOf(-0.01f, 1f, 1.1f, Float.NaN, Float.NEGATIVE_INFINITY)) {
            assertNull(picture.cellAt(outside, 0.5f))
            assertNull(picture.cellAt(0.5f, outside))
        }
    }
}
