// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AprilChaseRulesTest {
    private fun target() = AprilChaseMotion(800f, 640f, 400f, 320f, 0L)

    @Test
    fun `launch starts at the dock and clears the skip button before tracking`() {
        val button = AprilChaseMotion(360f, 640f, 260f, 602f, 0)
        button.launch(-0.25f)
        button.point(260f, 602f, 0)
        assertEquals(602f, button.y, 0f)
        button.advance(16)
        assertTrue(button.y in 580f..600f)
        assertFalse(button.tracking)
        for (ms in 32L..320L step 16) button.advance(ms)
        assertTrue(button.y < 530f)
    }

    @Test
    fun `opposite approaches push the same resting button in opposite directions`() {
        for (direction in listOf(-1, 1)) {
            val button = target()
            button.point(400f + direction * 80f, 320f, 0)
            button.advance(50)
            assertTrue((button.x - 400f) * direction < 0)
            assertEquals(320f, button.y, 0.01f)
        }
    }

    @Test
    fun `the velocity of a crossing swipe affects the escape even at the same finger location`() {
        val up = target()
        val down = target()
        up.point(250f, 400f, 0)
        down.point(250f, 240f, 0)
        for (button in listOf(up, down)) {
            button.point(330f, 320f, 50)
            button.advance(100)
        }
        assertTrue(up.y > 320f)
        assertTrue(down.y < 320f)
    }

    @Test
    fun `steering changes during a continuous hold without restarting the timer`() {
        val a = target()
        val b = target()
        for (button in listOf(a, b)) {
            button.point(382f, 320f, 0)
            button.advance(50)
        }
        a.point(a.x, a.y - 18f, 50)
        b.point(b.x, b.y + 18f, 50)
        a.advance(100)
        b.advance(100)
        assertTrue(a.y > b.y)
        assertTrue(a.fraction > 0f && b.fraction > 0f)
    }

    @Test
    fun `a stationary finger cannot win even at a corner or without move events`() {
        for (x in listOf(42f, 180f, 318f)) {
            for (y in listOf(42f, 192f, 440f)) {
                val button = AprilChaseMotion(360f, 550f, x, y, 0L)
                button.point(x, y, 0)
                for (ms in 8L..2000L step 8) {
                    button.advance(ms)
                    assertTrue(button.x in 42f..318f && button.y in 42f..440f)
                }
                assertFalse(button.caught)
                assertEquals(0f, button.fraction, 0f)
                assertTrue(hypot(x - button.x, y - button.y) > 32f)
            }
        }
    }

    @Test
    fun `following only the last displayed position can win after 1200 ms on different frame rates`() {
        for (frame in listOf(8L, 16L, 33L)) {
            val button = target()
            var ms = 0L
            while (ms < 1200L) {
                button.point(button.x, button.y, ms)
                assertFalse(button.caught)
                ms += frame
            }
            button.advance(1200L)
            assertTrue(button.caught)
            button.lift()
            assertTrue(button.caught)
        }
    }

    @Test
    fun `resizing mid chase preserves momentum and the original hold deadline`() {
        val button = target()
        for (ms in 0L..800L step 16) button.point(button.x, button.y, ms)
        val progress = button.fraction
        val vx = button.vx
        val vy = button.vy
        button.resize(799f, 640f)
        assertEquals(2f / 3f, progress, 0.001f)
        assertEquals(progress, button.fraction, 0f)
        assertEquals(vx, button.vx, 0f)
        assertEquals(vy, button.vy, 0f)
        for (ms in 816L..1200L step 16) button.point(button.x, button.y, ms)
        assertTrue(button.caught)

        // The create action is still pending while the success animation is playing.
        button.resize(798f, 640f)
        button.resize(320f, 440f)
        button.lift()
        assertTrue(button.caught)
        assertFalse(button.moving)
        assertEquals(1f, button.fraction, 0f)
        assertTrue(button.x in 42f..278f && button.y in 42f..330f)
    }

    @Test
    fun `insets and density rebase the target and touch together but clipping can break contact`() {
        val button = target()
        button.point(button.x, button.y, 0)
        button.advance(48)
        val x = button.x
        val y = button.y
        val progress = button.fraction
        button.resize(600f, 500f, scale = 0.75f, dx = -40f, dy = -12f)
        assertEquals(x * 0.75f - 40f, button.x, 0.001f)
        assertEquals(y * 0.75f - 12f, button.y, 0.001f)
        assertEquals(progress, button.fraction, 0f)
        button.resize(0f, 0f)
        assertTrue(button.tracking)
        button.resize(180f, 300f)
        assertFalse(button.tracking)
        assertEquals(0f, button.fraction, 0f)
    }

    @Test
    fun `unlimited misses allow reacquiring without lifting but never carry progress`() {
        val button = target()
        for (i in 0L..150L) {
            val start = i * 150L
            button.point(button.x, button.y, start)
            button.advance(start + 48)
            assertTrue(button.tracking)
            button.point(1000f, 1000f, start + 60)
            assertFalse(button.tracking)
            assertEquals(0f, button.fraction, 0f)
        }
    }

    @Test
    fun `lifting or suspending cancels progress and motion eventually settles`() {
        val button = target()
        button.point(button.x, button.y, 0)
        button.advance(48)
        assertTrue(button.fraction > 0f)
        button.advance(2_000)
        assertFalse(button.caught)
        button.lift()
        assertEquals(0f, button.fraction, 0f)
        for (ms in 2016L..5000L step 16) button.advance(ms)
        assertFalse(button.moving)
    }

    @Test
    fun `empty bounds and invalid samples are safe`() {
        val button = AprilChaseMotion(0f, 0f, 0f, 0f, 0)
        button.launch(1f)
        button.point(Float.NaN, Float.POSITIVE_INFINITY, 1)
        button.advance(10)
        assertTrue(button.x.isFinite() && button.y.isFinite())
        assertFalse(button.tracking)
    }
}
