/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeFiltersTest {
    private val filter = StrokeFilters()

    private fun reset(samples: Int = 1) = filter.begin(0f, 0f, 0.2, 0.0, 0.0, 179.0, samples)

    @Test
    fun `dynamic applies Krita mass and quadratic drag and clears momentum on pen down`() {
        reset()
        filter.dynamic(160f, 0f, 4, 1.0, 0.0)
        assertEquals(1f, filter.x, 0.0001f)
        reset()
        filter.dynamic(160f, 0f, 4, 1.0, 0.5)
        assertEquals(0.875f, filter.x, 0.0001f)
        reset()
        filter.dynamic(160f, 0f, 4, 0.0, 1.0)
        assertEquals(80f, filter.x, 0.0001f)
    }

    @Test
    fun `a batched straight segment matches individual 4 ms events`() {
        reset()
        for (i in 1..4) filter.dynamic(2f * i, -3f * i, 4, 0.05, 0.8)
        val x = filter.x
        val y = filter.y
        reset()
        filter.dynamic(8f, -12f, 16, 0.05, 0.8)
        assertEquals(x, filter.x, 0.0001f)
        assertEquals(y, filter.y, 0.0001f)
    }

    @Test
    fun `stabilizer delay rejects jitter and ring wraps without leaking previous strokes`() {
        reset(2)
        assertFalse(filter.stabilize(3f, 4f, 0.9, 1.0, 0.0, 0.0, 5.0, true))
        assertTrue(filter.stabilize(10f, 0f, 0.8, 10.0, -6.0, -179.0, 5.0, true))
        assertEquals(5f, filter.x, 0f)
        assertEquals(0.5, filter.pressure, 1e-6)
        assertEquals(5.0, filter.tiltX, 1e-6)
        assertEquals(-3.0, filter.tiltY, 1e-6)
        assertEquals(180.0, filter.rotation, 1e-6)
        filter.stabilize(20f, 0f, 0.9, 3.0, 0.0, -170.0, 0.0, false)
        assertEquals(15f, filter.x, 0f)
        assertEquals(0.9, filter.pressure, 0.0)
        assertEquals(-170.0, filter.rotation, 0.0)
        filter.stabilize(30f, 0f, 0.5, 0.0, 0.0, 0.0, 0.0, true)
        assertEquals(25f, filter.x, 0f)
        reset(3)
        filter.stabilize(3f, 0f, 0.2, 0.0, 0.0, 0.0, 0.0, true)
        assertEquals(1f, filter.x, 0f)
    }

    @Test
    fun `pixel keeps the diagonal neighbor and its own sensors not the stair corner`() {
        assertEquals(-0.5f, StrokeFilters.center(-0.02f), 0f)
        assertEquals(1.5f, StrokeFilters.center(1.98f), 0f)
        filter.begin(0.5f, 0.5f, 0.1, 0.0, 0.0, 0.0, 1)
        assertFalse(filter.pixel(1.5f, 0.5f, 0.2, 0.0, 0.0, 0.0))
        assertFalse(filter.pixel(1.5f, 1.5f, 0.4, 7.0, 0.0, 0.0))
        assertTrue(filter.pixel(2.5f, 1.5f, 0.9, 1.0, 0.0, 0.0))
        assertEquals(1.5f, filter.x, 0f)
        assertEquals(1.5f, filter.y, 0f)
        assertEquals(0.4, filter.pressure, 0.0)
        assertEquals(7.0, filter.tiltX, 0.0)
        assertFalse(filter.pixel(1.5f, 1.5f, 0.4, 7.0, 0.0, 0.0))
        assertTrue(filter.pixel(8.5f, 1.5f, 0.5, 7.0, 0.0, 0.0))
        assertEquals(8.5f, filter.x, 0f)
    }

    @Test
    fun `pixel ends at a single cell and disabled finish does not chase the cursor`() {
        assertEquals(TailStepPlan(1, 0), StrokeTailMath.tailStepPlan(true, 24.0, true, pixel = true))
        assertEquals(TailStepPlan(0, 0), StrokeTailMath.tailStepPlan(true, 0.0, true, pixel = true))
        assertEquals(TailStepPlan(0, 0), StrokeTailMath.tailStepPlan(false, 24.0, false))
    }

    @Test
    fun `invalid saved options are bounded`() {
        val o = StrokeFilterOptions(Double.NaN, -1.0, 500, 110.0, weightedSpeed = 0.0).bounded()
        assertEquals(StrokeFilterOptions().mass, o.mass, 0.0)
        assertEquals(0.0, o.drag, 0.0)
        assertEquals(300, o.samples)
        assertEquals(100.0, o.delay, 0.0)
        assertEquals(0.1, o.weightedSpeed, 0.0)
    }

    @Test
    fun `new options round trip without overwriting older smoothing fields`() {
        val json = JSONObject().put("stroke_smoothing_type", 2)
        assertEquals(StrokeFilterOptions(), StrokeFilterOptions.readFrom(json))
        val options = StrokeFilterOptions(0.13, 0.76, 41, 22.0, false, false, 3.5)
        options.writeTo(json)
        assertEquals(options, StrokeFilterOptions.readFrom(JSONObject(json.toString())))
        assertEquals(2, json.getInt("stroke_smoothing_type"))
    }

    @Test
    fun `pixel retains sparse turn after a tentative neighbor`() {
        reset()
        assertFalse(filter.pixel(1f, 0f, 1.0, 0.0, 0.0, 0.0))
        assertTrue(filter.pixel(10f, 0f, 1.0, 0.0, 0.0, 0.0))
        assertTrue(filter.pixel(1f, 0f, 1.0, 0.0, 0.0, 0.0))
        assertEquals(10f, filter.x, 0f)
    }
}
