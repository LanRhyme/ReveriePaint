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
