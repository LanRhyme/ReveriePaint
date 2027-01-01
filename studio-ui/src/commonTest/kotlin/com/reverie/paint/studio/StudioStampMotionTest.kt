// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampAxisChannel as Axis
import kotlin.test.*

class StudioStampMotionTest {
    private val basic = StampPreset(12f, .8f, .9f, 1f, 0f, 1f)

    private fun drive(axis: Axis, sensor: BrushSensor) =
        StampMotionCurve(axis, DynamicOptionConfig(axis.name, true, sensor.id))

    @Test fun sensorsShareAPropertyWithoutReplacingPressureOrEachOther() {
        val size = Axis.Size
        val start = basic.withTiltCurve(size, basic.tiltOption(size).copy(enabled = true))
        val fade = drive(size, BrushSensor.FADE)
        val distance = drive(size, BrushSensor.DISTANCE)
        val time = drive(size, BrushSensor.TIME)
        val speed = drive(size, BrushSensor.SPEED)
        assertEquals(1000, fade.span)
        assertEquals(30, distance.span)
        assertEquals(30, time.span)
        val one = start.withMotionCurve(distance).withMotionCurve(fade)
        assertFalse(one.needsClock)
        assertTrue(one.valid)
        assertEquals(start.tilt, one.tilt)
        val all = one.withMotionCurve(time).withMotionCurve(speed)
        assertEquals(listOf(speed, fade, distance, time), all.motion)
        assertTrue(all.valid && all.needsClock)
        val saved = time.copy(span = 2000, periodic = true, option = time.option.copy(enabled = false))
        val disabled = all.withMotionCurve(saved).withMotionCurve(basic.motionCurve(size, BrushSensor.SPEED))
        assertFalse(disabled.needsClock)
        assertEquals(saved, disabled.motionCurve(size, BrushSensor.TIME))
        assertEquals(one, disabled.withMotionCurve(basic.motionCurve(size, BrushSensor.TIME)))
    }

    @Test fun rotationHasOneSharedStrengthAcrossMotionAndTilt() {
        val rotation = Axis.Rotation
        val down = basic.tiltOption(rotation).copy(enabled = true, strength = .35f)
        val spin = drive(rotation, BrushSensor.FUZZY_STROKE)
        val both = basic.withMotionCurve(spin).withTiltCurve(rotation, down)
        assertEquals(.35f, both.motion.single().option.strength)
        val modified = both.withMotionCurve(spin)
        assertEquals(1f, modified.tiltOption(rotation).strength)
        assertTrue(modified.valid)
        assertFalse(modified.copy(tilt = both.tilt).valid)
        assertEquals(1f, both.withMotionCurve(drive(Axis.Flow, BrushSensor.TIME)).motion.first().option.strength)
    }

    @Test fun inconsistentSpansDuplicateAxesAndUnexpectedCurvesAreRejected() {
        val time = drive(Axis.Opacity, BrushSensor.TIME)
        val speed = drive(Axis.Opacity, BrushSensor.SPEED)
        val bad = listOf(
            speed.copy(periodic = true), speed.copy(span = 2), time.copy(span = 0),
            time.copy(span = StampMotionCurve.MAX_SPAN + 1), time.copy(channel = Axis.Size),
            time.copy(option = time.option.copy(sensorId = "unsupported")),
            time.copy(option = time.option.copy(points = List(3) { CurvePoint(.1f, .1f) })),
            time.copy(option = time.option.copy(strength = .75f)),
        )
        bad.forEach {
            assertFalse(basic.copy(motion = listOf(it)).valid)
            assertSame(basic, basic.withMotionCurve(it))
        }
        assertFalse(basic.copy(motion = listOf(speed, speed)).valid)
        assertFalse(basic.copy(motion = listOf(time, speed)).valid)
        assertTrue(basic.withMotionCurve(time.copy(span = StampMotionCurve.MAX_SPAN, periodic = true)).valid)
    }
}
