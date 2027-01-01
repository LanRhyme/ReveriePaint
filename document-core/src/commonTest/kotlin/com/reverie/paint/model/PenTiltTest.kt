// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class PenTiltTest {
    @Test fun signedAnglesShareOneValueWithoutCorruptingEachOther() {
        for (x in listOf(-90f, -60f, -3.78f, 0f, 7.123f, 60f, 90f)) {
            for (y in listOf(60f, 28.65f, 0f, -20.7f, -60f)) {
                for (angle in listOf(-179f, -44.5f, 0f, 29.23f, 180f, 315f, 360f)) {
                    val pen = PenTilt.of(x, y, angle)
                    assertEquals(x.coerceIn(-60f, 60f), pen.x, .00001f)
                    assertEquals(y, pen.y, .00001f)
                    assertEquals(BarrelRotationPolicy.normalizeDegrees(angle.toDouble()).toFloat(), pen.rotation, .001f)
                    assertEquals(x != 0f || y != 0f, pen.hasTilt)
                }
            }
        }
        assertEquals(PenTilt.Upright, PenTilt.of(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY))
        val rotated = PenTilt.of(0f, 0f, 90f)
        assertFalse(rotated.hasTilt)
        assertEquals(PenTilt.Upright.direction(), rotated.direction())
        assertEquals(PenTilt.Upright.elevation(), rotated.elevation())
        assertEquals(90f, rotated.rotation)
    }

    @Test fun quickShapeKeepsTheShortArcAcrossHalfTurnsEvenWithUniformPressure() {
        val original = QuickShapeStrokeCapture()
        original.append(0f, 0f, .1f, 12f, 0f, 170f)
        original.append(40f, 0f, .9f, -12f, 0f, -170f)
        val points = listOf(Point2D(0f, 0f), Point2D(40f, 0f))
        val line = QuickShapeResult(QuickShapeType.LINE, points, Point2D(20f, 0f))
        for (variable in listOf(true, false)) {
            val replay = QuickShapeReplay.samples(original.snapshot(), line, variable, line)
            assertEquals(170f, replay[5])
            val center = (0 until replay.size / 6).first { replay[it * 6] == 20f } * 6
            assertEquals(180f, replay[center + 5])
            assertEquals(0f, replay[center + 3])
            assertEquals(-170f, replay.last())
        }
        val invalid = QuickShapeStrokeCapture()
        invalid.append(0f, 0f, .5f, 0f, 0f, Float.NaN)
        assertEquals(0f, invalid.snapshot().last())
    }
}
