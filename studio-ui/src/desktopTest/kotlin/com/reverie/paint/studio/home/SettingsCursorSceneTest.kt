// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsCursorSceneTest {
    @Test fun stylusPageOffersAllSevenStylesAndShowsTheSelectedBrushOutline() {
        val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
        val original = state.appearance.cursor
        val styles = listOf(
            Res.string.stylus_cursor_shape_circle,
            Res.string.stylus_cursor_shape_crosshair,
            Res.string.stylus_cursor_shape_dot,
            Res.string.stylus_cursor_shape_none,
            Res.string.stylus_cursor_shape_system,
            Res.string.stylus_cursor_shape_circle_crosshair,
            Res.string.stylus_cursor_shape_brush_outline,
        )
        Panel(900, 1200) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.STYLUS)
            }
        }.use { panel ->
            fun label(id: StringResource) = runBlocking { getString(id) }
            fun activate(id: StringResource) {
                val title = label(id)
                val click = generateSequence(panel.text(title)) { it.parent }
                    .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                assertTrue(assertNotNull(click, title).invoke(), title)
                panel.settleDialog()
            }
            panel.settleDialog()
            for ((style, title) in styles.withIndex()) {
                activate(Res.string.stylus_cursor_style)
                activate(title)
                assertEquals(original.copy(style = style), state.appearance.cursor)
                panel.text(label(title))
            }
        }
    }
}
