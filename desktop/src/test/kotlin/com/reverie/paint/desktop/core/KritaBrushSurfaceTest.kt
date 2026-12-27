// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.PresetDynamics
import kotlin.test.*

class KritaBrushSurfaceTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private val brush = "Basic_circle.kpp"
    private val color = 0xff1888cc.toInt()

    private fun dab(): Int {
        assertTrue(Core.beginPresetStroke(30f, 32f, 1f, color, 24f, 1f, 0f, .15f, false, floatArrayOf()))
        assertTrue(Core.endStroke())
        return Core.pick(30, 32)
    }

    @Test
    fun invalidSettingsDoNotPartiallyReplaceAnEraser() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset(brush))
        val dynamics = PresetDynamics.load(Core.presetDynamics()).withComposite("multiply").withEraser(true)
        assertTrue(Core.setPresetDynamics(dynamics.encoded))
        assertTrue(Core.fill(0, 0, -1))
        for (invalid in listOf(
            "@Composite=copy", "@TextureScale=NaN", "@Pattern=../01_canvas.png", "@MaskAngle=50",
            "@Precision=6", "@SmudgeMode=0", "@Texture=1\n@Texture=0", "@TextureMinimum=-0.5",
        )) {
            assertFalse(Core.setPresetDynamics("mask=-1\n@Eraser=0\n$invalid"), invalid)
        }
        assertEquals(0, dab() ushr 24)
        assertTrue(Core.undo())
        assertEquals(-1, Core.pick(30, 32))
        assertTrue(Core.redo())
        assertEquals(0, Core.pick(30, 32) ushr 24)
    }

    @Test
    fun previewUsesAnIsolatedTextureAndGradientChangesColorOnCanvas() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset(brush))
        val config = "mask=-1\n@Texture=1\n@Pattern=01_canvas.png"
        fun preview(edits: String) = assertNotNull(Core.renderPresetPreview(brush, floatArrayOf(), edits))
        val base = preview("")
        assertFalse(preview("$config\n@TextureMode=0").contentEquals(base))
        assertContentEquals(base, preview(""))
        assertFalse(Core.info().canUndo)
        assertEquals(color, dab())
        assertTrue(Core.undo())
        assertTrue(Core.setPresetDynamics("$config\n@TextureMode=3"))
        val gradient = dab()
        assertEquals(255, gradient ushr 24)
        assertNotEquals(color, gradient)
        assertTrue(Core.undo())
        assertTrue(Core.setPresetDynamics(""))
        assertEquals(color, dab())
    }

    @Test
    fun maskAndSmudgeParametersWorkWithTheirNativeBrushes() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        val brushes = mapOf(
            "Basic_mix.kpp" to "mask=-1\n@SmudgeOverlay=1\n@SmudgeNew=1\n@SmudgeRadius=1.4\n@ColorRate=0.7",
            "j)_WaterC_Basic_Lines-Dry.kpp" to
                "mask=1\n@MaskMode=darken\n@MaskRatio=0.6\n@MaskAngle=90\n@MaskSpacing=0.5\n@MaskScatter=0.2",
        )
        for ((name, config) in brushes) {
            assertNotNull(Core.loadKritaPreset(name))
            val saved = PresetDynamics.restore(config)
            val actual = PresetDynamics.load(Core.presetDynamics(), saved)
            assertTrue(actual.encoded.isNotEmpty())
            assertTrue(Core.setPresetDynamics(actual.encoded))
            assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), actual.encoded))
            // A smudge samples its starting pixel. Move before checking for a committed change.
            assertTrue(Core.beginPresetStroke(25f, 32f, 1f, color, 24f, 1f, 0f, .15f, false, floatArrayOf()))
            assertTrue(Core.moveStroke(floatArrayOf(65f, 32f, 1f, 100f, 32f, 1f), 2))
            assertTrue(Core.endStroke())
            assertTrue(Core.undo(), name)
        }
    }
}
