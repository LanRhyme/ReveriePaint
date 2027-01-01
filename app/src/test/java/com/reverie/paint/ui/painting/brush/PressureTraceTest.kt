// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class PressureTraceTest {
    @Test fun `a continuous stroke retains all positions and pressure when its buffer grows`() {
        val stroke = PressureTrace()
        for (i in 1..450) stroke.append(Offset(i.toFloat(), -i.toFloat()), i / 450f)
        assertEquals(450, stroke.size)
        for (i in 1..450) {
            assertEquals(Offset(i.toFloat(), -i.toFloat()), stroke.point(i - 1))
            assertEquals(i / 450f, stroke.pressure(i - 1), 0f)
        }
    }

    @Test fun `a missing pressure defaults to half and invalid coordinates are ignored`() {
        val stroke = PressureTrace()
        stroke.append(Offset(2f, 4f), 0f)
        stroke.append(Offset(Float.NaN, 3f), .1f)
        stroke.append(Offset.Zero, Float.NaN)
        assertEquals(2, stroke.size)
        assertEquals(.5f, stroke.pressure(0), 0f)
        assertEquals(.5f, stroke.pressure(1), 0f)
    }
}
