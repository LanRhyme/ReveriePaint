/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PressureSmoothingMathTest {

    @Test
    fun `zero strength passes target pressure through unchanged`() {
        assertEquals(1.0, PressureSmoothingMath.computeAlpha(0f, 8L), 1e-6)
        assertEquals(0.85, PressureSmoothingMath.step(0.1, 0.85, 0f, 8L), 1e-6)
    }

    @Test
    fun `dt normalization produces equivalent attenuation across 120Hz and 240Hz`() {
        val strength = 0.6f
        // One 120Hz step (8ms) vs two 240Hz steps (4ms each)
        val afterOne8ms = PressureSmoothingMath.step(0.2, 1.0, strength, 8L)
        val mid4ms = PressureSmoothingMath.step(0.2, 1.0, strength, 4L)
        val afterTwo4ms = PressureSmoothingMath.step(mid4ms, 1.0, strength, 4L)
        assertEquals(afterOne8ms, afterTwo4ms, 1e-6)
    }

    @Test
    fun `higher strength yields stronger spike attenuation`() {
        val low = PressureSmoothingMath.step(0.2, 1.0, 0.2f, 8L)
        val mid = PressureSmoothingMath.step(0.2, 1.0, 0.5f, 8L)
        val high = PressureSmoothingMath.step(0.2, 1.0, 1.0f, 8L)
        assertTrue(low > mid && mid > high)
        assertTrue(high > 0.2 && low < 1.0)
    }
}
