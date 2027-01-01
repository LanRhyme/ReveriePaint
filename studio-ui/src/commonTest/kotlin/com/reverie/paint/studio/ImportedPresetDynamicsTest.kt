// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import kotlin.test.*

class ImportedPresetDynamicsTest {
    @Test fun detachedOverridesReplaceActiveFactoryCurvesAndRetainTheCapabilityFilter() {
        val factory = """
            mask=0
            @Tip=auto
            @TipFade=1
            @StrokeAuto=1
            Size|1|pressure|1|0,0;0.35,0.1;1,1;
            Opacity|0|pressure|1|0,0;1,1;
            Flow|1|pressure|1|0,0;0.036,0.266;0.068,0.995;1,1;
        """.trimIndent()
        val tip = "sample.png"
        val points = mutableListOf(CurvePoint(0f, .35f), CurvePoint(1f, 1f))
        lateinit var builder: PresetDynamics.Overrides
        val imported = PresetDynamics.overrides {
            builder = this
            this[PresetField.Tip] = tip
            this[PresetField.StrokeAuto] = false
            this[PresetField.TipFade] = .4f
            this[PresetField.TipFlipX] = true
            option(DynamicOptionConfig("Size"))
            option(DynamicOptionConfig("Opacity", enabled = true, points = points))
            option(DynamicOptionConfig("Flow"))
        }
        points.clear()
        builder[PresetField.Tip] = "other.png"
        assertEquals(.35f, imported.options.getValue("Opacity").evaluate(0f))
        assertEquals(imported, PresetDynamics.restore(imported.encoded))
        val active = PresetDynamics.load(factory, imported, availableMaskTips = listOf(tip))
        assertEquals(tip, active[PresetField.Tip])
        assertEquals("0", active[PresetField.StrokeAuto])
        assertEquals("0.4", active[PresetField.TipFade])
        assertEquals(.02..2.5, active.spacingRange)
        assertNull(active[PresetField.TipFlipX])
        assertFalse(active.options.getValue("Size").enabled)
        assertFalse(active.options.getValue("Flow").enabled)
        assertTrue(active.options.getValue("Opacity").enabled)
        assertEquals(PresetDynamics.load(factory), active.reset())
        assertEquals("auto", PresetDynamics.load(factory, imported, availableMaskTips = emptySet())[PresetField.Tip])
    }

    @Test fun tiltAndRotationOverridesKeepTheirSensorIdsThroughRestore() {
        for (sensor in listOf(
            BrushSensor.TILT_ELEVATION, BrushSensor.TILT_DIRECTION, BrushSensor.TILT_X, BrushSensor.TILT_Y,
            BrushSensor.ROTATION,
        )) {
            val channel = if (sensor in StampAxisChannel.Rotation.tiltSensors) "Rotation" else "Size"
            val curve = DynamicOptionConfig(channel, true, sensor.id)
            val dynamics = PresetDynamics.overrides { option(curve) }
            assertEquals(curve, PresetDynamics.restore(dynamics.encoded).options[channel])
        }
    }

    @Test fun rejectedScalarAndCurveOverridesNeverBecomeSavedFields() {
        for ((key, value) in listOf(
            PresetField.Tip to "../tip.png", PresetField.Tip to "tip\n@StrokeAuto=1.png",
            PresetField.TipFade to "0.5\n",
            PresetField.StrokeAuto to "1.0", PresetField.TipRatio to "0", PresetField.Composite to "copy",
        )) {
            assertFailsWith<IllegalArgumentException> { PresetDynamics.overrides { this[key] = value } }
        }
        assertFailsWith<IllegalArgumentException> {
            PresetDynamics.overrides { this[PresetField.TipFade] = Float.NaN }
        }
        val size = DynamicOptionConfig("Size", enabled = true)
        for (bad in listOf(
            size.copy(strength = 1.1f), size.copy(sensorId = "unknown-axis"),
            size.copy(points = listOf(CurvePoint(0f, 0f), CurvePoint(0f, 1f))),
            size.copy(optionKey = "Unsupported"), size.copy(points = emptyList()),
        )) {
            assertFailsWith<IllegalArgumentException> { PresetDynamics.overrides { option(bad) } }
        }
    }
}
