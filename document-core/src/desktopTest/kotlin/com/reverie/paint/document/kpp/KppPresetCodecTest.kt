// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.kpp

import com.reverie.paint.model.brushTextureModeCode
import com.reverie.paint.model.brushTextureModeName
import com.reverie.paint.model.brushTextureModes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KppPresetCodecTest {
    private val xml = KppXml.setMainBrushDef(
        """<Preset name="Nib" paintopid="paintbrush"></Preset>""",
        KppXml.autoBrushDef(64.0, .25, Math.PI / 4, .7, ratio = .5),
    )

    @Test fun presetControlsDoNotShareAResourceResolverAcrossLibraries() {
        val left = KppPresetCodec(tipDimensions = { 20 to 40 })
        val right = KppPresetCodec(tipDimensions = { 128 to 32 })
        val standalone = KppPresetCodec()
        val params = left.readParams(xml)
        assertEquals(64.0, params.size)
        assertEquals(45.0, params.angle, 1e-6)
        assertEquals(.5, params.ratio)
        assertEquals(.25, params.spacing)
        for ((codec, width) in listOf(left to "20", right to "128", standalone to null)) {
            val changed = codec.writeTipAsset(xml, "印.png", params)
            assertEquals(width, KppXml.brushAttr(changed, "width"))
            assertEquals("印.png", codec.readParams(changed).tipAsset)
            if (width != null) assertEquals(params.size, codec.readSize(changed))
        }
        assertEquals(ControlId.entries.toSet(), standalone.specs.map { it.id }.toSet())
    }

    @Test fun uncheckedSmudgeLengthDragsAtFullStrengthWhileAnExplicitZeroStaysOff() {
        val codec = KppPresetCodec()
        val wet = xml.replace("paintbrush", "colorsmudge")
        val original = KppXml.set(wet, "SmudgeRateValue", "0.3")
        val unchecked = KppXml.set(original, "PressureSmudgeRate", "false")
        val enabled = KppXml.set(original, "PressureSmudgeRate", "true")
        assertEquals(1.0, codec.readParams(unchecked).smudgeLength)
        assertEquals(.3, codec.readParams(enabled).smudgeLength)
        val zero = codec.applyToXml(unchecked, mapOf(ControlId.SMUDGE_LENGTH to 0.0), codec.readParams(unchecked))
        assertTrue(KppSensors.isChecked(zero, "SmudgeRate"))
        assertEquals(0.0, codec.readParams(zero).smudgeLength)
        assertEquals(BrushParams().smudgeLength, codec.readParams(xml).smudgeLength)
    }

    @Test fun curveBrushReadsItsPathWidthBeforeStaleTipAndPaintOpSizes() {
        val codec = KppPresetCodec()
        val bare = """<Preset paintopid="curvebrush"></Preset>"""
        val fallback = KppXml.set(bare, "paintopSize", "23")
        assertEquals(23.0, codec.readSize(fallback))
        for (xml in listOf(
            bare, fallback, this.xml.replace("paintbrush", "curvebrush"),
            fallback.replace("curvebrush", "curve"), this.xml.replace("paintbrush", " CURVE "),
            KppXml.set("""<Preset></Preset>""", "paintop", "curve"),
        )) {
            val path = KppXml.set(xml, "Curve/lineWidth", "4")
            assertEquals(4.0, codec.readSize(path))
            assertEquals(4.0, codec.readPaintOpSize(path))
            assertEquals(4.0, codec.readParams(path).size)
        }
        val sketch = KppXml.set(fallback.replace("curvebrush", "sketchbrush"), "Curve/lineWidth", "4")
        assertEquals(23.0, codec.readSize(sketch))
    }

    @Test fun roundMarkersReadTheirOwnGeometryWithoutGivingOtherEnginesABrushDefinition() {
        val codec = KppPresetCodec()
        for (marker in listOf(
            """<Preset paintopid="roundmarker"></Preset>""",
            """<Preset><param name="paintop">roundmarker</param></Preset>""",
        )) {
            val legacy = KppXml.set(marker, "paintopSize", "25")
            val root = KppXml.set(legacy, "diameter", "750")
            val original = KppXml.set(root, "spacing", "0.15")
            val params = codec.readParams(original)
            assertEquals("roundmarker", params.paintOpId)
            assertEquals(750.0, params.size)
            assertEquals(750.0, codec.readPaintOpSize(original))
            assertEquals(25.0, codec.readSize(legacy))
            assertFalse(params.useAutoSpacing)
            assertEquals(.15, params.spacing)
            val auto = codec.applyToXml(original, mapOf(ControlId.USE_AUTO_SPACING to true), params)
            assertNull(KppXml.mainBrushDef(auto))
            assertTrue(codec.readParams(auto).useAutoSpacing)
            assertEquals(.15, KppXml.getDouble(auto, "autoSpacingCoeff"))
            val other = original.replace("roundmarker", "spraybrush")
            assertEquals(25.0, codec.readSize(other))
            assertNull(codec.readSpacing(other))
            assertFalse(codec.spec(ControlId.SPACING).applicable(PresetContext.of(other)))
        }
    }

    @Test fun changingSpacingAndItsModeInTheSameEditKeepsTheInactiveValue() {
        val codec = KppPresetCodec()
        val marker = """<Preset paintopid="roundmarker"><param name="spacing">0.25</param></Preset>"""
        for (source in listOf(xml, marker)) {
            var current = source
            for ((auto, value) in listOf(true to .7, false to .32)) {
                val edits = mapOf(ControlId.SPACING to value, ControlId.USE_AUTO_SPACING to auto)
                val after = codec.applyToParams(codec.readParams(current), edits)
                current = codec.applyToXml(current, edits, after)
                val params = codec.readParams(current)
                assertEquals(auto, params.useAutoSpacing)
                assertEquals(value, params.spacing)
                val restored = codec.applyToXml(current, mapOf(ControlId.USE_AUTO_SPACING to !auto), params)
                assertEquals(if (auto) .25 else .7, codec.readSpacing(restored))
            }
        }
    }

    @Test fun readSizeCurveAndJitterIndependentlyFromTheSameSensorList() {
        val codec = KppPresetCodec()
        val sensor = KppSensors.addSensor(KppSensors.single("pressure", "0,0.2;1,1;"), "fuzzy", "0,0.6;1,1;")
        val constant = KppSensors.writeSensor(KppSensors.writeStrength(xml, "Size", 1.0, true), "Size", sensor)
        val quiet = codec.readParams(constant)
        assertEquals(0.0, quiet.jitterSize)
        assertFalse(CurveValue.parse(quiet.dynamicOptions["Size"])?.enabled == true)
        val enabled = KppXml.set(constant, "SizeUseCurve", "true")
        val preset = KppXml.set(enabled, "SizeUseSameCurve", "false")
        val params = codec.readParams(preset)
        assertEquals(.4, params.jitterSize, 1e-6)
        val curve = CurveValue.parse(params.dynamicOptions["Size"])
        assertEquals("pressure", curve?.sensorId)
        assertEquals("0,0.2;1,1;", curve?.curve)
    }

    @Test fun rebindingAPatternClearsEmbeddedPixelsAndPreservesLegacyModes() {
        val codec = KppPresetCodec()
        val old = KppXml.set(xml, "Texture/Pattern/Pattern", "pixels")
        val changed = codec.writeTexturePattern(old, "Paper.png", "1234")
        assertNull(KppXml.get(changed, "Texture/Pattern/Pattern"))
        for ((key, value) in codec.patternRefKeys("Paper.png", "1234")) assertEquals(value, KppXml.get(changed, key))
        val seen = mutableMapOf<String, Int>()
        for ((code, name) in brushTextureModes.withIndex()) {
            assertEquals(code, brushTextureModeCode(name))
            assertEquals(name, brushTextureModeName(code))
        }
        assertEquals(10, brushTextureModeCode(" HARD_LIGHT ") { name, code -> seen[name] = code })
        assertEquals(mapOf("hard_light" to 10), seen)
        assertTrue(codec.same(ControlId.TEXTURE_MODE, "hard_light", 10))
    }
}
