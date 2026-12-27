// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class MaskTipEditsTest {
    private val native = "mask=1\n@MaskTip=auto\n@MaskShape=0\n@MaskFlipX=0\n@MaskFlipY=0\n" +
        "@MaskAxisX=1\n@MaskFade=0.75\n@MaskMode=multiply\n@Eraser=0"

    @Test fun maskEditsSurviveReloadAndResetIndependentlyFromTheMainBrush() {
        val model = PresetDynamics.load(native).withField(PresetField.MaskTip, "3_eroded.gih")
            .withField(PresetField.MaskAxisX, "0")
            .withField(PresetField.MaskFlipY, "1")
            .withField(PresetField.MaskShape, "1")
            .withField(PresetField.MaskFade, "0.25")
            .withEraser(true)
        val settings = PresetDynamics.restore(model.encoded)
        assertEquals(model, PresetDynamics.load(native, settings, availableMaskTips = listOf("3_eroded.gih")))
        val missing = PresetDynamics.load(native, settings, availableMaskTips = emptyList())
        assertEquals("auto", missing[PresetField.MaskTip])
        assertEquals("1", missing[PresetField.MaskFlipY])
        assertEquals(PresetDynamics.load(native).withEraser(true), model.resetTab(StudioTab.MASKING))
    }

    @Test fun primaryAndMaskTipsCanShareTheSameCustomBrushButResetIndependently() {
        val custom = "rp_b_" + "0123456789abcdef".repeat(4) + ".png"
        val items = brushTipItems(
            listOf("3_eroded.gih", custom, "A_Chalk.gbr", "ink.pat"), mapOf(custom to "My tip"),
        )
        assertEquals(listOf(custom, "3_eroded.gih", "A_Chalk.gbr"), items.map { it.filename })
        assertEquals(BrushPatternItem(custom, "My tip", true), items.first())
        val source = "$native\n@Tip=3_eroded.gih\n@TipMask=0\n@TipRatio=1\n@TipSpikes=2\n@TipFlipX=0"
        val defaults = PresetDynamics.load(source)
        val primary = defaults.withField(PresetField.Tip, custom)
            .withField(PresetField.TipRatio, "0.25")
            .withField(PresetField.TipMask, "2")
            .withField(PresetField.TipFlipX, "1")
        assertSame(primary, primary.withField(PresetField.Tip, "../other.png"))
        assertSame(primary, primary.withField(PresetField.TipSpikes, "21"))
        assertSame(primary, primary.withField(PresetField.TipRatio, "0.001"))
        val combined = primary.withField(PresetField.MaskTip, custom)
        val saved = PresetDynamics.restore(combined.encoded)
        val loaded = PresetDynamics.load(source, saved, availableMaskTips = listOf(custom))
        assertEquals(loaded, combined)
        assertEquals(primary, loaded.resetTab(StudioTab.MASKING))
        assertEquals(defaults.withField(PresetField.MaskTip, custom), loaded.resetTab(StudioTab.TIP))
        val missing = PresetDynamics.load(source, saved, availableMaskTips = emptyList())
        assertEquals("3_eroded.gih", missing[PresetField.Tip])
        assertEquals("auto", missing[PresetField.MaskTip])
    }

    @Test fun lightnessCurveRestoresAndResetsWithTheBitmapTip() {
        val source = "$native\n@Tip=3_rake.png\nLightnessStrength|0|pressure|1|0,0;1,1;"
        val original = PresetDynamics.load(source)
        val lightness = original.options.getValue("LightnessStrength")
        val edited = original.withEraser(true).withOption(lightness.copy(enabled = true, strength = .65f))
        assertTrue(edited.hasEdits(StudioTab.TIP))
        assertFalse(edited.hasEdits(StudioTab.COLOR))
        assertEquals(edited, PresetDynamics.load(source, PresetDynamics.restore(edited.encoded)))
        assertEquals(edited, edited.resetTab(StudioTab.COLOR))
        assertEquals(original.withEraser(true), edited.resetTab(StudioTab.TIP))
    }

    @Test fun malformedMaskParametersCannotReplaceTheCurrentTip() {
        val mask = PresetDynamics.load(native)
        assertSame(mask, mask.withField(PresetField.MaskTip, "../bad.gbr"))
        assertSame(mask, mask.withField(PresetField.MaskFlipX, "0.7"))
        assertSame(mask, mask.withField(PresetField.MaskFade, "NaN"))
        val source = native.replace("MaskTip=auto", "MaskTip=old.png")
        val bitmap = PresetDynamics.load(source)
        val auto = bitmap.withField(PresetField.MaskTip, "auto")
        val loaded = PresetDynamics.load(source, auto, availableMaskTips = emptyList())
        assertEquals("auto", loaded[PresetField.MaskTip])
    }
}
