// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrushCurveSplineTest {
    private fun curve(vararg points: Pair<Float, Float>) =
        DynamicOptionConfig("Size", true, points = points.map { CurvePoint(it.first, it.second) })

    @Test fun fourControlPointsUseBothAdjacentIntervalsWhenEliminatingTheInteriorSlopes() {
        val config = curve(0f to 0f, .25f to .5f, .75f to .9f, 1f to 1f)
        // Natural boundary conditions give the interior second derivatives -4.8 and 0.
        val expected = listOf(0f, .26875f, .5f, .665625f, .775f, .846875f, .9f, .95f, 1f)
        for ((index, value) in expected.withIndex()) assertEquals(value, config.evaluate(index / 8f), 1e-6f)
    }

    @Test fun irregularKnotsCanRiseAndFallAndTheReflectedCurveRemainsSymmetric() {
        val config = curve(0f to .2f, .125f to .866f, .55f to .75f, .96f to .32f, 1f to .1f)
        val mirrored = config.copy(points = config.points.map { CurvePoint(1f - it.x, it.y) })
        for (i in 0..1024) {
            val x = i / 1024f
            val sample = config.evaluate(x)
            assertEquals(sample, mirrored.evaluate(1f - x), 2e-6f)
            assertTrue(sample in 0f..1f)
        }
        assertEquals(.7999145f, config.evaluate(.5f), 1e-6f)
    }

    @Test fun endpointsLinearSegmentsAndRepeatedEditsAreWellDefined() {
        assertEquals(.75f, curve().evaluate(.75f))
        assertEquals(.6f, curve(.5f to .6f).evaluate(0f))
        val config = curve(.75f to .1f, .25f to .5f, .25f to .9f)
        assertEquals(.9f, config.evaluate(-1f))
        assertEquals(.5f, config.evaluate(.5f), 1e-6f)
        assertEquals(.1f, config.evaluate(1f))
        assertEquals(0f, config.evaluate(Float.NaN))
    }
}
