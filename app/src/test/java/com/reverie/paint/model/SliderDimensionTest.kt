// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SliderDimensionTest {
    @Test
    fun `spring undershoot cannot turn into a negative corner size`() {
        for (size in listOf(-0.024317112f, -0.044449516f, 0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, QuickSliderStyle.safeThumbDimension(size), 0f)
        }
        assertEquals(3.5f, QuickSliderStyle.safeThumbDimension(3.5f), 0f)
    }
}
