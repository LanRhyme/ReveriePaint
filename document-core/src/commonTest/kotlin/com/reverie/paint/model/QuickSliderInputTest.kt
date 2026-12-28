/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuickSliderInputTest {
    @Test
    fun sizeKeepsHundredthsAbove100AndRespectsBrushLimits() {
        val input = QuickSliderInput.size(0.5, 500.0)
        assertEquals("125.25", input.text(125.25))
        assertEquals("500", input.text(500.0))
        assertEquals(0.5, input.toParameter(0.5))
        assertEquals(125.25, input.toParameter(125.25))
        assertNull(input.toParameter(500.01))
        assertNull(input.toParameter(Double.NaN))
    }

    @Test
    fun percentageAcceptsZeroExceptForGradientAndConvertsOnlyOnce() {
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
    fun sliderInputDistinguishesNormalizedPercentagesFromColorChannelsAndSignedAngles() {
        val ratio = QuickSliderInput.slider(0.1f, 0.9f, "%")
        assertEquals("45", ratio.text(0.45))
        assertEquals(0.1, ratio.toParameter(10.0))
        assertNull(ratio.toParameter(91.0))
        assertEquals(45.0, QuickSliderInput.slider(0f, 100f, "%").toParameter(45.0))
        assertEquals("-12.5", QuickSliderInput.slider(-180f, 180f, "°").text(-12.5))
        assertEquals("100", QuickSliderInput.slider(0f, 100f, "", 0).text(100.0))
    }

    @Test
    fun readoutAndKeypadKeepTheirOriginalRoundingAndTrailingZeros() {
        assertEquals("4.0", quickSliderFixed(4.0, 1))
        assertEquals("125.30", quickSliderFixed(125.3, 2))
        assertEquals("4", QuickSliderInput.size(.5, 100.0).text(4.0))
        assertEquals("1.01", QuickSliderInput.size(.5, 100.0).text(1.005))
        assertEquals("2", QuickSliderInput.slider(0f, 10f, "", 0).text(2.5))
        assertEquals("29.5", QuickSliderInput.percent().text(.29457366))
    }

    @Test
    fun displayedFallbacksAreBoundedAndInvalidSubmissionsDoNotChangeTheParameter() {
        val gradient = QuickSliderInput.percent(.01)
        assertEquals("1", gradient.text(Double.NaN))
        assertEquals("1", gradient.text(-.01))
        assertEquals("100", gradient.text(1.2))
        assertNull(gradient.toParameter(Double.POSITIVE_INFINITY))
        assertNull(gradient.toParameter(Double.NEGATIVE_INFINITY))
        assertNull(gradient.toParameter(Double.NaN))
        assertNull(QuickSliderInput.percent().toParameter(-.1))
        val locked = QuickSliderInput.size(10.0, 1.0)
        assertEquals("10", locked.text(.5))
        assertEquals(10.0, locked.toParameter(10.0))
        assertNull(locked.toParameter(10.01))
    }
}
