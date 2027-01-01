// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components

import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class SliderPopupMotionTest {
    @Test
    fun `vertical slider bubbles originate on the rail side in both layout directions`() {
        val left = TransformOrigin(0f, 0.5f)
        val right = TransformOrigin(1f, 0.5f)
        assertEquals(left, sliderPopupOrigin(Alignment.CenterStart, LayoutDirection.Ltr))
        assertEquals(right, sliderPopupOrigin(Alignment.CenterEnd, LayoutDirection.Ltr))
        assertEquals(right, sliderPopupOrigin(Alignment.CenterStart, LayoutDirection.Rtl))
        assertEquals(left, sliderPopupOrigin(Alignment.CenterEnd, LayoutDirection.Rtl))
    }

    @Test
    fun `horizontal slider readout remains anchored above the thumb`() {
        for (direction in LayoutDirection.entries) {
            assertEquals(TransformOrigin(0.5f, 1f), sliderPopupOrigin(Alignment.TopCenter, direction))
        }
    }
}
