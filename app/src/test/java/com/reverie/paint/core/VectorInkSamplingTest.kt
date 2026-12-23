// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.StrokeFilters
import com.reverie.paint.model.VectorInkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorInkSamplingTest {
    @Test
    fun `vector drawing follows brush smoothing while edit gestures stay at the pointer`() {
        for (type in PaintViewModel.SMOOTHING_OFF..PaintViewModel.SMOOTHING_PIXEL) {
            assertEquals(type, VectorInkMode.DRAW.vectorSmoothingType(type))
            for (mode in VectorInkMode.entries) {
                if (mode == VectorInkMode.DRAW) continue
                assertEquals(PaintViewModel.SMOOTHING_OFF, mode.vectorSmoothingType(type))
                assertTrue(mode.appendVectorEndpoint(type, finishCurve = false))
            }
        }
    }

    @Test
    fun `pen up does not undo stabilizer delay when finish curve is disabled`() {
        val mode = VectorInkMode.DRAW
        val type = mode.vectorSmoothingType(PaintViewModel.SMOOTHING_STABILIZER)
        val filter = StrokeFilters()
        filter.begin(0f, 0f, 1.0, 0.0, 0.0, 0.0, 4)
        assertFalse(filter.stabilize(3f, 4f, 1.0, 0.0, 0.0, 0.0, 5.0, true))
        assertFalse(mode.appendVectorEndpoint(type, finishCurve = false))
        assertTrue(mode.appendVectorEndpoint(type, finishCurve = true))
        assertTrue(mode.appendVectorEndpoint(PaintViewModel.SMOOTHING_OFF, finishCurve = false))
        assertTrue(mode.appendVectorEndpoint(PaintViewModel.SMOOTHING_BASIC, finishCurve = false))
    }
}
