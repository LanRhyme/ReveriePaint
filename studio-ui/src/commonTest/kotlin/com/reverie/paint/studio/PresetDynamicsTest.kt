// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresetDynamicsTest {
    private val base = "mask=0\nSize|1|pressure|1|0,0;1,1;\nh|0|fuzzy|0.5|0,1;1,0;"

    @Test
    fun strokeBackgroundAlsoFeedsGradientTipsTexturesAndPaintopsWithoutColorSource() {
        for (fields in listOf(
            "@ColorSource=plain\n@TipApplication=3",
            "@Engine=colorsmudge\n@ColorSource=plain\n@Texture=1\n@TextureMode=3",
            "@ColorSource=plain\n@Airbrush=1\n@SecondaryMix=1",
            "@Composite=normal\n@Eraser=0",
        )) {
            val preset = PresetDynamics.load("mask=-1\n$fields")
            assertEquals("mask=-1\n@MixColor=255", preset.encodedForStroke(0xff0000ff.toInt()), fields)
            assertEquals("", preset.encodedForStroke(-1), fields)
            assertEquals("", preset.encoded, fields)
        }
        val disabled = PresetDynamics.load("mask=-1\n@ColorSource=plain\n@Texture=0\n@TextureMode=3")
        assertEquals("", disabled.encodedForStroke(255))
    }

    @Test
    fun strokeAndColorEditsRoundTripAndResetIndependentlyFromCurvesAndTheCanvasColor() {
        val native = "$base\n@Engine=paintbrush\n@StrokeAuto=0\n@StrokeAxisX=1\n@SizeJitter=0\n@TipScatter=0" +
            "\n@ColorSource=plain\n@SecondaryMix=0\n@PressureMix=0\n@HueJitter=0"
        val original = PresetDynamics.load(native)
        assertEquals(.02..2.5, original.spacingRange)
        val stroke = original.withField(PresetField.StrokeAuto, "1").withField(PresetField.StrokeAxisX, "0")
            .withField(PresetField.SizeJitter, "0.3").withField(PresetField.TipScatter, "0.4")
        assertEquals(.05..3.0, stroke.spacingRange)
        assertEquals(original.options, stroke.options)
        assertEquals(stroke, stroke.withField(PresetField.StrokeAxisX, "2").withField(PresetField.SizeJitter, "NaN"))
        val color = stroke.withField(PresetField.ColorSource, "gradient").withField(PresetField.SecondaryMix, "0.5")
            .withField(PresetField.PressureMix, "1").withField(PresetField.HueJitter, "0.75")
        assertTrue(color.hasEdits(StudioTab.STROKE))
        assertTrue(color.hasEdits(StudioTab.COLOR))
        assertFalse(color.hasEdits(StudioTab.TIP))
        assertFalse("@Engine=" in color.encoded)
        assertTrue(color.encodedForStroke(0xff0000ff.toInt()).endsWith("\n@MixColor=255"))
        assertFalse("@MixColor=" in color.encoded)
        assertEquals(color, PresetDynamics.load(native, PresetDynamics.restore(color.encoded)))
        assertEquals(color, color.withField(PresetField.ColorSource, "invalid"))
        assertEquals(stroke, color.resetTab(StudioTab.COLOR))
        assertEquals(original, stroke.resetTab(StudioTab.STROKE))
        assertEquals("", original.encodedForStroke(255))
        assertEquals("", PresetDynamics.restore("mask=-1\n@MixColor=255").encoded)
    }

    @Test
    fun editingJitterKeepsTheActiveCurveAndScalarConsistentAndPreservesAuthoredSensors() {
        val native = "mask=-1\n@HueJitter=0\n@SatJitter=0.4\nh|0|pressure|0|0,0;1,1;\ns|1|pressure|1|0,0.2;1,1;"
        val original = PresetDynamics.load(native)
        val edited = original.editColorStrength("h", .6).editColorStrength("s", .3)
        val random = edited.options.getValue("h")
        assertTrue(random.enabled)
        assertEquals(1f, random.strength)
        assertEquals("fuzzy", random.sensorId)
        assertEquals(original.options["s"], edited.options["s"])
        assertEquals("0.3", edited[PresetField.SatJitter])
        assertEquals(edited, edited.editColorStrength("h", Double.NaN))
        val disabled = edited.editCurve(random.copy(enabled = false))
        assertEquals("0", disabled[PresetField.HueJitter])
        assertFalse(edited.editColorStrength("h", 0.0).options.getValue("h").enabled)
        val pressure = disabled.editCurve(random.copy(sensorId = "pressure", strength = .75f))
        assertEquals("0.75", pressure[PresetField.HueJitter])
        assertEquals(pressure, PresetDynamics.load(native, PresetDynamics.restore(pressure.encoded)))
        assertEquals(original, pressure.resetTab(StudioTab.COLOR))
    }

    @Test
    fun switchedEngineAndItsDormantFieldsSurviveSavingAndIndependentResets() {
        val factory = "mask=0\n@Engine=paintbrush\n@PaintingMode=2\n@SmudgeMode=0\n@MaskRatio=1"
        val original = PresetDynamics.load(factory)
        val preset = StudioPreset("ink.kpp", 1f, 0f, 1f, original)
        assertFalse(StudioTab.COLOR in preset.editorTabs())
        assertTrue(StudioTab.MASKING in preset.editorTabs())
        assertEquals(original, original.withEngine("unknown").withPaintingMode(3))
        val smudge = original.withEngine("colorsmudge").withField(PresetField.SmudgeMode, "1")
        assertTrue(StudioTab.COLOR in preset.copy(dynamics = smudge).editorTabs())
        assertEquals(smudge, PresetDynamics.load(factory, PresetDynamics.restore(smudge.encoded)))
        val changed = smudge.resetTab(StudioTab.PRESET).withMask(true).withField(PresetField.MaskRatio, "0.5")
            .withMask(false).withPaintingMode(1)
        assertEquals("paintbrush", changed.engine)
        assertEquals("mask=0", changed.encoded.substringBefore('\n'))
        assertTrue("@Engine=paintbrush" in changed.encoded)
        assertTrue(changed.hasEdits(StudioTab.COLOR))
        assertTrue(changed.hasEdits(StudioTab.GENERAL))
        assertFalse(changed.hasEdits(StudioTab.PRESET))
        val restored = PresetDynamics.load(factory, PresetDynamics.restore(changed.encoded))
        assertEquals(changed, restored)
        assertEquals("0.5", restored.withMask(true)[PresetField.MaskRatio])
        assertEquals("1", restored.withEngine("colorsmudge")[PresetField.SmudgeMode])
        val cleared = restored.resetTab(StudioTab.COLOR).resetTab(StudioTab.MASKING)
        assertEquals("mask=-1\n@PaintingMode=1", cleared.encoded)
        assertEquals(original, cleared.resetTab(StudioTab.GENERAL))
    }

    @Test
    fun onlyEditsAreSentAndResetRestoresNativeValues() {
        val preset = PresetDynamics.load(base)
        assertEquals("", preset.encoded)
        val size = preset.options.getValue("Size").copy(sensorId = BrushSensor.DISTANCE.id, strength = .7f)
        val changed = preset.withOption(size)
        assertEquals("mask=-1\nSize|1|distance|0.7|0.0,0.0;1.0,1.0;", changed.encoded)
        assertEquals("mask=1", preset.withMask(true).encoded)
        val both = changed.withMask(true)
        assertEquals(both, PresetDynamics.load(base, PresetDynamics.restore(both.encoded)))
        assertEquals(preset, both.reset())
        assertEquals(preset, changed.withOption(preset.options.getValue("Size")))
    }

    @Test
    fun changedPresetCapabilitiesDropStaleOverridesAndTabs() {
        val saved = PresetDynamics.load(base).withMask(true)
        val old = saved.withOption(saved.options.getValue("h").copy(enabled = true))
        val config = PresetDynamics.load("mask=-1\nSize|0|fade|1|0,0;1,1;", old)
        assertNull(config.masking)
        assertEquals("", config.withMask(true).encoded)
        assertFalse("h" in config.options)
        val preset = StudioPreset("ink.kpp", 1f, 0f, 1f, config)
        assertTrue(StudioTab.DYNAMICS in preset.editorTabs())
        assertFalse(StudioTab.COLOR in preset.editorTabs())
        assertFalse(StudioTab.MASKING in preset.editorTabs())
        assertTrue(StudioTab.MASKING in preset.copy(dynamics = old).editorTabs())
        assertTrue(StudioTab.COLOR in preset.copy(dynamics = old).editorTabs())
    }

    @Test
    fun surfaceOverridesRoundTripWithoutReplacingFactoryTexturesOrGeneralSettings() {
        val factory = "$base\n@Composite=normal\n@Eraser=0\n@Pattern=embedded.png" +
            "\n@Texture=0\n@TextureScale=1\n@TextureMinimum=-1\n@MaskRatio=1"
        val original = PresetDynamics.load(factory)
        val general = original.withComposite("multiply").withEraser(true)
        val edit = general.withMask(true)
            .withField(PresetField.Texture, "1")
            .withField(PresetField.TextureScale, "1.0")
            .withField(PresetField.Pattern, "grain.pat")
            .withField(PresetField.TextureMinimum, "0.2")
            .withField(PresetField.MaskRatio, "0.5")
        assertTrue(edit.hasEdits(StudioTab.TEXTURE))
        assertTrue(edit.hasEdits(StudioTab.MASKING))
        assertFalse(edit.hasEdits(StudioTab.COLOR))
        assertFalse("TextureScale" in edit.encoded)
        val saved = PresetDynamics.restore(edit.encoded)
        assertEquals(edit, PresetDynamics.load(factory, saved, listOf("grain.pat")))
        val missing = PresetDynamics.load(factory, saved, emptyList())
        assertEquals("embedded.png", missing[PresetField.Pattern])
        assertFalse("@Pattern" in missing.encoded)
        val noMask = missing.resetTab(StudioTab.MASKING)
        assertFalse(noMask.hasEdits(StudioTab.MASKING))
        assertTrue(noMask.hasEdits(StudioTab.TEXTURE))
        assertEquals(general, noMask.resetTab(StudioTab.TEXTURE))
        assertEquals(original, general.resetTab(StudioTab.GENERAL))
        assertEquals(original, missing.reset())
    }

    @Test
    fun speedAirbrushAndTimedCurvesRemainIndependentAcrossReloadAndReset() {
        val native = "$base\n@Airbrush=0\n@AirbrushRate=30\n@SpeedSize=0\nOpacity|1|pressure|1|0,0;1,1;"
        val original = PresetDynamics.load(native)
        val timed = original.withOption(original.options.getValue("Opacity").copy(sensorId = "time"))
        val moving = timed.withOption(original.options.getValue("Size").copy(sensorId = "speed"))
        val brush = moving.withField(PresetField.Airbrush, "1").withField(PresetField.AirbrushRate, "120")
            .withField(PresetField.SpeedSize, "0.75")
        assertEquals(0, original.airbrushIntervalMs)
        assertEquals(8, brush.airbrushIntervalMs)
        assertEquals(100, brush.withField(PresetField.AirbrushRate, "10").airbrushIntervalMs)
        assertEquals(brush, PresetDynamics.load(native, PresetDynamics.restore(brush.encoded)))
        assertEquals(moving, brush.resetTab(StudioTab.STROKE))
        assertEquals(original, moving.resetTab(StudioTab.DYNAMICS))
        assertEquals(brush, brush.withField(PresetField.AirbrushRate, "9"))
        assertEquals(brush, brush.withField(PresetField.SpeedSize, "NaN"))
    }

    @Test
    fun untrustedFieldsAndUnsupportedBrushOptionsAreDiscarded() {
        val invalid = listOf(
            "@TextureScale=NaN", "@Pattern=../x.png", "@Pattern=tip.kpp", "@TextureMode=16",
            "@MaskRatio=0", "@TextureMinimum=-0.1", "@MaskMode=normal", "@Eraser=2",
            "@SmudgeNew=true", "@Composite=copy", "@Precision=1.2",
            "@Airbrush=2", "@AirbrushRate=120.01", "@SpeedSize=Infinity",
        )
        assertEquals("", PresetDynamics.restore(invalid.joinToString("\n", "mask=-1\n")).encoded)
        val preset = PresetDynamics.load(base)
        assertEquals(preset, preset.withField(PresetField.Texture, "1"))
        assertEquals("", PresetDynamics.restore("mask=-1\nSize|1|pressure|1|0,NaN;1,1;").encoded)
    }

    @Test
    fun malformedAndUnsupportedOptionsCannotReachKrita() {
        assertEquals("", PresetDynamics.restore(null).encoded)
        assertEquals("", PresetDynamics.restore("mask=2\nSize|1|pressure|1|0,0;1,1;").encoded)
        val malformed = listOf(
            "Size|1|pressure|NaN|0,0;1,1;",
            "Flow|0|unknown|1|0,0;1,1;",
            "Rotation|0|pressure|1|0,0;0,1;",
            "Ratio|1|fuzzy|1|1,1;0,0;",
            "Spacing|1|fade|1|NaN,1;1,0;",
            "Opacity|1|fuzzy|1|0,1;1,-1;",
            "Unknown|1|pressure|1|0,0;1,1;",
            "v|1|fade|1|0,1;",
        )
        assertEquals("", PresetDynamics.restore(malformed.joinToString("\n", "mask=-1\n")).encoded)
        val preset = PresetDynamics.load(base)
        val size = preset.options.getValue("Size")
        assertEquals(preset, preset.withOption(size.copy(points = (0..64).map { CurvePoint(it / 64f, 1f) })))
        assertEquals(preset, preset.withOption(size.copy(sensorId = "unknown")))
        assertEquals(preset, preset.withOption(size.copy(optionKey = "Flow")))
    }
}
