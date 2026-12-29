// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.FillGradientPreset
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioFillPresetSceneTest {
    @Test
    fun builtinAndPersonalCardsReplaceOnlyStopsAndDeletionDoesNotApplyTheCard() {
        val state = StudioState()
        val initial = StudioGradient(kind = 3, reverse = true, repeat = 2, opacity = .45f)
        state.gradient = initial
        var selections = 0
        val library = state.fillPresets
        library.actions = object : StudioGradientSwatches.EditActions {
            override fun save(name: String, stops: List<GradientColorStop>) {
                library.items = listOf(GradientMapSwatch("saved", name, stops))
            }

            override fun delete(id: String) {
                library.items = library.items.filterNot { it.id == id }
            }
        }
        Panel(440, 500) {
            StudioTheme(state, painting = true) { StudioFillPresets(state) { selections++ } }
        }.use { panel ->
            panel.click(Res.string.gradient_preset_deep_sea_blue)
            val blue = initial.copy(stops = FillGradientPreset.DEEP_SEA_BLUE.stops)
            assertEquals(blue, state.gradient)
            panel.click(Res.string.gradient_custom_presets)
            panel.settleDialog()
            panel.click(Res.string.gradient_save_preset)
            assertEquals(blue.stops, library.items.single().stops)
            state.gradient = initial
            panel.settleDialog()
            val card = panel.text(library.items.single().name).boundsInRoot.center
            panel.click(card.x, card.y)
            assertEquals(blue, state.gradient)
            state.gradient = initial
            panel.settleDialog()
            panel.click(Res.string.common_delete)
            assertEquals(initial, state.gradient)
            assertTrue(library.items.isEmpty())
            assertEquals(2, selections)
            panel.click(Res.string.gradient_save_preset)
            assertEquals(initial.effectiveStops(state), library.items.single().stops)
            assertEquals(initial, state.gradient)
        }
    }
}
