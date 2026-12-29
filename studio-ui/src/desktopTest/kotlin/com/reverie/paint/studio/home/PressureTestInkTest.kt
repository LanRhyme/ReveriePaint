// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.PressureCurveMath
import com.reverie.paint.model.PressureSmoothingMath
import com.reverie.paint.model.SpeedPressureSimulator
import kotlin.test.*

class PressureTestInkTest {
    @Test fun replayRespectsHardwareDetectionAtTheTimeOfEachSampleAndAfterRingWrap() {
        val ink = PressureTestInk(true, capacity = 4)
        val curve = PressureCurveSettings().points
        fun project(fingerOnly: Boolean) = ink.project(curve, PressureTestSettings(true, 1f, 0f, fingerOnly) {}, 1f)
        ink.add(Offset.Zero, 1f, true, 50L, isStylus = true)
        ink.add(Offset.Zero, .5f, true, 60L, isStylus = true)
        ink.add(Offset.Zero, 1f, true, 70L, isStylus = true)
        ink.add(Offset.Zero, 1f, true, 80L)
        project(true)
        assertEquals(listOf(.28f, .5f, 1f, .28f), List(4, ink::input))
        project(false)
        assertEquals(listOf(.28f, .14f, .28f, .28f), List(4, ink::input))
        ink.add(Offset.Zero, 1f, true, 90L, isStylus = true)
        project(true)
        assertEquals(listOf(.5f, 1f, .28f, 1f), List(4, ink::input))
        assertEquals(listOf(false, false, true, false), List(4, ink::simulated))
    }

    @Test fun simulationUsesScreenDpThenMapsAndSmoothsWithTheCanvasEventClock() {
        val ink = PressureTestInk(desktop = true)
        val curve = PressureCurveSettings().apply { select(1) }
        val test = PressureTestSettings(true, .85f, .6f) {}
        val speed = SpeedPressureSimulator()
        var expected = 0.0
        var x = 0f
        for (i in 0..60) {
            val time = 100L + i * 8L
            val dp = if (i < 30) 20.0 else 1.0
            x += dp.toFloat() * 2
            ink.add(Offset(x, 8f), 1f, i == 0, time)
            ink.project(curve.points, test, 2f)
            val influence = test.influence.toDouble()
            val raw = if (i == 0) speed.beginStroke(influence, time) else speed.onMove(dp, time, influence)
            val mapped = PressureCurveMath.map(curve.points, raw.toFloat(), { it.x }, { it.y }).toDouble()
            expected = if (i == 0) mapped else PressureSmoothingMath.step(expected, mapped, .6f, 8L)
            assertEquals(raw.toFloat(), ink.input(i))
            assertEquals(expected.toFloat(), ink.output(i))
        }
        assertTrue(ink.input(29) < ink.input(60))
        val last = ink.output(60)
        curve.select(2)
        ink.project(curve.points, test, 2f)
        assertTrue(ink.output(60) < last)
        ink.add(Offset.Zero, 1f, true, 980L)
        ink.project(curve.points, test, 2f)
        assertEquals(ink.output(0), ink.output(61))
    }

    @Test fun replayAfterWrapClearOrSwitchKeepsContactBoundariesAndRealPointerPressure() {
        val ink = PressureTestInk(desktop = true, capacity = 3)
        val direct = PressureTestSettings(false, 1f, .9f) {}
        val points = PressureCurveSettings().points
        ink.add(Offset.Unspecified, .7f, true, 2L)
        assertEquals(0, ink.size)
        ink.add(Offset.Zero, 1f, true, 10L)
        ink.add(Offset(1f, 1f), .8f, false, 18L)
        ink.add(Offset(2f, 1f), .3f, true, 21L)
        ink.add(Offset(5f, 1f), .9f, false, 25L)
        ink.project(points, direct, 1f)
        assertEquals(3, ink.size)
        assertTrue(ink.startsStroke(0))
        assertTrue(ink.startsStroke(1))
        assertFalse(ink.startsStroke(2))
        assertEquals(.3f, ink.output(1))
        assertTrue(ink.output(2) in .301f..0.899f)
        val simulated = PressureTestSettings(true, 1f, .9f) {}
        ink.project(points, simulated, 1f)
        assertEquals(.3f * .28f, ink.input(1), 1e-6f)
        ink.project(points, direct, 1f)
        assertEquals(.3f, ink.output(1))
        ink.clear()
        ink.add(Offset.Zero, .7f, true, 31L)
        ink.project(points, direct, 1f)
        assertEquals(1, ink.size)
        assertEquals(.7f, ink.output(0))
    }
}
