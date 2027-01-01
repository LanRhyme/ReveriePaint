// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import kotlin.test.*

class StudioStampTiltTest {
    private val tip = StampPreset(12f, .6f, .8f, .2f, .5f, .75f)

    @Test fun channelsKeepIndependentPressureAndTiltWhileDisabled() {
        var preset = tip.withPressureCurve(
            StampChannel.Size,
            DynamicOptionConfig("Size", true, points = listOf(CurvePoint(0f, 1f), CurvePoint(1f, 0f))),
        )
        for (channel in StampAxisChannel.entries) {
            val initial = preset.tiltOption(channel)
            assertFalse(initial.enabled)
            val angular = channel == StampAxisChannel.Rotation
            val sensor = if (angular) BrushSensor.TILT_DIRECTION else BrushSensor.TILT_ELEVATION
            assertEquals(sensor.id, initial.sensorId)
            val points = listOf(CurvePoint(.1f, .75f), CurvePoint(.95f, .4f))
            val edited = initial.copy(enabled = true, points = points, sensorId = channel.tiltSensors.last().id)
            preset = preset.withTiltCurve(channel, edited)
            assertTrue(preset.valid)
            val disabled = preset.withTiltCurve(channel, edited.copy(enabled = false))
            assertEquals(points, disabled.tiltOption(channel).points)
            assertFalse(disabled.tiltOption(channel).enabled)
            assertFalse(channel in disabled.withTiltCurve(channel, initial).tilt)
        }
        assertEquals(StampAxisChannel.entries.size, preset.tilt.size)
        val unpressured = preset.copy(input = preset.input.copy(pressureEnabled = false)).forStroke()
        assertTrue(unpressured.curves.isEmpty())
        assertEquals(preset.tilt, unpressured.tilt)
        assertTrue(unpressured.valid)
    }

    @Test fun unsupportedOrMalformedSensorsCannotReplaceAnExistingTiltCurve() {
        val channel = StampAxisChannel.Flow
        val option = tip.tiltOption(channel).copy(enabled = true)
        val preset = tip.withTiltCurve(channel, option)
        for (invalid in listOf(
            option.copy(optionKey = "Opacity"),
            option.copy(sensorId = BrushSensor.TILT_DIRECTION.id),
            option.copy(sensorId = BrushSensor.PRESSURE.id),
            option.copy(points = option.points.reversed()),
            option.copy(points = List(65) { CurvePoint(it / 64f, .7f) }),
            option.copy(strength = .5f),
        )) {
            assertFalse(tip.copy(tilt = mapOf(channel to invalid)).valid)
            assertSame(preset, preset.withTiltCurve(channel, invalid))
        }
        val turn = StampAxisChannel.Rotation
        val rotated = tip.tiltOption(turn).copy(enabled = true, strength = .5f)
        assertEquals(rotated, tip.withTiltCurve(turn, rotated).tiltOption(turn))
        assertFalse(tip.copy(tilt = mapOf(turn to rotated.copy(strength = Float.NaN))).valid)
        assertFalse(tip.copy(tilt = mapOf(turn to rotated.copy(sensorId = BrushSensor.TILT_X.id))).valid)
    }
}
