// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import kotlin.test.*

class StudioStampCurvesTest {
    private val base = StampPreset(40f, 1f, 1f, .25f, 1f, .5f)
    private val points = listOf(CurvePoint(.1f, 1f), CurvePoint(.4f, .2f), CurvePoint(.8f, .75f))
    private val size = DynamicOptionConfig("Size", enabled = true, points = points)

    @Test fun hatchPressureAndRandomCrossAreIndependentAndDoNotLeakIntoOtherEngines() {
        val settings = StampHatching(style = HatchStyle.Moire, randomCross = true, crossScale = .65f)
        val hatch = base.copy(hatching = settings)
        val sketch = base.copy(sketch = StampSketch())
        for (channel in StampChannel.entries.filter { it.family == StampChannel.Family.Hatching }) {
            val option = DynamicOptionConfig(channel.name, true, points = points)
            assertEquals(sketch, sketch.withPressureCurve(channel, option))
            assertEquals(base, base.withPressureCurve(channel, option))
            val edited = hatch.withPressureCurve(channel, option)
            assertEquals(option, edited.curves[channel])
            assertTrue(edited.valid)
            assertFalse(edited.copy(hatching = null).valid)
            val noInput = edited.copy(input = edited.input.copy(pressureEnabled = false))
            assertTrue(noInput.forStroke().curves.isEmpty())
            assertEquals(settings, noInput.forStroke().hatching)
            assertEquals(option, noInput.curves[channel])
        }
        val scatter = DynamicOptionConfig(StampChannel.Scatter.name, true, points = points)
        assertEquals(hatch, hatch.withPressureCurve(StampChannel.Scatter, scatter))
        assertEquals(sketch, sketch.withPressureCurve(StampChannel.Scatter, scatter))
    }

    @Test fun wetChannelsKeepTheirWholeRampAndRequireAColorSmudgeBrush() {
        val wet = base.copy(smudge = StampSmudge())
        for (channel in StampChannel.entries.filter { it.family == StampChannel.Family.Smudge }) {
            val active = wet.pressureOption(channel).copy(enabled = true)
            assertEquals(base, base.withPressureCurve(channel, active))
            val next = wet.withPressureCurve(channel, active)
            assertTrue(next.valid)
            assertEquals(active, next.curves[channel])
            assertEquals(wet, next.withPressureCurve(channel, active.copy(enabled = false)))
            assertEquals(.25f, next.withPressureMinimum(channel, .25f).pressureMinimum(channel))
            assertFalse(next.copy(smudge = null).valid)
            assertFalse(next.copy(surface = RasterSurface(masking = true)).valid)
        }
        for (bad in listOf(
            StampSmudge(mode = 2), StampSmudge(length = Float.NaN), StampSmudge(radius = 3.01f),
            StampSmudge(colorRate = -.1f),
        )) assertFalse(wet.copy(smudge = bad).valid)
    }

    @Test fun curveBrushSharesLineWidthWithSketchAndKeepsItsOwnOpacity() {
        val brush = base.copy(curveBrush = StampCurveBrush())
        val sketch = base.copy(sketch = StampSketch())
        for (channel in listOf(StampChannel.LineWidth, StampChannel.CurvesOpacity)) {
            val option = DynamicOptionConfig(channel.name, true, points = points)
            val changed = brush.withPressureCurve(channel, option)
            assertTrue(changed.valid)
            assertEquals(option, changed.curves[channel])
            assertEquals(base, base.withPressureCurve(channel, option))
            assertEquals(channel == StampChannel.LineWidth, channel.appliesTo(sketch))
            val disabled = changed.copy(input = changed.input.copy(pressureEnabled = false))
            assertTrue(disabled.forStroke().curves.isEmpty())
            assertEquals(brush.curveBrush, disabled.forStroke().curveBrush)
        }
        for (channel in listOf(StampChannel.Density, StampChannel.OffsetScale, StampChannel.Scatter)) {
            assertFalse(channel.appliesTo(brush))
            assertEquals(brush, brush.withPressureMinimum(channel, .25f))
        }
    }

    @Test fun sketchCurvesChangeOnlyTheirOwnPropertiesAndFollowThePressureSwitch() {
        val brush = base.copy(sketch = StampSketch())
        for (channel in listOf(StampChannel.LineWidth, StampChannel.Density, StampChannel.OffsetScale)) {
            val edited = brush.withPressureMinimum(channel, .35f)
            assertEquals(.35f, edited.pressureMinimum(channel))
            assertEquals(.35f, edited.pressureOption(channel).points.first().y)
            assertTrue(edited.valid)
            assertFalse(edited.copy(sketch = null).valid)
            assertEquals(base, base.withPressureMinimum(channel, .35f))
            val disabled = edited.copy(input = edited.input.copy(pressureEnabled = false))
            assertTrue(disabled.forStroke().curves.isEmpty())
            assertEquals(edited.sketch, disabled.forStroke().sketch)
        }
    }

    @Test fun straightSlopesNeedNoExtraSettingsAndRemainEditable() {
        for (channel in StampChannel.entries) {
            val simple = base.pressureOption(channel)
            assertEquals(base, base.withPressureCurve(channel, simple))
            assertEquals(1f, simple.strength)
            assertTrue(base.withPressureCurve(channel, simple.copy(enabled = true)).curves.isEmpty())
        }
        assertEquals(.625f, base.sizeResponse(.5f))
        assertEquals(base.copy(sizeMinimum = 1f), base.withPressureMinimum(StampChannel.Size, 1f))
    }

    @Test fun descendingCurvesUseTheirOwnEndpointsAndRetainTheInteriorWhileDisabled() {
        val preset = base.withPressureCurve(StampChannel.Size, size)
        assertTrue(preset.valid)
        assertEquals(1f, preset.sizeMinimum)
        assertEquals(1f, preset.sizeResponse(.05f))
        assertEquals(.2f, preset.sizeResponse(.4f))
        assertEquals(.75f, preset.sizeResponse(.95f))
        val inactive = preset.withPressureCurve(StampChannel.Size, size.copy(enabled = false))
        assertTrue(inactive.valid)
        assertEquals(1f, inactive.sizeResponse(.4f))
        assertEquals(points, inactive.pressureOption(StampChannel.Size).points)
        val edited = inactive.withPressureMinimum(StampChannel.Size, .375f)
        assertTrue(edited.valid)
        assertEquals(.375f, edited.sizeResponse(0f))
        assertEquals(.2f, edited.sizeResponse(.4f))
        assertEquals(.75f, edited.sizeResponse(1f))
        assertEquals(points.drop(1), edited.pressureOption(StampChannel.Size).points.drop(1))
        assertEquals(.1f, edited.pressureOption(StampChannel.Size).points.first().x)
        assertEquals(.5f, edited.flowMinimum)
        assertFalse(edited.withPressureMinimum(StampChannel.Size, 1f).pressureOption(StampChannel.Size).enabled)
    }

    @Test fun scatterSwitchPreservesItsOwnCurveWithoutTouchingOtherOptions() {
        val scatter = size.copy(optionKey = "Scatter")
        val preset = base.withPressureCurve(StampChannel.Size, size)
            .withPressureCurve(StampChannel.Scatter, scatter)
        assertTrue(preset.valid)
        assertTrue(preset.variation.scatterPressure)
        val off = preset.withPressureCurve(StampChannel.Scatter, scatter.copy(enabled = false))
        assertTrue(off.valid)
        assertFalse(off.variation.scatterPressure)
        assertEquals(preset, off.withPressureCurve(StampChannel.Scatter, scatter))
        assertEquals(size, off.pressureOption(StampChannel.Size))
    }

    @Test fun malformedOptionsAndMismatchedFloorsDoNotEnterTheLibrary() {
        val edited = base.withPressureCurve(StampChannel.Size, size)
        assertFalse(edited.copy(sizeMinimum = 0f).valid)
        for (invalid in listOf(
            size.copy(sensorId = BrushSensor.FUZZY.id),
            size.copy(strength = .5f),
            size.copy(optionKey = "Flow"),
            size.copy(points = emptyList()),
            size.copy(points = points.take(1)),
            size.copy(points = points + points.last()),
            size.copy(points = points.reversed()),
            size.copy(points = List(65) { CurvePoint(it / 64f, .5f) }),
        )) {
            assertEquals(base, base.withPressureCurve(StampChannel.Size, invalid))
            assertFalse(edited.copy(curves = mapOf(StampChannel.Size to invalid)).valid)
        }
    }
}
