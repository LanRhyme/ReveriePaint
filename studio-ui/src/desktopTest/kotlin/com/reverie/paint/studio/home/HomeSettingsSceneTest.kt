// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeSettingsSceneTest {
    private fun contains(node: SemanticsNode, text: String): Boolean =
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
            node.children.any { contains(it, text) }

    @Test fun paintingSettingsIncludeDisplayAndCursorOptionsInBothLayouts() {
        val pages = mapOf(
            SettingsSubPage.MAIN to listOf(Res.string.settings_general_sub, Res.string.settings_layout_sub),
            SettingsSubPage.GENERAL to listOf(
                Res.string.settings_general_sub,
                Res.string.settings_max_undo_steps, Res.string.settings_max_undo_steps_sub,
            ),
            SettingsSubPage.LAYOUT to listOf(
                Res.string.settings_layout_sub,
                Res.string.theme_opacity_main_panel, Res.string.layout_quick_slider_style_title,
                Res.string.settings_layer_row_height, Res.string.theme_selection_mask_opacity_title,
            ),
            SettingsSubPage.STYLUS to listOf(
                Res.string.stylus_brush_cursor, Res.string.stylus_eraser_cursor,
                Res.string.stylus_cursor_style, Res.string.stylus_cursor_outline_actual_size,
            ),
        )
        for (width in listOf(480, 1440)) for ((page, labels) in pages) {
            val state = StudioState()
            val scene = ImageComposeScene(width, 960) {
                StudioTheme(state) {
                    HomeSettings(state, {}, {}, {}, initialPage = page, onRecovery = {})
                }
            }
            try {
                repeat(8) {
                    Snapshot.sendApplyNotifications()
                    scene.render(it * 16_000_000L).close()
                }
                for (key in labels) {
                    val label = runBlocking { getString(key) }
                    assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) }, "$label ($width)")
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test fun historySearchFallsBackToTheSectionAfterCollapseAndReturnsToTheRowWhenReopened() {
        val section = runBlocking { getString(Res.string.settings_auto_save) }
        val history = runBlocking { getString(Res.string.settings_auto_save_history) }
        for (motion in listOf(RevoMotion.Off, RevoMotion.Smooth)) {
            val state = StudioState()
            val selection = SettingsSelection()
            Panel(550, 430) {
                RevoTheme(RevoStyle(motion = motion)) {
                    CompositionLocalProvider(
                        LocalSettingsSelection provides selection,
                        LocalSettingsRequest provides selection.pending,
                    ) {
                        SettingsScrollContainer {
                            AutoSavePreferences(
                                enabled = state.autoSaveEnabled, minutes = 5,
                                onEnabled = { state.autoSaveEnabled = it }, onInterval = {},
                                onHistory = { error("Search must not open recovery") },
                                maxSnapshots = SnapshotLimits.DEFAULT, onMaxSnapshots = {},
                                toast = true, onToast = {},
                            )
                        }
                    }
                }
            }.use { panel ->
                for (enabled in listOf(true, false, true)) {
                    state.autoSaveEnabled = enabled
                    panel.settleBrushTab()
                    selection.request(SettingsSubPage.GENERAL, history, section)
                    panel.settleBrushTab()
                    assertEquals(if (enabled) history else section, selection.highlightTitle)
                    assertEquals(enabled, state.autoSaveEnabled)
                }
            }
        }
    }

    @Test fun autoSaveIntervalsShowRealMinutesInTheGeneralPage() {
        val state = StudioState()
        val scene = ImageComposeScene(1440, 960) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, onRecovery = {}, showExit = false)
            }
        }
        try {
            repeat(8) {
                Snapshot.sendApplyNotifications()
                scene.render(it * 16_000_000L).close()
            }
            assertEquals(SnapshotLimits.DEFAULT, state.autoSaveMaxSnapshots)
            assertTrue(state.autoSaveToastEnabled)
            val toast = runBlocking { getString(Res.string.settings_auto_save_toast) }
            assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, toast) }, toast)
            for (count in SnapshotLimits.choices) {
                val unit = if (count == SnapshotLimits.DEFAULT) Res.string.settings_snapshot_count_default
                else Res.string.settings_snapshot_count_unit
                val label = runBlocking { getString(unit, count) }
                assertTrue(label.contains(count.toString()) && '%' !in label, label)
                assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) }, label)
            }
            assertEquals(5, state.autoSaveIntervalMinutes)
            for (minutes in autoSaveMinutes) {
                val label = runBlocking { getString(Res.string.settings_minute_unit, minutes) }
                assertTrue(label.contains(minutes.toString()) && '%' !in label, label)
                assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) }, label)
            }
        } finally {
            scene.close()
        }
    }
}
