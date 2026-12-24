// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeStreamlineTest {
    private val path = StrokeStreamline()

    @Test
    fun `fast sweeps leave only a short pen up segment at any zoom`() {
        for (strength in listOf(0.85, 1.0)) {
            for (scale in listOf(0.05f, 0.25f, 1f, 4f, 64f)) {
                path.begin(0f, 0f)
                for (i in 1..100) {
                    val target = i * 8f / scale
                    val previous = path.x
                    path.move(target, 0f, strength, scale)
                    assertTrue(path.x in previous..target.toDouble())
                    assertTrue((target - path.x) * scale < 24.0)
                }
                val end = 1040f / scale
                path.move(end, 0f, strength, scale)
                assertTrue((end - path.x) * scale in 12.0..24.0)
            }
        }
    }

    /** Compare RMS transverse error on a moving line, independent of speed along it. */
    private fun tremorRatio(strength: Double, speed: Double, scale: Float, angle: Double): Double {
        val ux = cos(angle)
        val uy = sin(angle)
        var error = 0.0
        var input = 0.0
        path.begin(0f, 0f)
        for (i in 1..120) {
            val offset = 2.0 * sin(2 * PI * i / 12)
            val px = ((ux * speed * i - uy * offset) / scale).toFloat()
            val py = ((uy * speed * i + ux * offset) / scale).toFloat()
            path.move(px, py, strength, scale)
            assertTrue(hypot(px - path.x, py - path.y) * scale <= 24.0)
            if (i > 24) {
                val side = (ux * path.y - uy * path.x) * scale
                error += side * side
                input += offset * offset
            }
        }
        return sqrt(error / input)
    }

    @Test
    fun `strength materially reduces sideways wobble even during a fast sweep`() {
        for (angle in listOf(0.0, PI / 4, -PI / 2)) {
            for (scale in listOf(0.25f, 1f, 4f)) {
                for (speed in listOf(3.0, 8.0)) {
                    val medium = tremorRatio(0.5, speed, scale, angle)
                    val strong = tremorRatio(0.85, speed, scale, angle)
                    val maximum = tremorRatio(1.0, speed, scale, angle)
                    assertTrue("medium=$medium strong=$strong", strong < medium * 0.6)
                    assertTrue("strong=$strong max=$maximum", maximum < strong && strong < 0.2)
                }
            }
        }
    }

    @Test
    fun `a late right angle is followed without a diagonal shortcut or rebound`() {
        path.begin(0f, 0f)
        for (i in 1..85) path.move(8f * i, 0f, 0.85, 1f)
        for (i in 1..15) {
            path.move(680f, -8f * i, 0.85, 1f)
            assertTrue(path.x <= 681.0)
        }
        assertEquals(680.0, path.x, 1.0)
        assertTrue(path.y in -120.0..-96.0)
    }

    @Test
    fun `smooth arcs remain round and a reversal releases the old heading`() {
        path.begin(80f, 0f)
        for (i in 1..180) {
            val t = i * PI / 40
            path.move((80 * cos(t)).toFloat(), (80 * sin(t)).toFloat(), 1.0, 1f)
            assertEquals(80.0, hypot(path.x, path.y), 3.0)
        }
        path.begin(0f, 0f)
        for (i in 1..40) path.move(i * 8f, 0f, 1.0, 1f)
        for (i in 1..80) {
            path.move(320f - i * 8f, 0f, 1.0, 1f)
            assertEquals(0.0, path.y, 0.0)
            assertTrue(abs(320 - i * 8 - path.x) <= 24.0)
        }
    }

    @Test
    fun `pen down and disabling streamline discard the previous direction`() {
        val fresh = StrokeStreamline()
        fresh.begin(50f, 30f)
        fresh.move(80f, 31f, 0.9, 1f)
        for (reset in listOf(true, false)) {
            tremorRatio(0.95, 5.0, 1f, 0.3)
            if (reset) path.begin(50f, 30f) else path.move(50f, 30f, 0.0, 1f)
            path.move(80f, 31f, 0.9, 1f)
            assertEquals(fresh.x, path.x, 1e-6)
            assertEquals(fresh.y, path.y, 1e-6)
        }
    }

    @Test
    fun `strong smoothing still suppresses small alternating hand tremor`() {
        path.begin(0f, 0f)
        repeat(120) {
            path.move(if (it % 2 == 0) 2f else -2f, 0f, 1.0, 1f)
            assertTrue(abs(path.x) < 0.03)
        }
    }

    @Test
    fun `small lags preserve exponential response and fast tracking does not drive pressure`() {
        for (strength in listOf(0.1, 0.5, 0.85, 1.0)) {
            path.begin(0f, 0f)
            val base = path.move(6f, 0f, strength, 1f)
            assertEquals(exp(-strength * 5.2) * 0.994 + 0.0066, base.toDouble(), 1e-6)
            assertEquals(base * 6.0, path.x, 1e-6)
        }
        path.begin(0f, 0f)
        assertTrue(path.move(200f, 0f, 0.85, 1f) < 0.04f)
        assertTrue(path.x > 170.0)
    }

    @Test
    fun `invalid scales fall back to one without poisoning the next sample`() {
        path.begin(0f, 0f)
        path.move(150f, 0f, 1.0, 1f)
        val expected = path.x
        for (scale in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f)) {
            path.begin(0f, 0f)
            path.move(150f, 0f, 1.0, scale)
            assertEquals(expected, path.x, 0.0)
        }
    }
}
