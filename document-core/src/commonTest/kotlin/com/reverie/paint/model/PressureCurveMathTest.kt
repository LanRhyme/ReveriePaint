// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PressureCurveMathTest {
    private fun map(index: Int, value: Float): Float {
        val points = PressureCurveMath.preset(index) { x, y -> x to y }
        return PressureCurveMath.map(points, value, { it.first }, { it.second })
    }

    @Test
    fun globalPresetsMatchTheAndroidControlPointsAndEndpointResponse() {
        assertEquals(.65f, map(1, .30f))
        assertEquals(.35f, map(2, .70f))
        assertEquals(.15f, map(3, .35f))
        assertEquals(.85f, map(3, .65f))
        for (index in 0..3) {
            assertEquals(0f, map(index, -.01f))
            assertEquals(1f, map(index, 2f))
            assertEquals(1f, map(index, Float.NaN))
            for (sample in 0..100) {
                val value = sample / 100f
                if (index == 0) assertEquals(value, map(index, value))
                assertTrue(map(index, value) in 0f..1f)
            }
        }
    }

    @Test
    fun calibratedLinearEndpointsAndShortListsAreSafe() {
        val points = listOf(0f to .2f, 1f to .8f)
        assertEquals(.5f, PressureCurveMath.map(points, .5f, { it.first }, { it.second }))
        assertEquals(.7f, PressureCurveMath.map(points.take(1), .7f, { it.first }, { it.second }))
    }
}
