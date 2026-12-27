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
            var back: (() -> Unit)? = null
            val state = StudioState().apply {
                appearance.speed = UiAnimationSpeed.OFF
                appearance.homeShaderEnabled = false
                autoSaveEnabled = false
            }
            val scene = ImageComposeScene(width, 740) {
                StudioTheme(state) {
                    HomeSettings(
                        state, {}, {}, { shortcuts = true }, onRecovery = {}, registerBack = { back = it },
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
            fun click(id: StringResource) {
                val text = label(id)
                val node = find { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
                val click = generateSequence(assertNotNull(node, text)) { it.parent }
                    .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                assertTrue(assertNotNull(click, text)(), text)
                render()
            }
            fun search(id: StringResource) {
                val input = assertNotNull(find { SemanticsActions.SetText in it.config })
                assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString(label(id))))
                render()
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
