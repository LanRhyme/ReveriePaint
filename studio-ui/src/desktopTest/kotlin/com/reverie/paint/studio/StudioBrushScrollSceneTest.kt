// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioBrushScrollSceneTest {
    private val names = List(96) { index ->
        val prefix = if (index % 2 == 0) "Graphite" else "Vermilion"
        prefix + index.toString().padStart(3, '0') + ".kpp"
    }

    private fun library(mode: BrushPanelViewMode) = StudioState().apply {
        presets.names = names
        presets.mode = mode
    }

    private fun browser(state: StudioState) = Panel(440, 520) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioPresetBrowser(state) {} }
    }

    private fun Panel.preset(index: Int) = control { config ->
        // In search mode the category may be appended to the title.
        val name = names[index].removeSuffix(".kpp")
        config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(name) } == true
    }.also { assertTrue(it.boundsInRoot.height > 0f, names[index]) }

    // Find the preset viewport through a visible card, avoiding the independent category list.
    private fun Panel.viewport(index: Int) = generateSequence(preset(index)) { it.parent }
        .first { SemanticsActions.ScrollToIndex in it.config }.config

    private fun Panel.jump(current: Int, target: Int) {
        assertTrue(viewport(current)[SemanticsActions.ScrollToIndex].action?.invoke(target) == true)
        settleBrushTab()
    }

    private fun checkScrollMemory(mode: BrushPanelViewMode) {
        val state = library(mode)
        val restoredFromOpenPanel = library(mode)
        val restoredDuringSearch = library(mode)
        val expectedTop = browser(state).use { panel ->
            panel.jump(0, 48)
            // Use a fully visible card on the next grid row to check the pixel offset as well as the index.
            val aligned = panel.preset(51).boundsInRoot.top
            assertTrue(panel.viewport(48)[SemanticsActions.ScrollBy].action?.invoke(0f, 11f) == true)
            panel.settleBrushTab()
            val top = panel.preset(51).boundsInRoot.top
            assertTrue(top < aligned)

            // Save before any disposal, including the one caused by entering a search query.
            val saved = state.presets.brushScrollSnapshot()
            restoredFromOpenPanel.presets.restoreBrushScroll(saved)
            panel.click(Res.string.brush_search_hint)
            panel.type("Vermilion")
            panel.settleBrushTab()
            panel.jump(1, 12)
            panel.preset(25) // The thirteenth result is the twenty-sixth unfiltered preset.
            restoredDuringSearch.presets.restoreBrushScroll(state.presets.brushScrollSnapshot())
            panel.click(Res.string.common_cancel)
            panel.settleBrushTab()
            assertEquals(top, panel.preset(51).boundsInRoot.top, 1f)
            top
        }
        for (restored in listOf(restoredFromOpenPanel, restoredDuringSearch)) {
            browser(restored).use { panel ->
                panel.settleBrushTab()
                assertEquals(expectedTop, panel.preset(51).boundsInRoot.top, 1f)
            }
        }
    }

    @Test fun listRestoresIdleScrollAndIgnoresSearchScroll() = checkScrollMemory(BrushPanelViewMode.LIST)

    @Test fun gridRestoresIdleScrollAndIgnoresSearchScroll() = checkScrollMemory(BrushPanelViewMode.GRID)
}
