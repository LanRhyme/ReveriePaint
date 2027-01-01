// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.AbrColorDynamicsInfo
import com.reverie.paint.document.AbrDualBrushInfo
import com.reverie.paint.document.AbrPresetInfo
import com.reverie.paint.document.AbrTextureInfo
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.brushResources
import kotlin.test.*

class DesktopAbrSettingsTest {
    private val computed = AbrPresetInfo("Hard round", isComputed = true)
    private val sampled = AbrPresetInfo("Sample", tipUuid = "uuid")
    private val tip = "runtime.png"

    @Test fun angleAndSpacingAreInDegreesAndDiameterFractionsAndZeroTransferStaysZero() {
        val result = assertNotNull(abrSettings(computed.copy(
            diameter = 32.75, spacing = .65, angle = 270.0, roundness = .75, hardness = 0.0,
            toolFlow = 0.0, toolOpacity = 0.0, compositeOp = "difference", toolClass = "PbTl",
        )))
        assertFalse(result.approximate)
        val settings = result.settings
        val preset = settings.preset
        assertEquals(ABR_FACTORY_PRESET, settings.filename)
        assertEquals(32.75f, settings.size)
        assertEquals(0f, settings.opacity)
        assertEquals(0f, preset.flow)
        assertEquals(-90f, preset.angle)
        assertEquals(.65f, preset.spacing)
        val edits = preset.dynamics
        assertEquals("diff", edits.composite)
        assertEquals(emptyList(), edits.brushResources())
        assertContains(edits.encoded, "@StrokeAuto=0")
        assertContains(edits.encoded, "@TipFade=0.0")
        assertContains(edits.encoded, "@TipRatio=0.75")
        assertFalse("TipRotation" in edits.encoded)
        for (key in listOf("Size", "Opacity", "Flow")) assertFalse(edits.options.getValue(key).enabled)
        assertEquals(settings, DesktopBrushRecord.decode(settings.filename, DesktopBrushRecord.encode(settings)))
    }

    @Test fun sampledTipIsBoundByNameAndItsDiameterIsIndependentOfTheResource() {
        val result = assertNotNull(abrSettings(sampled.copy(
            diameter = 80.0, angle = -225.0, roundness = .4, toolOpacity = .2, toolFlow = .9,
            spacing = .01, pressureSize = true, minDiameterRatio = .72,
            pressureFlow = true, flowMin = .3, hardness = 0.0,
        ), tip))
        val settings = result.settings
        val preset = settings.preset
        assertTrue(result.approximate)
        assertEquals(80f, settings.size)
        assertEquals(135f, preset.angle)
        assertEquals(.04f, preset.spacing)
        assertEquals(.2f, settings.opacity)
        assertEquals(.9f, preset.flow)
        assertEquals(listOf("brushes/$tip"), preset.dynamics.brushResources())
        assertFalse("TipFade" in preset.dynamics.encoded)
        assertContains(preset.dynamics.encoded, "@TipRatio=0.4")
        assertNull(preset.dynamics.options["Ratio"])
        assertEquals(.72f, preset.dynamics.options.getValue("Size").evaluate(0f))
        assertEquals(.3f, preset.dynamics.options.getValue("Flow").evaluate(0f))
        assertFalse(preset.dynamics.options.getValue("Opacity").enabled)
        assertEquals(settings, DesktopBrushRecord.decode(settings.filename, DesktopBrushRecord.encode(settings)))
    }

    @Test fun compatibilityFloorsOnlyAffectEnabledChannelsAndDoNotAlterTheGlobalPressureCurve() {
        val imported = assertNotNull(abrSettings(computed.copy(
            spacing = .02, pressureFlow = true, flowMin = .35, pressureSize = true, minDiameterRatio = 1.0,
        )))
        assertTrue(imported.approximate)
        val brush = imported.settings.preset
        assertEquals(.06f, brush.spacing)
        assertNull(brush.pressure)
        val curves = brush.dynamics.options
        for ((key, floor) in mapOf("Size" to .95f, "Opacity" to .12f, "Flow" to .35f)) {
            val curve = curves.getValue(key)
            assertTrue(curve.enabled)
            assertEquals(BrushSensor.PRESSURE.id, curve.sensorId)
            assertEquals(floor, curve.evaluate(0f))
            assertEquals((1f + floor) / 2f, curve.evaluate(.5f), .00001f)
            assertEquals(1f, curve.evaluate(1f))
        }
        val air = assertNotNull(abrSettings(computed.copy(airbrush = true, pressureOpacity = true, opacityMin = .4)))
        assertEquals(.4f, air.settings.preset.dynamics.options.getValue("Opacity").evaluate(0f))
        assertTrue(air.settings.preset.dynamics.airbrushIntervalMs > 0)
        val unpressured = assertNotNull(abrSettings(computed.copy(spacing = 0.0)))
        assertFalse(unpressured.settings.preset.dynamics.options.getValue("Opacity").enabled)
    }

    @Test fun boundedDabsAndManualSpacingSurviveFactoryLoading() {
        val clipped = assertNotNull(abrSettings(computed.copy(
            diameter = 9999.0, roundness = .01, spacing = 5.0, angle = 900.0,
        )))
        assertTrue(clipped.approximate)
        assertEquals(1000f, clipped.settings.size)
        assertEquals(2.5f, clipped.settings.preset.spacing)
        assertEquals(-180f, clipped.settings.preset.angle)
        assertContains(clipped.settings.preset.dynamics.encoded, "@TipRatio=0.05")
        val lower = assertNotNull(abrSettings(computed.copy(diameter = 0.0, spacing = .025)))
        assertEquals(1f, lower.settings.size)
        assertEquals(.025f, lower.settings.preset.spacing)
        val original = """
            mask=0
            @Tip=auto
            @StrokeAuto=1
            Size|1|pressure|1|0,0;0.35,0.1;1,1;
            Flow|1|pressure|1|0,0;0.036,0.266;0.068,0.995;1,1;
        """.trimIndent()
        val loaded = PresetDynamics.load(original, lower.settings.preset.dynamics)
        assertEquals(.02..2.5, loaded.spacingRange)
        assertFalse(loaded.options.getValue("Size").enabled)
        assertFalse(loaded.options.getValue("Flow").enabled)
        assertEquals(loaded, PresetDynamics.load(original, PresetDynamics.restore(loaded.encoded)))
    }

    @Test fun directionRandomMirroringAndScatterAreIndependentOfStaticFlips() {
        val mapped = assertNotNull(abrSettings(sampled.copy(
            spacing = .2, scatterCount = 4, scatter = .8, scatterBothAxes = false, followDirection = true,
            pressureRoundness = true, minRoundness = .36, flipX = true, flipYJitter = true,
            pressureSize = true, sizeJitter = .8, minDiameterRatio = .75, angleJitter = .4,
        ), tip))
        assertTrue(mapped.approximate)
        val dynamics = mapped.settings.preset.dynamics
        assertEquals(.05f, mapped.settings.preset.spacing)
        assertEquals(BrushSensor.DRAWING_ANGLE.id, dynamics.options.getValue("Rotation").sensorId)
        assertEquals(BrushSensor.FUZZY.id, dynamics.options.getValue("Scatter").sensorId)
        assertEquals(.36f, dynamics.options.getValue("Ratio").evaluate(0f))
        assertContains(dynamics.encoded, "@TipScatter=0.8")
        assertContains(dynamics.encoded, "@StrokeAxisX=0")
        assertContains(dynamics.encoded, "@TipFlipY=1")
        assertFalse("TipFlipX" in dynamics.encoded)
        assertContains(dynamics.encoded, "@SizeJitter=0.25")
        assertContains(dynamics.encoded, "@TipJitter=0.4")
    }

    @Test fun pressureWinsOverUnrepresentableCombinedTransferAndRandomColorDoesNotTurnIntoConstantMixing() {
        val mapped = assertNotNull(abrSettings(computed.copy(
            flowJitter = .25, pressureOpacity = true, opacityMin = .1, opacityJitter = .4,
            colorDynamics = AbrColorDynamicsInfo(hueJitter = .15, secondaryMix = .6, fgBgControl = 0),
        )))
        assertTrue(mapped.approximate)
        val dynamics = mapped.settings.preset.dynamics
        assertEquals(BrushSensor.FUZZY.id, dynamics.options.getValue("Flow").sensorId)
        assertEquals(.75f, dynamics.options.getValue("Flow").evaluate(0f))
        assertEquals(BrushSensor.PRESSURE.id, dynamics.options.getValue("Opacity").sensorId)
        assertEquals(.1f, dynamics.options.getValue("Opacity").evaluate(0f))
        assertContains(dynamics.encoded, "@HueJitter=0.15")
        assertFalse("SecondaryMix" in dynamics.encoded)
        assertFalse("PressureMix" in dynamics.encoded)
    }

    @Test fun tiltIsAnEditablePrimarySensorAndCompetingDriversAreReported() {
        val info = computed.copy(
            tiltSize = true, tiltOpacity = true, tiltFlow = true, tiltAngle = true, tiltRoundness = true,
            angleControl = 3, minDiameterRatio = .15, opacityMin = .2, flowMin = .4, minRoundness = .65,
        )
        val mapped = assertNotNull(abrSettings(info))
        assertFalse(mapped.approximate)
        val dynamics = mapped.settings.preset.dynamics
        val curves = dynamics.options
        assertEquals(BrushSensor.TILT_DIRECTION.id, curves.getValue("Rotation").sensorId)
        for ((channel, floor) in mapOf("Size" to .15f, "Opacity" to .2f, "Flow" to .4f, "Ratio" to .65f)) {
            assertEquals(BrushSensor.TILT_ELEVATION.id, curves.getValue(channel).sensorId)
            assertEquals(floor, curves.getValue(channel).evaluate(0f))
        }
        assertEquals(curves, PresetDynamics.restore(dynamics.encoded).options)
        assertTrue(assertNotNull(abrSettings(info.copy(flowJitter = .35))).approximate)
        val pressure = assertNotNull(abrSettings(info.copy(pressureSize = true)))
        assertEquals(BrushSensor.PRESSURE.id, pressure.settings.preset.dynamics.options.getValue("Size").sensorId)
    }

    @Test fun unsupportedChannelsAreReportedAndCannotAccidentallyBecomePressureCurves() {
        for (info in listOf(
            computed.copy(texture = AbrTextureInfo()), computed.copy(dualBrush = AbrDualBrushInfo()),
            computed.copy(compositeApproximate = true),
            computed.copy(compositeOp = "unknown"), computed.copy(angleControl = 5),
        )) {
            val result = assertNotNull(abrSettings(info))
            assertTrue(result.approximate)
            assertFalse(result.settings.preset.dynamics.options.getValue("Size").enabled)
        }
        assertEquals("behind", abrSettings(computed.copy(compositeOp = "destination-atop"))?.settings?.preset
            ?.dynamics?.composite)
    }

    @Test fun malformedAndAmbiguousInputsCannotCreateAnUnrelatedFactoryBrush() {
        assertNull(abrSettings(sampled))
        assertNull(abrSettings(sampled, "../tip.png"))
        assertNull(abrSettings(sampled, "auto"))
        assertNull(abrSettings(computed, tip))
        for (tool in listOf("SmTl", "MixB", "unknown")) assertNull(abrSettings(computed.copy(toolClass = tool)))
        assertNull(abrSettings(computed.copy(spacing = Double.NaN)))
        assertNull(abrSettings(computed.copy(diameter = Double.POSITIVE_INFINITY)))
        assertNull(abrSettings(computed.copy(scatterCount = 0)))
        assertNull(abrSettings(computed.copy(opacityMin = 1.5)))
    }
}
