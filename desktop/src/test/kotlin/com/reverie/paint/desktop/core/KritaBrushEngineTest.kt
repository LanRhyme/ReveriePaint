// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.PresetDynamics
import kotlin.test.*

class KritaBrushEngineTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private fun prepare(filename: String): PresetDynamics {
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset(filename))
        return PresetDynamics.load(Core.presetDynamics())
    }

    private fun stroke(config: String): IntArray {
        assertTrue(Core.setPresetDynamics(config), config)
        assertTrue(
            Core.beginPresetStroke(30f, 32f, 1f, 0x800080ff.toInt(), 32f, 1f, 0f, .1f, false, floatArrayOf()),
        )
        assertTrue(Core.moveStroke(floatArrayOf(60f, 32f, 1f, 95f, 32f, 1f, 30f, 32f, 1f), 3))
        assertTrue(Core.endStroke())
        val pixels = IntArray(128 * 64)
        assertTrue(Core.readLayer(0, pixels))
        assertTrue(pixels.any { it != 0 })
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(32, 32) ushr 24)
        return pixels
    }

    @Test
    fun creatingAndDisablingASecondaryTipLeavesTheFactoryBrushUntouched() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare("Basic_circle.kpp")
        assertEquals(false, original.masking)
        val plain = stroke(original.encoded)
        val secondary = original.withMask(true).encoded + "\n@MaskRatio=0.35"
        val masked = stroke(secondary)
        assertTrue(masked.count { it != 0 } < plain.count { it != 0 } / 2)
        assertContentEquals(plain, stroke("mask=0\n@MaskRatio=0.35"))
        assertContentEquals(masked, stroke("$secondary\n@PaintingMode=1"))
        assertEquals(original, PresetDynamics.load(Core.presetDynamics()))
        assertContentEquals(plain, stroke(""))
    }

    @Test
    fun washLimitsCoverageToOneCompositeWhileBuildUpOverlapsDabs() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare("Basic_circle.kpp")
        val wash = stroke(original.withPaintingMode(2).encoded)
        val buildUp = stroke(original.withPaintingMode(1).encoded)
        assertEquals(128, wash.maxOf { it ushr 24 })
        assertTrue(buildUp.maxOf { it ushr 24 } > 220)
        assertFalse(Core.setPresetDynamics("mask=-1\n@PaintingMode=0"))
        assertFalse(Core.setPresetDynamics("mask=-1\n@PaintingMode=3"))
    }

    @Test
    fun faintWashDoesNotCommitHiddenInkAlongTheEdgeOfThePreview() {
        if (!Core.hasKritaBrushes()) return
        val brush = prepare("Basic_circle.kpp")
        assertTrue(Core.setPresetDynamics(brush.withPaintingMode(2).encoded))
        assertTrue(Core.setSelection(30, 10, 60, 40))
        assertTrue(Core.beginPresetStroke(30f, 32f, 1f, 0x101888cc, 24f, 1f, 0f, .15f, false, floatArrayOf()))
        assertTrue(Core.moveStroke(floatArrayOf(55f, 32f, .8f, 95f, 32f, 1f), 2))
        val preview = IntArray(128 * 64)
        val layer = IntArray(preview.size)
        assertTrue(Core.render(preview))
        assertTrue(Core.endStroke())
        assertTrue(Core.readLayer(0, layer))
        assertTrue(layer.any { it ushr 24 == 16 })
        assertContentEquals(preview, layer)
    }

    @Test
    fun switchingEnginesInBothDirectionsUsesRealSmudgeAndMaskingSettings() {
        if (!Core.hasKritaBrushes()) return
        val pixel = prepare("Basic_circle.kpp")
        assertEquals(PaintOpIds.PAINTBRUSH, pixel.engine)
        val smudge = pixel.withEngine(PaintOpIds.COLOR_SMUDGE).encoded
        val standard = stroke(smudge)
        assertFalse(standard.contentEquals(stroke("$smudge\n@ColorRate=0.9")))
        assertFalse(Core.setPresetDynamics("mask=-1\n@Engine=unknown"))
        assertFalse(Core.setPresetDynamics("mask=-1\n@Engine=colorsmudge\n@ColorRate=3"))
        val mix = prepare("Basic_mix.kpp")
        assertEquals(PaintOpIds.COLOR_SMUDGE, mix.engine)
        val edited = mix.withEngine(PaintOpIds.PAINTBRUSH).withMask(true)
        val masked = stroke(edited.encoded + "\n@MaskRatio=0.35")
        assertTrue(masked.count { it != 0 } < standard.count { it != 0 } / 2)
        assertEquals(128, masked.maxOf { it ushr 24 })
        assertEquals(mix, PresetDynamics.load(Core.presetDynamics()))
    }

    @Test
    fun myPaintDoesNotAdvertiseUnsupportedSwitches() {
        if (!Core.hasKritaBrushes()) return
        val preset = prepare("d)_Ink_pen_(mypaint).myb")
        assertNull(preset.engine)
        assertNull(preset.paintingMode)
        assertNull(preset.masking)
        assertFalse(Core.setPresetDynamics("mask=-1\n@Engine=paintbrush"))
        assertFalse(Core.setPresetDynamics("mask=-1\n@PaintingMode=2"))
        assertFalse(Core.setPresetDynamics("mask=1"))
    }
}
