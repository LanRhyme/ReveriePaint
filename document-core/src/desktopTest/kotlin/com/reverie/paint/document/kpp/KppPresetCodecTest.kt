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
