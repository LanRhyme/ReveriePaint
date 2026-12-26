/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickSliderInputTest {
    @Test
    fun `size keeps hundredths above 100 and respects brush limits`() {
        val input = QuickSliderInput.size(0.5, 500.0)
        assertEquals("125.25", input.text(125.25))
        assertEquals("500", input.text(500.0))
        assertEquals(0.5, input.toParameter(0.5))
        assertEquals(125.25, input.toParameter(125.25))
        assertNull(input.toParameter(500.01))
        assertNull(input.toParameter(Double.NaN))
    }

    @Test
    fun `percentage accepts zero except for gradient and converts only once`() {
        val percent = QuickSliderInput.percent()
        assertEquals("45.5", percent.text(0.455))
        assertEquals(0.455, percent.toParameter(45.5))
        assertEquals(0.0, percent.toParameter(0.0))
        assertEquals(1.0, percent.toParameter(100.0))
        assertNull(percent.toParameter(100.1))
        val gradient = QuickSliderInput.percent(OpacityTarget.GRADIENT.clamp(0.0))
        assertNull(gradient.toParameter(0.9))
        assertEquals(0.01, gradient.toParameter(1.0))
    }

    @Test
    fun `slider input distinguishes normalized percentages from color channels and signed angles`() {
        val ratio = QuickSliderInput.slider(0.1f, 0.9f, "%")
        assertEquals("45", ratio.text(0.45))
        assertEquals(0.1, ratio.toParameter(10.0))
        assertNull(ratio.toParameter(91.0))
        assertEquals(45.0, QuickSliderInput.slider(0f, 100f, "%").toParameter(45.0))
        assertEquals("-12.5", QuickSliderInput.slider(-180f, 180f, "°").text(-12.5))
        assertEquals("100", QuickSliderInput.slider(0f, 100f, "", 0).text(100.0))
    }
}
