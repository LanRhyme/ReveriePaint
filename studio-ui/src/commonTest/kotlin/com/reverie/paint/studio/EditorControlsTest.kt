// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.ColorHarmonyMode
import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.model.rgbToHsvModel
import kotlin.test.*

class EditorControlsTest {
    @Test fun cmykIsStableForBlackAndSaturatedColors() {
        val samples = listOf(0, 1, 32, 128, 254, 255)
        for (r in samples) for (g in samples) for (b in samples) {
            assertEquals(Color(r, g, b).toArgb(), InkChannels.from(r, g, b).rgb())
        }
    }

    @Test fun pickerModelsRetainTheirOwnChannelsAndWrapNegativeHues() {
        for (model in listOf("hsv", "v-hsv", "hsl", "hsy")) {
            val rgb = hsvModelToRgb(-60f, .5f, .45f, model)
            assertEquals(rgb, hsvModelToRgb(300f, .5f, .45f, model))
            val (h, s, v) = rgbToHsvModel(rgb, model)
            assertEquals(300f, h, 1f)
            assertEquals(.5f, s, .015f)
            assertEquals(.45f, v, .01f)
            assertContentEquals(floatArrayOf(0f, 0f, 0f), rgbToHsvModel(Color.Black.toArgb(), model))
        }
        for (mode in ColorHarmonyMode.entries) {
            val hues = mode.getHarmoniousHues(-15f)
            assertEquals(345f, hues[mode.primaryIndex])
            assertTrue(hues.all { it >= 0f && it < 360f })
        }
    }

    @Test fun aChordIsInsertedAsOneUnitOrLeftUnchanged() {
        val palettes = StudioPalettes()
        val chord = listOf("#102030", "#FF00FF")
        assertFalse(palettes.addChord(chord))
        assertTrue(palettes.create("Colors", List(StudioPalettes.MAX_COLORS - 2) { "#FFFFFF" }))
        val before = palettes.colors
        assertFalse(palettes.addChord(listOf("#112233", "bad")))
        assertFalse(palettes.addChord(chord + "#000000"))
        assertEquals(before, palettes.colors)
        assertTrue(palettes.addChord(chord))
        assertEquals(before + chord, palettes.colors)
    }
}
