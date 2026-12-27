// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.paletteColor
import com.reverie.paint.studio.paletteHex
import com.reverie.paint.studio.resources.*
import com.reverie.paint.studio.home.SettingsSubPage.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private val availablePages = setOf(GENERAL, THEME, LAYOUT, STYLUS, ABOUT)

@Composable
fun HomeSettings(
    state: StudioState,
    onExit: () -> Unit,
    onLayouts: () -> Unit,
    onShortcuts: () -> Unit,
    modifier: Modifier = Modifier,
    onRecovery: (() -> Unit)? = null,
    showExit: Boolean = true,
    registerBack: (((() -> Unit)?) -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp && maxWidth > maxHeight
        var current by remember { mutableStateOf(if (wide) GENERAL else MAIN) }
        val selection = remember { SettingsSelection() }
        val smallScreen = maxWidth < 600.dp
        val page = if (wide && current == MAIN) GENERAL else current
        SettingsShell(
            page = page, onNavigate = { current = it }, selection = selection,
            twoPane = wide, onExit = onExit, showExit = showExit,
            summaryFor = { desktopPage(it).second },
            searchRows = { desktopSearchRows(state, onRecovery != null) },
            pages = availablePages,
            hostBackHandler = { back ->
                val currentBack by rememberUpdatedState(back)
                DisposableEffect(registerBack) {
                    registerBack?.invoke { currentBack() }
                    onDispose { registerBack?.invoke(null) }
                }
            },
        ) { target, back, goBack ->
            val (title, summary) = desktopPage(target)
            SettingsDetailPage(stringResource(title), stringResource(summary), back, false, goBack) {
                when (target) {
                    GENERAL, MAIN -> GeneralPreferences(state, selection, onRecovery)
                    THEME -> AppearancePreferences(state, selection)
                    LAYOUT -> LayoutPreferences(state, selection, onLayouts, onShortcuts, smallScreen)
                    STYLUS -> InputPreferences(state, selection)
                    ABOUT -> {
                        SettingsAbout(
                            subtitle = stringResource(
                                if (state.kritaAvailable) Res.string.settings_about_sub
                                else Res.string.settings_license_summary,
                            ),
                        )
                        SettingsSection(stringResource(Res.string.settings_group_app_info))
                        RevoSettingInfoCard(
                            title = stringResource(Res.string.settings_about),
                            text = stringResource(Res.string.about_oss_self),
                        )
                    }
                    else -> Unit // The host only publishes availablePages in its directory and search index.
                }
            }
        }
    }
}

private fun desktopPage(page: SettingsSubPage): Pair<StringResource, StringResource> = when (page) {
    GENERAL, MAIN -> Res.string.settings_general to Res.string.settings_home_summary
    THEME -> Res.string.settings_theme to Res.string.settings_colors_summary
    LAYOUT -> Res.string.settings_layout to Res.string.settings_layout_summary
    STYLUS -> Res.string.settings_stylus to Res.string.settings_input_summary
    ABOUT -> Res.string.settings_about to Res.string.settings_license_summary
    else -> error("Unsupported settings destination: $page")
}

@Composable
private fun desktopSearchRows(state: StudioState, recovery: Boolean): List<SettingsSearchRow> {
    val rows = mutableListOf<SettingsSearchRow>()

    @Composable
    fun add(page: SettingsSubPage, title: StringResource, hint: StringResource? = null) {
        val (label, summary) = desktopPage(page)
        rows += SettingsSearchRow(
            page, stringResource(title), hint?.let { stringResource(it) }.orEmpty(),
            stringResource(summary), stringResource(label),
        )
    }

    add(GENERAL, Res.string.layout_home_default_tab_title, Res.string.layout_home_default_tab_desc)
    if (recovery) {
        add(GENERAL, Res.string.settings_auto_save_enable, Res.string.settings_auto_save_enable_sub)
        if (state.autoSaveEnabled) {
            add(GENERAL, Res.string.settings_auto_save_interval, Res.string.settings_auto_save_interval_sub)
        }
        add(GENERAL, Res.string.settings_auto_save_history, Res.string.settings_auto_save_history_sub)
    }
    add(THEME, Res.string.theme_color_mode_title, Res.string.theme_color_mode_summary)
    add(THEME, Res.string.theme_contrast_title, Res.string.theme_contrast_summary)
    add(THEME, Res.string.theme_style_title)
    add(THEME, Res.string.theme_accent_palette, Res.string.theme_accent_desc)
    add(THEME, Res.string.theme_canvas_bg_title, Res.string.theme_canvas_bg_desc)
    add(THEME, Res.string.settings_anim_speed_title, Res.string.settings_anim_speed_desc)
    add(LAYOUT, Res.string.layout_app_ui_scale_title, Res.string.layout_app_ui_scale_desc)
    add(LAYOUT, Res.string.layout_app_font_scale_title, Res.string.layout_app_font_scale_desc)
    add(LAYOUT, Res.string.theme_corner_scale_title, Res.string.theme_corner_scale_desc)
    if (state.style.mode == WorkspaceMode.FLOATING) {
        add(LAYOUT, Res.string.panel_dock_dialog_title, Res.string.style_floating_hint)
        add(LAYOUT, Res.string.panel_dock_scale_title, Res.string.panel_dock_scale_desc)
        add(LAYOUT, Res.string.panel_dock_reset)
    }
    add(LAYOUT, Res.string.theme_layout_docked, Res.string.theme_layout_docked_desc)
    add(LAYOUT, Res.string.theme_layout_floating, Res.string.theme_layout_floating_desc)
    add(LAYOUT, Res.string.theme_layout_studio, Res.string.theme_layout_studio_desc)
    add(LAYOUT, Res.string.layout_presets)
    add(LAYOUT, Res.string.shortcuts)
    add(LAYOUT, Res.string.style_status)
    if (state.style.mode == WorkspaceMode.ATTACHED) add(LAYOUT, Res.string.theme_left_hand_mode_title)
    add(STYLUS, Res.string.simulate_pressure)
    if (state.speedPressure) add(STYLUS, Res.string.simulate_strength)
    add(STYLUS, Res.string.pressure_smoothing)
    add(ABOUT, Res.string.settings_website, Res.string.settings_website_sub)
    add(ABOUT, Res.string.settings_about, Res.string.about_oss_self)
    return rows
}

@Composable
private fun GeneralPreferences(state: StudioState, selection: SettingsSelection, onRecovery: (() -> Unit)?) {
    val start = stringResource(Res.string.layout_home_default_tab_title)
    SettingsSection(stringResource(Res.string.settings_category_basic))
    RevoSettingGroup {
        settingsRow(start, selection.highlightTitle == start) {
            LandingTabSetting(it, state.homeEntry) { value -> state.homeEntry = value }
        }
    }
    if (onRecovery != null) {
        val save = stringResource(Res.string.settings_auto_save_enable)
        val interval = stringResource(Res.string.settings_auto_save_interval)
        val history = stringResource(Res.string.settings_auto_save_history)
        SettingsSection(stringResource(Res.string.settings_auto_save))
        RevoSettingGroup {
            settingsRow(save, selection.highlightTitle == save) {
                AutoSaveSetting(it, state.autoSaveEnabled) { enabled -> state.autoSaveEnabled = enabled }
            }
            if (state.autoSaveEnabled) {
                settingsRow(interval, selection.highlightTitle == interval) {
                    AutoSaveIntervalSetting(it, state.autoSaveIntervalMinutes) { minutes ->
                        state.autoSaveIntervalMinutes = minutes
                    }
                }
            }
            settingsRow(history, selection.highlightTitle == history) { RecoverySetting(it, onRecovery) }
        }
    }
}

@Composable
private fun AppearancePreferences(state: StudioState, selection: SettingsSelection) {
    val options = state.appearance
    ThemePreferences(
        mode = if (options.followSystem) "SYSTEM" else if (state.dark) "DARK" else "LIGHT",
        contrast = options.contrast,
        palette = options.palette,
        accent = state.accent.paletteHex(),
        customAccent = options.customAccent,
        canvas = options.canvasBackground?.paletteHex(),
        onMode = {
            options.followSystem = it == "SYSTEM"
            if (!options.followSystem) state.dark = it == "DARK"
        },
        onContrast = { options.contrast = it },
        onPalette = { options.palette = it },
        onAccent = { value, custom ->
            state.accent = paletteColor(value)
            options.customAccent = custom
        },
        onCanvas = { options.canvasBackground = it?.let(::paletteColor) },
    )
    Spacer(Modifier.height(8.dp))
    SettingsSection(stringResource(Res.string.theme_category_effects))
    val speed = stringResource(Res.string.settings_anim_speed_title)
    RevoSettingGroup {
        settingsRow(speed, selection.highlightTitle == speed) {
            AnimationSpeedSetting(it, options.speed) { value -> options.speed = value }
        }
    }
}

@Composable
private fun LayoutPreferences(
    state: StudioState,
    selection: SettingsSelection,
    onLayouts: () -> Unit,
    onShortcuts: () -> Unit,
    smallScreen: Boolean,
) {
    val presets = stringResource(Res.string.layout_presets)
    val shortcuts = stringResource(Res.string.shortcuts)
    val status = stringResource(Res.string.style_status)
    val left = stringResource(Res.string.theme_left_hand_mode_title)
    val options = state.appearance
    InterfaceScaleSettings(
        options.uiScale, options.fontScale, options.cornerScale,
        { options.uiScale = it }, { options.fontScale = it }, { options.cornerScale = it },
    )
    Spacer(Modifier.height(8.dp))
    WorkspacePreferences(
        mode = state.style.mode, scale = state.style.floating.scale,
        smallScreen = smallScreen,
        onSelect = { state.applyStyle(state.style.copy(mode = it)) },
        onConfigure = onLayouts, configureHint = stringResource(Res.string.style_floating_hint),
        onScale = { state.applyStyle(state.style.copy(floating = state.style.floating.copy(scale = it))) },
        onReset = state::resetLayout,
    )
    Spacer(Modifier.height(8.dp))
    RevoSettingGroup {
        settingsRow(presets, selection.highlightTitle == presets) {
            RevoSettingNavigation(title = it, icon = { Icon(Icons.Rounded.Dashboard, null) }, onClick = onLayouts)
        }
        settingsRow(status, selection.highlightTitle == status) {
            RevoSettingSwitch(
                title = it, icon = { Icon(Icons.Rounded.SpaceBar, null) }, checked = state.style.status,
                onCheckedChange = { value -> state.applyStyle(state.style.copy(status = value)) },
            )
        }
        if (state.style.mode == WorkspaceMode.ATTACHED) {
            settingsRow(left, selection.highlightTitle == left) {
                HandednessSetting(it, state.style.leftHand) { value ->
                    state.applyStyle(state.style.copy(leftHand = value))
                }
            }
        }
        settingsRow(shortcuts, selection.highlightTitle == shortcuts) {
            RevoSettingNavigation(title = it, icon = { Icon(Icons.Rounded.Keyboard, null) }, onClick = onShortcuts)
        }
    }
}

@Composable
private fun InputPreferences(state: StudioState, selection: SettingsSelection) {
    val pressure = stringResource(Res.string.simulate_pressure)
    val strength = stringResource(Res.string.simulate_strength)
    val smoothing = stringResource(Res.string.pressure_smoothing)
    SettingsSection(stringResource(Res.string.brush_sensor_pressure))
    RevoSettingGroup {
        settingsRow(pressure, selection.highlightTitle == pressure) {
            RevoSettingSwitch(
                title = it, checked = state.speedPressure, icon = { Icon(Icons.Rounded.Speed, null) },
                onCheckedChange = { value -> state.speedPressure = value },
            )
        }
        if (state.speedPressure) {
            settingsRow(strength, selection.highlightTitle == strength) {
                PressureSlider(it, state.speedPressureInfluence, .05f..1f) { value ->
                    state.speedPressureInfluence = value
                }
            }
        }
        settingsRow(smoothing, selection.highlightTitle == smoothing) {
            PressureSlider(it, state.pressureSmoothing, 0f..1f) { value -> state.pressureSmoothing = value }
        }
    }
}

@Composable
private fun PressureSlider(
    title: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit,
) {
    RevoSettingSlider(
        title = title, icon = { Icon(Icons.Rounded.Tune, null) },
        value = value, valueText = "${(value * 100).roundToInt()}%", valueRange = range, onValueChange = change,
    )
}
