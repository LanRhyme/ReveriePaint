// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsNavigationSceneTest {
    @Test fun searchFindsCollapsedControlsAndOpensWallpaperAndShortcutSettings() {
        for (width in listOf(480, 1360)) {
            var picture by mutableStateOf<ImageBitmap?>(null)
            var shortcuts = false
            var historyOpened = 0
            var back: (() -> Unit)? = null
            val state = StudioState().apply {
                appearance.speed = UiAnimationSpeed.OFF
                appearance.homeShaderEnabled = false
                autoSaveEnabled = false
            }
            val scene = ImageComposeScene(width, 740) {
                StudioTheme(state) {
                    HomeSettings(
                        state, {}, {}, { shortcuts = true },
                        onRecovery = { historyOpened++ }, registerBack = { back = it },
                        wallpaper = WallpaperActions(picture, { picture = ImageBitmap(16, 16) }, { picture = null }),
                        environment = SettingsEnvironment(
                            "System", "Engine",
                            performanceHud = PerformanceHudSetting(
                                Res.string.desktop_performance_hud, Res.string.desktop_performance_hud_sub,
                                state.performanceHudEnabled,
                            ) { state.performanceHudEnabled = it },
                        ) {},
                    )
                }
            }
            var frame = 0L
            fun render() {
                repeat(12) {
                    Snapshot.sendApplyNotifications()
                    scene.render(frame++ * 32_000_000L).close()
                }
            }
            fun find(test: (SemanticsNode) -> Boolean): SemanticsNode? {
                fun visit(node: SemanticsNode): SemanticsNode? =
                    if (test(node)) node else node.children.firstNotNullOfOrNull(::visit)
                return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
            }
            fun label(id: StringResource) = runBlocking { getString(id) }
            fun textNode(text: String) =
                find { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
            fun click(id: StringResource) {
                val text = label(id)
                val node = textNode(text)
                val click = generateSequence(assertNotNull(node, text)) { it.parent }
                    .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                assertTrue(assertNotNull(click, text)(), text)
                render()
            }
            fun enterQuery(id: StringResource) {
                val input = assertNotNull(find { SemanticsActions.SetText in it.config })
                assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString(label(id))))
                render()
            }
            fun search(id: StringResource) {
                enterQuery(id)
                click(id)
            }
            try {
                render()
                if (width == 480) {
                    fun directory() = assertNotNull(find { SemanticsProperties.VerticalScrollAxisRange in it.config })
                    assertTrue(directory().config[SemanticsActions.ScrollBy].action!!.invoke(0f, 5000f))
                    repeat(3) { render() }
                    val offset = directory().config[SemanticsProperties.VerticalScrollAxisRange].value()
                    assertTrue(offset > 100f)
                    click(Res.string.settings_author_profile)
                    back!!()
                    render()
                    assertEquals(offset, directory().config[SemanticsProperties.VerticalScrollAxisRange].value())
                }
                search(Res.string.settings_auto_save_max_snapshots)
                if (width == 480) { back!!(); render() }
                val history = Res.string.settings_auto_save_history
                search(history)
                assertNotNull(textNode(label(Res.string.settings_auto_save)))
                assertNull(textNode(label(history)))
                assertFalse(state.autoSaveEnabled)
                assertEquals(0, historyOpened)
                click(Res.string.settings_auto_save_enable)
                click(history)
                assertEquals(1, historyOpened)
                click(Res.string.settings_auto_save_enable)
                assertNull(textNode(label(history)))
                assertNull(textNode(label(Res.string.settings_auto_save_info_title)))
                if (width == 480) { back!!(); render() }
                search(Res.string.settings_render_schedule_mode)
                assertEquals(RenderScheduleMode.PERFORMANCE, state.renderScheduleMode)
                click(Res.string.settings_schedule_mode_balanced)
                assertEquals(RenderScheduleMode.BALANCED, state.renderScheduleMode)
                click(Res.string.settings_schedule_mode_saver)
                assertEquals(RenderScheduleMode.POWER_SAVER, state.renderScheduleMode)
                click(Res.string.settings_schedule_mode_perf)
                assertEquals(RenderScheduleMode.PERFORMANCE, state.renderScheduleMode)
                if (width == 480) { back!!(); render() }
                search(Res.string.theme_home_bg_blur)
                click(Res.string.theme_home_bg_import)
                assertNotNull(picture)
                click(Res.string.theme_home_bg_scale_fit)
                assertEquals("FIT", state.appearance.wallpaper.scaleMode)
                click(Res.string.theme_home_bg_clear)
                assertNull(picture)
                if (width == 480) { back!!(); render() }
                search(Res.string.theme_home_shader_preset_title)
                click(Res.string.theme_home_shader_title)
                assertTrue(state.appearance.homeShaderEnabled && state.appearance.homeShaderUserForced)
                click(Res.string.theme_home_shader_silk)
                assertEquals(HomeShaderPreset.SILK_VEIL, state.appearance.homeShaderPreset)
                click(Res.string.theme_home_shader_follow_artwork_title)
                assertTrue(state.appearance.homeShaderFollowArtwork)
                click(Res.string.theme_blur_title)
                assertFalse(state.appearance.blurBackground)
                if (width == 480) { back!!(); render() }
                search(Res.string.theme_canvas_wave_title)
                assertTrue(state.appearance.canvasOpenWaveEnabled)
                click(Res.string.theme_canvas_wave_title)
                assertFalse(state.appearance.canvasOpenWaveEnabled)
                if (width == 480) { back!!(); render() }
                search(Res.string.shortcuts)
                click(Res.string.shortcuts)
                assertTrue(shortcuts)
                if (width == 480) { back!!(); render() }
                val canvasOnly = listOf(Res.string.settings_eyedropper_style_title, Res.string.settings_eyedropper_offset_title)
                for (title in canvasOnly) {
                    enterQuery(title)
                    assertNotNull(textNode(label(Res.string.settings_search_empty)), label(title))
                }
                search(Res.string.settings_pen_mode_single_finger_pan_title)
                for (title in canvasOnly) assertNull(textNode(label(title)), label(title))
                assertFalse(state.penOnlyMode)
                assertTrue(state.penModeSingleFingerPanEnabled)
                click(Res.string.settings_pen_mode_single_finger_pan_title)
                assertFalse(state.penModeSingleFingerPanEnabled)
                click(Res.string.settings_pen_mode)
                assertTrue(state.penOnlyMode)
                assertFalse(state.penModeSingleFingerPanEnabled)
                if (width == 480) { back!!(); render() }
                val finger = Res.string.setting_speed_pressure_finger_only_title
                search(finger)
                assertFalse(state.speedPressure)
                assertNull(textNode(label(finger)))
                click(Res.string.setting_speed_simulated_pressure_desc)
                assertTrue(state.speedPressure)
                assertTrue(state.speedPressureFingerOnly)
                val order = listOf(
                    Res.string.settings_pen_mode,
                    Res.string.settings_pen_mode_single_finger_pan_title,
                    Res.string.setting_speed_simulated_pressure_desc,
                    Res.string.setting_speed_pressure_influence_title,
                    finger,
                    Res.string.stylus_category_cursor,
                    Res.string.stylus_curve_title,
                ).map { assertNotNull(textNode(label(it)), label(it)).positionInRoot.y }
                assertTrue(order.zipWithNext().all { (a, b) -> a < b }, "Stylus rows at $width dp: $order")
                click(finger)
                assertFalse(state.speedPressureFingerOnly)
                click(Res.string.setting_speed_simulated_pressure_desc)
                assertFalse(state.speedPressure)
                assertNull(textNode(label(finger)))
                assertFalse(state.speedPressureFingerOnly)
                if (width == 480) { back!!(); render() }
                search(Res.string.desktop_performance_hud)
                assertFalse(state.performanceHudEnabled)
                click(Res.string.desktop_performance_hud)
                assertTrue(state.performanceHudEnabled)
                click(Res.string.desktop_performance_hud)
                assertFalse(state.performanceHudEnabled)
            } finally {
                scene.close()
            }
        }
    }
}
