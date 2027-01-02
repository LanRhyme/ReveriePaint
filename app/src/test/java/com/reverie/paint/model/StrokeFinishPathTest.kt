// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeFinishPathTest {
    private val path = StrokeFinishPath().apply { begin(0f, 0f, .8, 2.0, 4.0, 6.0, 100) }

    private fun input(x: Float, y: Float, ms: Long, pressure: Double = .8) =
        path.record(x, y, pressure, 10.0, 20.0, -42.0, ms)

    private fun emit(x: Float, y: Float, ms: Long, taper: Boolean = false) =
        path.emit(x, y, .8, 3.0, 4.0, 7.0, ms, taper)

    private fun finish(follow: Boolean = false, pixel: Boolean = false, length: Float = 0f) {
        path.finish(follow, pixel, length, taper = if (length > 0f) 1.0 else 0.0)
    }

    @Test
    fun `unsmoothed up can carry a subpixel move with real sensors and time`() {
        input(25f, 1f, 110)
        assertTrue(emit(25f, 1f, 110))
        input(25.01f, 1.01f, 111, .79)
        finish()
        assertEquals(1, path.count)
        val end = path.points.single { it.time == 111L }
        assertEquals(25.01f, end.x, 0f)
        assertEquals(1.01f, end.y, 0f)
        assertEquals(.79, end.pressure, 1e-6)
        assertEquals(10.0, end.tiltX, 0.0)
        assertEquals(20.0, end.tiltY, 0.0)
        assertEquals(-42.0, end.rotation, 0.0)
        assertEquals(25f, path.sent.x, 0f)
    }

    @Test
    fun `stationary up updates state at the original location`() {
        input(0f, 0f, 104, .43)
        finish(follow = true)
        assertEquals(1, path.count)
        assertEquals(0f, path.points[0].distance(path.sent), 0f)
        assertEquals(.43, path.points[0].pressure, 0.0)
        assertEquals(104L, path.points[0].time)
    }

    @Test
    fun `zero and invalid contact values retain the last good sample`() {
        input(1f, 0f, 104, .67)
        for (p in listOf(0.0, Double.NaN, -1.0, Double.POSITIVE_INFINITY)) {
            path.record(2f, 0f, p, Double.NaN, Double.NEGATIVE_INFINITY, Double.NaN, 109)
            assertEquals(.67, path.last.pressure, 0.0)
            assertEquals(10.0, path.last.tiltX, 0.0)
            assertEquals(20.0, path.last.tiltY, 0.0)
            assertEquals(-42.0, path.last.rotation, 0.0)
        }
    }

    @Test
    fun `invalid lift and implausible reset are rejected in screen space`() {
        val up = StrokeLift(505f, 400f, .5f, 0.0, 0.0, 0.0, 104)
        fun valid(lift: StrokeLift, scale: Float = 1f) = lift.validAfter(500f, 400f, 100, scale)
        assertTrue(valid(up))
        assertFalse(valid(up.copy(x = Float.POSITIVE_INFINITY)))
        assertFalse(valid(up.copy(y = Float.NaN)))
        assertFalse(valid(up.copy(x = 0f, y = 0f)))
        assertFalse(valid(up.copy(time = 99)))
        assertFalse(valid(up, Float.NaN))
        assertTrue(valid(up.copy(x = 800f), .2f))
        assertTrue(up.hasPressure)
        assertFalse(up.copy(pressure = 0f).hasPressure)
        assertFalse(up.copy(pressure = Float.NaN).hasPressure)
        assertFalse(up.copy(pressure = Float.POSITIVE_INFINITY).hasPressure)
    }

    @Test
    fun `finish follows the actual corner and distributes time by arc length`() {
        input(10f, 0f, 103)
        input(10f, 5f, 105)
        emit(5f, 0f, 105)
        input(10f, 15f, 125)
        finish(follow = true)
        assertEquals(3, path.count)
        assertEquals(listOf(0f, 5f, 15f), path.points.take(path.count).map { it.y })
        assertEquals(listOf(110L, 115L, 125L), path.points.take(path.count).map { it.time })
        assertTrue(path.points.take(path.count).all { it.x == 10f })
    }

    @Test
    fun `ambiguous old loop or disconnected anchor goes straight to verified up`() {
        input(90f, 0f, 101)
        input(90f, 90f, 105)
        input(0f, 90f, 109)
        input(1f, 2f, 115)
        finish(follow = true)
        assertEquals(1, path.count)
        emit(37f, 45f, 110)
        finish(follow = true)
        assertEquals(1, path.count)
        assertEquals(1f, path.points[0].x, 0f)
    }

    @Test
    fun `taper never extrapolates even for a repeated up`() {
        input(10f, 0f, 110)
        assertFalse(emit(10f, 0f, 110, true))
        input(20f, 0f, 120)
        assertTrue(emit(20f, 0f, 120, true))
        input(20f, 0f, 121)
        finish(length = 10f)
        assertEquals(1, path.count)
        assertEquals(10f, path.sent.x, 0f)
        assertEquals(20f, path.points[0].x, 0f)
        assertTrue(path.points[0].pressure in .2..0.5)
        assertEquals(121L, path.points[0].time)
    }

    @Test
    fun `large brush and tiny final gap cannot cause a width cliff`() {
        input(.001f, 0f, 100, .01)
        finish(length = 500f)
        assertTrue(path.points[0].pressure in .75..0.8)
        assertEquals(100L, path.points[0].time)
    }

    @Test
    fun `pixel mode retains only the last pixel center`() {
        input(.5f, .5f, 105)
        input(1.5f, .5f, 106)
        input(1.5f, 5.5f, 107)
        finish(follow = true, pixel = true)
        assertEquals(1, path.count)
        assertEquals(1.5f, path.points[0].x, 0f)
        assertEquals(5.5f, path.points[0].y, 0f)
    }

    @Test
    fun `stabilizer can suppress the tail even after a delayed move`() {
        input(4f, 0f, 110)
        path.finish(true, false, 0f, finishCurve = false)
        assertEquals(0, path.count)
    }

    @Test
    fun `ring wrap and time ties preserve ordering and finish at up`() {
        for (i in 1..300) input(i.toFloat(), 0f, 100 + i / 3L)
        emit(190f, 0f, 199)
        finish(follow = true, length = 40f)
        assertTrue(path.count in 2..17)
        val samples = path.points.take(path.count)
        assertTrue(samples.zipWithNext().all { (a, b) -> a.x < b.x && a.time <= b.time && a.pressure >= b.pressure })
        assertTrue(samples.all { it.time in 199L..200L })
        assertEquals(300f, samples.last().x, 0f)
        assertEquals(200L, samples.last().time)
    }

    @Test
    fun `new stroke forgets withheld point and old history`() {
        input(10f, 0f, 105)
        emit(10f, 0f, 105, true)
        path.begin(99f, 7f, .3, 0.0, 0.0, 0.0, 201)
        input(100f, 7f, 203)
        finish(follow = true)
        assertEquals(1, path.count)
        assertEquals(100f, path.points[0].x, 0f)
    }

    @Test
    fun `sparse move never spreads taper across the whole preceding segment`() {
        input(100f, 0f, 110)
        emit(100f, 0f, 110, true)
        input(340f, 0f, 134)
        finish(length = 30f)
        val samples = path.points.take(path.count)
        assertEquals(listOf(100f, 310f, 340f), samples.map { it.x })
        assertEquals(.8, samples[1].pressure, 1e-6)
        assertEquals(.24, samples[2].pressure, 1e-6)
        assertEquals(134L, samples.last().time)
    }

    @Test
    fun `taper boundary on a corner uses arc distance and keeps endpoint sensors`() {
        input(18f, 0f, 118)
        input(18f, 2f, 120)
        finish(follow = true, length = 5f)
        val samples = path.points.take(path.count)
        assertEquals(listOf(15f, 18f, 18f), samples.map { it.x })
        assertEquals(listOf(0f, 0f, 2f), samples.map { it.y })
        assertEquals(listOf(115L, 118L, 120L), samples.map { it.time })
        assertEquals(-42.0, samples.last().rotation, 0.0)
    }
}
