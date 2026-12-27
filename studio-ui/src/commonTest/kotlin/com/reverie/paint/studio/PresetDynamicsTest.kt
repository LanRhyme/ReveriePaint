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
    fun untrustedFieldsAndUnsupportedBrushOptionsAreDiscarded() {
        val invalid = listOf(
            "@TextureScale=NaN", "@Pattern=../x.png", "@Pattern=tip.kpp", "@TextureMode=16",
            "@MaskRatio=0", "@TextureMinimum=-0.1", "@MaskMode=normal", "@Eraser=2",
            "@SmudgeNew=true", "@Composite=copy", "@Precision=1.2",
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
            "Flow|0|speed|1|0,0;1,1;",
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
