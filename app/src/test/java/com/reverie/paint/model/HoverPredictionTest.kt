/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class HoverPredictionTest {
    private val hover = HoverPrediction()

    private fun move(x: Float, time: Long, mouse: Boolean = false, enabled: Boolean = true) {
        hover.update(x, 10f, time, mouse, enabled, reportRateMs = 8f, density = 1f)
    }

    @Test
    fun `forwarding the same hover to the view keeps the prediction and original velocity`() {
        move(10f, 100)
        move(18f, 108)
        assertEquals(26f, hover.x, 0f)
        move(18f, 108)
        assertEquals(26f, hover.x, 0f)
        move(26f, 116)
        assertEquals(34f, hover.x, 0f)
        assertEquals(10f, hover.y, 0f)
    }

    @Test
    fun `finger interruption exit and mouse transitions start with a fresh position`() {
        move(10f, 100)
        move(18f, 108)
        hover.reset()
        move(22f, 110)
        assertEquals(22f, hover.x, 0f)
        move(60f, 118, mouse = true)
        assertEquals(60f, hover.x, 0f)
        move(40f, 126)
        assertEquals(40f, hover.x, 0f)
    }

    @Test
    fun `disabled prediction stale events and stationary samples do not advance the cursor`() {
        move(0f, 0)
        move(10f, 8, enabled = false)
        assertEquals(10f, hover.x, 0f)
        move(70f, 109)
        assertEquals(70f, hover.x, 0f)
        move(70f, 117)
        assertEquals(70f, hover.x, 0f)
        move(75f, 117)
        assertEquals(75f, hover.x, 0f)
    }

    @Test
    fun `prediction still limits the lead to 25 dp along the direction of travel`() {
        move(0f, 100)
        hover.update(30f, 50f, 102, mouse = false, enabled = true, reportRateMs = 16f, density = 1f)
        assertEquals(45f, hover.x, 0.001f)
        assertEquals(70f, hover.y, 0.001f)
    }
}
