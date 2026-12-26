// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.model.CanvasUnit.*
import kotlin.test.Test
import kotlin.test.assertEquals

class CanvasUnitTest {
    @Test fun paperAndPhotoUnitsMatchTheAndroidCreationScreen() {
        assertEquals(2480, unitToPx(210.0, MM, 300))
        assertEquals(3508, unitToPx(297.0, MM, 300))
        assertEquals(4961, unitToPx(210.0, MM, 600))
        assertEquals(7016, unitToPx(297.0, MM, 600))
        assertEquals("210", formatUnitValue(pxToUnit(2480.0, MM, 300), MM))
        assertEquals("21", formatUnitValue(pxToUnit(2480.0, CM, 300), CM))
        assertEquals(3000, unitToPx(10.0, INCH, 300))
        assertEquals(2400, unitToPx(8.0, INCH, 300))
        assertEquals(6000, unitToPx(10.0, INCH, 600))
    }

    @Test fun limitsAndDensityClampingStayCompatible() {
        assertEquals(8..8192, MIN_CANVAS_SIZE..MAX_CANVAS_SIZE)
        assertEquals(72..1200, MIN_CANVAS_DPI..MAX_CANVAS_DPI)
        assertEquals(72, unitToPx(25.4, MM, 0))
        assertEquals(1200, unitToPx(2.54, CM, 4800))
        assertEquals(2.0, pxToUnit(144.0, INCH, -5))
        assertEquals(2.0, pxToUnit(2400.0, INCH, 2500))
        assertEquals(50.5, pxToUnit(50.5, PX, 300))
        assertEquals(50, unitToPx(50.5, PX, 300))
        assertEquals(52, unitToPx(51.5, PX, 300))
    }

    @Test fun compactFormattingRetainsPrecisionTrailingZeroesAndTiesToEven() {
        assertEquals("2", formatUnitValue(2.5, PX))
        assertEquals("2", formatUnitValue(2.04, MM))
        assertEquals("-0.2", formatUnitValue(-.25, MM))
        assertEquals("0.10", formatUnitValue(.1, INCH))
        assertEquals("1.20", formatUnitValue(1.2, CM))
        assertEquals("1.12", formatUnitValue(1.125, INCH))
        assertEquals("1.38", formatUnitValue(1.375, CM))
        assertEquals("0", formatUnitValue(-.001, CM))
    }

    @Test fun originalSampleSurvivesDisplayChangesAndPrintDensityControlsPhysicalSizes() {
        val sample = CanvasLength(1600.0, PX, 300)
        assertEquals("135.46667", sample.inputText(MM, 300))
        assertEquals("13.54667", sample.inputText(CM, 300))
        assertEquals("5.33333", sample.inputText(INCH, 300))
        assertEquals("1600", sample.inputText(PX, 300))
        assertEquals(3200, sample.pixelsAt(600))
        val width = CanvasLength(210.0, MM, 300)
        assertEquals("8.26772", width.inputText(INCH, 600))
        assertEquals("4961", width.inputText(PX, 600))
        assertEquals("21", width.inputText(CM, 600))
        assertEquals("2480", width.inputText(PX, 300))
    }

    @Test fun editableValuesRoundTripAtMinimumAndMaximumPrintDensities() {
        for (px in listOf(8, 9, 333, 1599, 2048, 3508, 4095, 8191, 8192)) {
            for (dpi in listOf(72, 300, 1200)) {
                val source = CanvasLength(px.toDouble(), PX, dpi)
                for (unit in CanvasUnit.entries) {
                    val displayed = source.inputText(unit, dpi)
                    assertEquals(px, unitToPx(displayed.toDouble(), unit, dpi), "$px px at $dpi dpi in $unit")
                }
            }
        }
    }
}
