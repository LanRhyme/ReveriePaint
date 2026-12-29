// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.LocalPageDismiss
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioFloatingLayout
import com.reverie.paint.studio.LoupeStyleSetting
import com.reverie.paint.studio.LoupeOffsetSetting
import com.reverie.paint.studio.paletteColor
import com.reverie.paint.studio.paletteHex
import com.reverie.paint.studio.resources.*
import com.reverie.paint.studio.home.SettingsSubPage.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val availablePages = setOf(GENERAL, THEME, LAYOUT, STYLUS, AUTHOR, ABOUT)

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
    initialPage: SettingsSubPage = MAIN,
    statistics: (@Composable () -> Unit)? = null,
    backups: SettingsBackupActions? = null,
    environment: SettingsEnvironment? = null,
    plugins: ResourcePackActions? = null,
    wallpaper: WallpaperActions? = null,
    version: String? = null,
    about: AboutData? = null,
    onSnapshotLimit: (Int) -> Unit = { state.autoSaveMaxSnapshots = it },
    referenceCache: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp && maxWidth > maxHeight
        val pages = buildSet {
            addAll(availablePages)
            if (statistics != null) add(STATISTICS)
            if (backups != null) add(SYNC)
            if (environment != null) add(PRIVACY)
            if (plugins != null) add(PLUGINS)
        }
        var current by remember {
            val start = initialPage.takeIf { it in pages }
            mutableStateOf(start ?: if (wide || state.reopenGeneralSettings) GENERAL else MAIN)
        }
        LaunchedEffect(state) { state.reopenGeneralSettings = false }
        val selection = remember { SettingsSelection() }
        val overlays = remember { mutableListOf<() -> Unit>() }
        val messages = remember { RevoSnackbarHostState() }
        val scope = rememberCoroutineScope()
        // Evaluate the whole window before splitting the directory and detail panes.
        val smallScreen = minOf(maxWidth, maxHeight) < 600.dp
        val page = if (wide && current == MAIN) GENERAL else current
        var developer by remember { mutableStateOf(false) }
        var editFloating by remember(page, state.style.mode) { mutableStateOf(false) }
        val developerItems = setOfNotNull(
            environment?.performanceHud?.let { stringResource(it.title) },
            stringResource(Res.string.settings_diagnostics_export),
            stringResource(Res.string.settings_env_device),
            stringResource(Res.string.settings_env_engine),
        )
        SettingsShell(
            page = page, selection = selection,
            version = version,
            onNavigate = {
                developer = it == PRIVACY && selection.pending?.title in developerItems
                current = it
            },
            twoPane = wide, onExit = onExit, showExit = showExit,
            summaryFor = {
                when (it) {
                    AUTHOR -> Res.string.settings_nav_author_sub
                    STATISTICS -> Res.string.settings_nav_stats_sub
                    else -> desktopPage(it).second
                }
            },
            searchRows = {
                desktopSearchRows(
                    state, onRecovery != null, pages, backups, wallpaper != null, about != null,
                    environment?.performanceHud,
                )
            },
            pages = pages,
            hostBackHandler = { back ->
                val handler: () -> Unit = when {
                    editFloating -> ({ editFloating = false })
                    developer -> ({ developer = false })
                    else -> back
                }
                val currentBack by rememberUpdatedState(handler)
                DisposableEffect(registerBack) {
                    registerBack?.invoke { (overlays.lastOrNull() ?: currentBack).invoke() }
                    onDispose { registerBack?.invoke(null) }
                }
            },
        ) { target, back, goBack ->
            if (target == PRIVACY && environment != null && developer) {
                SettingsDetailPage(
                    title = stringResource(Res.string.settings_developer_options),
                    subtitle = stringResource(Res.string.privacy_developer_summary),
                    showBackButton = true, compact = false, onBack = { developer = false },
                ) {
                    DeveloperPreferences(environment, stringResource(Res.string.privacy_diagnostics_summary))
                }
                return@SettingsShell
            }
            val (title, summary) = desktopPage(target)
            SettingsDetailPage(stringResource(title), stringResource(summary), back, false, goBack) {
                when (target) {
                    GENERAL, MAIN -> GeneralPreferences(state, onRecovery, onSnapshotLimit)
                    THEME -> AppearancePreferences(state, wallpaper)
                    LAYOUT -> LayoutPreferences(state, selection, onLayouts, onShortcuts, smallScreen) {
                        editFloating = true
                    }
                    STYLUS -> CompositionLocalProvider(LocalPageDismiss provides overlays) {
                        InputPreferences(state)
                    }
                    PLUGINS -> if (plugins != null) {
                        ResourcePackSettings(state, plugins) { scope.launch { messages.showSnackbar(it) } }
                    }
                    PRIVACY -> {
                        if (referenceCache != null) referenceCache() else {
                            val image = state.reference.image
                            val bytes = if (image == null) 0L else image.width.toLong() * image.height * 4
                            ReferenceCachePreferences(
                                size = if (bytes == 0L) "0 B" else "${(bytes + 1023) / 1024} KiB",
                                clearing = false, enabled = image != null && !state.reference.loading,
                                confirmation = stringResource(Res.string.privacy_reference_confirm),
                                clear = { state.reference.install("", null) },
                            )
                        }
                        DeveloperNavigation(stringResource(Res.string.privacy_developer_summary)) { developer = true }
                    }
                    AUTHOR -> AuthorSettingsContent(
                        state.authorProfiles, { state.authorProfiles = it },
                        notify = { scope.launch { messages.showSnackbar(it, durationMillis = 1800) } },
                    )
                    STATISTICS -> statistics?.invoke()
                    SYNC -> if (backups != null) {
                        PortableBackupPreferences(backups) { scope.launch { messages.showSnackbar(it) } }
                    }
                    ABOUT -> {
                        val hasKrita = state.kritaAvailable || environment?.bundledKrita == true
                        SettingsAbout(
                            version = version, about = about,
                            subtitle = stringResource(
                                if (hasKrita) Res.string.settings_about_sub
                                else Res.string.settings_license_summary,
                            ),
                        )
                        AppSystemPreferences(
                            platform = if (hasKrita) SettingsPlatform.KritaDesktop else SettingsPlatform.Desktop,
                            diagnostics = environment?.diagnostics, about = about,
                        )
                    }
                }
            }
        }
        if (editFloating) {
            StudioFloatingLayout(
                state.style.floating, { state.applyStyle(state.style.copy(floating = it)) }, { editFloating = false },
                canvasBackground = state.appearance.canvasBackground ?: RevoTheme.colors.bg,
            )
        }
        RevoSnackbarHost(messages, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

private fun desktopPage(page: SettingsSubPage): Pair<StringResource, StringResource> = when (page) {
    GENERAL, MAIN -> Res.string.settings_general to Res.string.settings_general_sub
    THEME -> Res.string.settings_theme to Res.string.settings_colors_summary
    LAYOUT -> Res.string.settings_layout to Res.string.settings_layout_sub
    STYLUS -> Res.string.settings_stylus to Res.string.settings_input_summary
    AUTHOR -> Res.string.author_settings_title to Res.string.author_settings_subtitle
    PLUGINS -> Res.string.plugin_manager_entry to Res.string.plugin_pack_summary
    PRIVACY -> Res.string.settings_privacy_advanced to Res.string.privacy_desktop_summary
    STATISTICS -> Res.string.stats_title to Res.string.stats_subtitle
    SYNC -> Res.string.settings_sync to Res.string.sync_portable_summary
    ABOUT -> Res.string.settings_about to Res.string.settings_license_summary
}

@Composable
private fun desktopSearchRows(
    state: StudioState, recovery: Boolean, pages: Set<SettingsSubPage>, backups: SettingsBackupActions?,
    wallpaper: Boolean, about: Boolean, performanceHud: PerformanceHudSetting?,
): List<SettingsSearchRow> {
    val rows = mutableListOf<SettingsSearchRow>()

    @Composable
    fun add(
        page: SettingsSubPage, title: StringResource, hint: StringResource? = null,
        section: StringResource? = null,
    ) {
        val (label, summary) = desktopPage(page)
        rows += SettingsSearchRow(
            page, stringResource(title), hint?.let { stringResource(it) }.orEmpty(),
            stringResource(section ?: summary), stringResource(label),
        )
    }

    val basic = Res.string.settings_category_basic
    if (state.changeLanguage != null) {
        add(GENERAL, Res.string.settings_language, Res.string.settings_language_sub, basic)
    }
    add(GENERAL, Res.string.layout_home_default_tab_title, Res.string.layout_home_default_tab_desc, basic)
    add(GENERAL, Res.string.settings_prompt_save_exit, Res.string.settings_prompt_save_desktop_sub, basic)
    if (recovery) {
        val auto = Res.string.settings_auto_save
        add(GENERAL, Res.string.settings_auto_save_enable, Res.string.settings_auto_save_enable_sub, auto)
        add(GENERAL, Res.string.settings_auto_save_interval, Res.string.settings_auto_save_interval_sub, auto)
        add(GENERAL, Res.string.settings_auto_save_max_snapshots, Res.string.settings_auto_save_max_snapshots_sub, auto)
        add(GENERAL, Res.string.settings_auto_save_toast, Res.string.settings_auto_save_toast_sub, auto)
        add(GENERAL, Res.string.settings_auto_save_history, Res.string.settings_auto_save_history_sub, auto)
    }
    val performance = Res.string.settings_category_storage_perf
    add(GENERAL, Res.string.settings_render_schedule_mode, Res.string.settings_render_schedule_mode_sub, performance)
    add(GENERAL, Res.string.settings_max_undo_steps, Res.string.settings_max_undo_steps_sub, performance)
    val appearance = Res.string.theme_category_color_appearance
    add(THEME, Res.string.theme_color_mode_title, Res.string.theme_color_mode_summary, appearance)
    add(THEME, Res.string.theme_contrast_title, Res.string.theme_contrast_summary, appearance)
    add(THEME, Res.string.theme_style_title, section = appearance)
    add(THEME, Res.string.theme_accent_palette, Res.string.theme_accent_desc, appearance)
    add(THEME, Res.string.theme_canvas_bg_title, Res.string.theme_canvas_bg_desc, appearance)
    if (wallpaper) {
        val background = Res.string.theme_home_bg_category
        add(THEME, Res.string.theme_home_bg_title, Res.string.theme_home_bg_desc, background)
        add(THEME, Res.string.theme_home_bg_opacity, Res.string.theme_home_bg_opacity_desc, background)
        add(THEME, Res.string.theme_home_bg_blur, Res.string.theme_home_bg_blur_desc, background)
        add(THEME, Res.string.theme_home_bg_scale_mode, section = background)
        add(THEME, Res.string.theme_home_bg_mask, Res.string.theme_home_bg_mask_desc, background)
    }
    val effects = Res.string.theme_category_effects
    add(THEME, Res.string.theme_blur_title, Res.string.theme_blur_desktop_desc, effects)
    add(THEME, Res.string.theme_canvas_wave_title, Res.string.theme_canvas_wave_desktop_desc, effects)
    add(THEME, Res.string.settings_anim_speed_title, Res.string.settings_anim_speed_desc, effects)
    add(THEME, Res.string.theme_home_shader_title, Res.string.theme_home_shader_desc, effects)
    add(THEME, Res.string.theme_home_shader_preset_title, section = effects)
    add(
        THEME, Res.string.theme_home_shader_follow_artwork_title,
        Res.string.theme_home_shader_follow_artwork_desc, effects,
    )
    val canvas = Res.string.layout_category_canvas
    add(LAYOUT, Res.string.settings_fit_canvas_to_edges, Res.string.settings_fit_canvas_to_edges_desc, canvas)
    add(LAYOUT, Res.string.theme_canvas_grid_title, Res.string.theme_canvas_grid_desc, canvas)
    add(LAYOUT, Res.string.theme_canvas_grid_opacity, Res.string.theme_canvas_grid_opacity_desc, canvas)
    add(LAYOUT, Res.string.theme_canvas_grid_size, Res.string.theme_canvas_grid_size_desc, canvas)
    val panels = Res.string.theme_category_panels_scale
    add(LAYOUT, Res.string.layout_app_ui_scale_title, Res.string.layout_app_ui_scale_desc, panels)
    add(LAYOUT, Res.string.layout_app_font_scale_title, Res.string.layout_app_font_scale_desc, panels)
    add(LAYOUT, Res.string.theme_opacity_main_panel, Res.string.theme_opacity_main_panel_desc, panels)
    add(LAYOUT, Res.string.theme_opacity_floating_panel, Res.string.theme_opacity_floating_panel_desc, panels)
    add(LAYOUT, Res.string.theme_ui_scale_title, Res.string.theme_ui_scale_desc, panels)
    add(LAYOUT, Res.string.theme_quick_slider_height_title, Res.string.theme_quick_slider_height_desc, panels)
    add(LAYOUT, Res.string.layout_quick_slider_style_title, Res.string.layout_quick_slider_style_desc, panels)
    add(LAYOUT, Res.string.theme_corner_scale_title, Res.string.theme_corner_scale_desc, panels)
    val workspace = Res.string.theme_category_workspace_layout
    add(LAYOUT, Res.string.settings_layer_row_height, section = workspace)
    add(LAYOUT, Res.string.theme_selection_mask_opacity_title, Res.string.theme_selection_mask_opacity_desc, workspace)
    // In other modes the three rows are collapsed. Guide the user to the radio row without changing layouts.
    val floating = state.style.mode == WorkspaceMode.FLOATING
    val anchor = if (floating) workspace else Res.string.theme_layout_floating
    val hint = if (floating) null else Res.string.settings_enable_floating_hint
    add(LAYOUT, Res.string.panel_dock_dialog_title, hint ?: Res.string.panel_dock_dialog_tip, anchor)
    add(LAYOUT, Res.string.panel_dock_scale_title, hint ?: Res.string.panel_dock_scale_desc, anchor)
    add(LAYOUT, Res.string.panel_dock_reset, hint, anchor)
    add(LAYOUT, Res.string.theme_layout_docked, Res.string.theme_layout_docked_desc, workspace)
    add(LAYOUT, Res.string.theme_layout_floating, Res.string.theme_layout_floating_desc, workspace)
    add(LAYOUT, Res.string.theme_layout_studio, Res.string.theme_layout_studio_desc, workspace)
    add(LAYOUT, Res.string.layout_presets, section = workspace)
    add(LAYOUT, Res.string.shortcuts, section = workspace)
    add(LAYOUT, Res.string.settings_undo_toast, section = workspace)
    add(LAYOUT, Res.string.settings_undo_scrub_bar_title, Res.string.settings_undo_scrub_bar_desc, workspace)
    add(LAYOUT, Res.string.style_status, section = workspace)
    add(
        LAYOUT, Res.string.settings_layer_header_inherit_alpha_title,
        Res.string.settings_layer_header_inherit_alpha_desc, workspace,
    )
    if (state.style.mode == WorkspaceMode.ATTACHED) {
        add(LAYOUT, Res.string.theme_left_hand_mode_title, Res.string.theme_left_hand_mode_desc, workspace)
    }
    val touch = Res.string.settings_group_touch_stylus
    add(STYLUS, Res.string.settings_pen_mode, Res.string.stylus_pen_mode_desc, touch)
    add(
        STYLUS, Res.string.settings_pen_mode_single_finger_pan_title,
        Res.string.settings_pen_mode_single_finger_pan_desc, touch,
    )
    val simulation = Res.string.setting_speed_simulated_pressure_title
    add(STYLUS, simulation, Res.string.setting_speed_simulated_pressure_desc, simulation)
    add(
        STYLUS, Res.string.setting_speed_pressure_influence_title,
        Res.string.setting_speed_pressure_influence_desc, simulation,
    )
    add(
        STYLUS, Res.string.setting_speed_pressure_finger_only_title,
        Res.string.setting_speed_pressure_finger_only_desc, simulation,
    )
    val cursor = Res.string.stylus_category_cursor
    add(STYLUS, Res.string.stylus_brush_cursor, Res.string.stylus_brush_cursor_desc, cursor)
    add(STYLUS, Res.string.stylus_eraser_cursor, Res.string.stylus_eraser_cursor_desc, cursor)
    add(STYLUS, Res.string.stylus_cursor_style, Res.string.stylus_cursor_style_desc, cursor)
    add(STYLUS, Res.string.stylus_cursor_outline_actual_size, Res.string.stylus_cursor_outline_actual_size_desc, cursor)
    add(STYLUS, Res.string.settings_eyedropper_style_title, Res.string.settings_eyedropper_style_centered_desc, cursor)
    add(STYLUS, Res.string.settings_eyedropper_offset_title, Res.string.settings_eyedropper_offset_desc, cursor)
    val response = Res.string.stylus_curve_title
    add(STYLUS, Res.string.stylus_curve_mapping, Res.string.stylus_curve_mapping_desc, response)
    add(STYLUS, Res.string.stylus_curve_edit_btn, Res.string.stylus_curve_editor_hint, Res.string.stylus_curve_mapping)
    add(STYLUS, Res.string.stylus_pressure_smoothing_title, Res.string.stylus_pressure_smoothing_desc, response)
    add(AUTHOR, Res.string.author_switch_title, Res.string.author_switch_summary, Res.string.author_category_enable)
    val info = Res.string.author_category_info
    val contact = Res.string.author_category_contact
    val copyright = Res.string.author_category_copyright
    add(AUTHOR, info, section = info)
    add(AUTHOR, Res.string.author_field_full_name, section = info)
    add(AUTHOR, Res.string.author_field_nickname, section = info)
    add(AUTHOR, Res.string.author_field_organization, section = info)
    add(AUTHOR, contact, section = contact)
    add(AUTHOR, Res.string.author_field_email, section = contact)
    add(AUTHOR, Res.string.author_field_website, section = contact)
    add(AUTHOR, copyright, section = copyright)
    add(AUTHOR, Res.string.author_field_copyright, section = copyright)
    if (PLUGINS in pages) add(PLUGINS, Res.string.plugin_import, Res.string.plugin_pack_summary)
    if (PRIVACY in pages) {
        val runtime = Res.string.settings_category_environment
        add(PRIVACY, Res.string.reference_cache_clear, section = Res.string.reference_cache_title)
        add(PRIVACY, Res.string.settings_developer_options, Res.string.privacy_developer_summary)
        performanceHud?.let { add(PRIVACY, it.title, it.summary, Res.string.settings_category_diagnostics_tools) }
        add(PRIVACY, Res.string.settings_diagnostics_export, Res.string.privacy_diagnostics_summary)
        add(PRIVACY, Res.string.settings_env_device, section = runtime)
        add(PRIVACY, Res.string.settings_env_engine, section = runtime)
    }
    if (SYNC in pages) {
        if (backups?.connect != null) {
            add(SYNC, Res.string.sync_connect_entry, Res.string.sync_portable_summary, Res.string.sync_category_server)
            add(SYNC, Res.string.sync_category_backup, Res.string.sync_session_info)
            add(SYNC, Res.string.sync_category_scopes, Res.string.sync_portable_summary)
        }
        val backup = Res.string.sync_category_local_backup
        if (backups?.schedule != null) {
            add(SYNC, Res.string.backup_directory_title, Res.string.backup_directory_hint, backup)
            add(SYNC, Res.string.backup_schedule_title, Res.string.backup_schedule_desktop, backup)
        }
        add(SYNC, Res.string.backup_export_title, Res.string.backup_export_summary, backup)
        add(SYNC, Res.string.backup_restore_title, Res.string.backup_portable_summary, backup)
    }
    if (STATISTICS in pages) {
        val overview = Res.string.stats_category_overview
        val calendar = Res.string.stats_heatmap_title
        val favorites = Res.string.stats_category_preferences
        add(STATISTICS, Res.string.settings_creation_stats, Res.string.settings_nav_stats_sub, overview)
        add(STATISTICS, overview, section = overview)
        add(STATISTICS, calendar, Res.string.stats_heatmap_sub, calendar)
        add(STATISTICS, favorites, section = favorites)
        add(STATISTICS, Res.string.stats_top_aspect_ratios, section = favorites)
        add(STATISTICS, Res.string.stats_top_brushes, section = favorites)
        add(STATISTICS, Res.string.stats_reset_title, Res.string.stats_reset_summary)
    }
    val community = Res.string.settings_group_project_community
    val system = Res.string.settings_group_app_system
    add(ABOUT, Res.string.settings_website, Res.string.settings_website_sub, community)
    if (about) {
        add(ABOUT, Res.string.settings_contributors, Res.string.settings_contributors_sub, community)
        add(ABOUT, Res.string.settings_sponsors, Res.string.settings_sponsors_sub, community)
        add(ABOUT, Res.string.settings_changelog_title, Res.string.settings_changelog_sub, system)
    }
    add(ABOUT, Res.string.settings_licenses, Res.string.settings_licenses_sub, system)
    add(ABOUT, Res.string.settings_disclaimer, Res.string.settings_disclaimer_sub, system)
    if (PRIVACY in pages) add(ABOUT, Res.string.settings_export_log, Res.string.privacy_diagnostics_summary, system)
    add(ABOUT, Res.string.settings_intro_title, Res.string.about_desktop_description)
    return rows
}

@Composable
private fun GeneralPreferences(state: StudioState, onRecovery: (() -> Unit)?, onSnapshotLimit: (Int) -> Unit) {
    BasicPreferences(
        language = state.appLanguage, homeEntry = state.homeEntry, promptSaveOnExit = state.promptSaveOnExit,
        onLanguage = state.changeLanguage?.let { change ->
            { code: String ->
                state.reopenGeneralSettings = true
                change(code)
            }
        },
        onHomeEntry = { state.homeEntry = it },
        onPromptSaveOnExit = { state.promptSaveOnExit = it },
        saveSummary = stringResource(Res.string.settings_prompt_save_desktop_sub),
    )
    if (onRecovery != null) {
        AutoSavePreferences(
            enabled = state.autoSaveEnabled,
            minutes = state.autoSaveIntervalMinutes,
            onEnabled = { state.autoSaveEnabled = it },
            onInterval = { state.autoSaveIntervalMinutes = it },
            onHistory = onRecovery,
            maxSnapshots = state.autoSaveMaxSnapshots,
            onMaxSnapshots = onSnapshotLimit,
            toast = state.autoSaveToastEnabled,
            onToast = { state.autoSaveToastEnabled = it },
            info = stringResource(Res.string.settings_auto_save_recovery_info),
        )
    }
    PerformancePreferences(
        schedule = state.renderScheduleMode, onSchedule = { state.renderScheduleMode = it },
        maxUndoSteps = state.maxUndoSteps, onMaxUndoSteps = { state.maxUndoSteps = it },
    )
}

@Composable
private fun AppearancePreferences(
    state: StudioState, wallpaper: WallpaperActions?,
) {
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
    if (wallpaper != null) {
        WallpaperSettings(
            wallpaper.image, options.wallpaper, { options.wallpaper = it }, wallpaper.choose, wallpaper.clear,
        )
    }
    ThemeEffects(
        speed = options.speed, onSpeed = { options.speed = it },
        blur = options.blurBackground, onBlur = { options.blurBackground = it },
        blurSummary = stringResource(Res.string.theme_blur_desktop_desc),
        wave = options.canvasOpenWaveEnabled, waveSupported = true, onWave = { options.canvasOpenWaveEnabled = it },
        waveSummary = stringResource(Res.string.theme_canvas_wave_desktop_desc),
        shader = options.homeShaderEnabled,
        onShader = {
            options.homeShaderUserForced = it
            options.homeShaderEnabled = it
        },
        preset = options.homeShaderPreset, onPreset = { options.homeShaderPreset = it },
        followArtwork = options.homeShaderFollowArtwork, onFollowArtwork = { options.homeShaderFollowArtwork = it },
    )
}

@Composable
private fun LayoutPreferences(
    state: StudioState,
    selection: SettingsSelection,
    onLayouts: () -> Unit,
    onShortcuts: () -> Unit,
    smallScreen: Boolean,
    onConfigure: () -> Unit,
) {
    val presets = stringResource(Res.string.layout_presets)
    val shortcuts = stringResource(Res.string.shortcuts)
    val status = stringResource(Res.string.style_status)
    val layerHeader = stringResource(Res.string.settings_layer_header_inherit_alpha_title)
    val historyToast = stringResource(Res.string.settings_undo_toast)
    val historyBar = stringResource(Res.string.settings_undo_scrub_bar_title)
    val options = state.appearance
    CanvasGridSettings(state.appearance)
    Spacer(Modifier.height(8.dp))
    PaintingScaleSettings(
        options.uiScale, options.fontScale, options.cornerScale,
        { options.uiScale = it }, { options.fontScale = it }, { options.cornerScale = it },
        options.panels, { options.panels = it },
    )
    Spacer(Modifier.height(8.dp))
    WorkspacePreferences(
        mode = state.style.mode, scale = state.style.floating.scale,
        smallScreen = smallScreen,
        onSelect = { state.applyStyle(state.style.selectMode(it)) },
        // A collapsing card can still receive input during the layout transition.
        onConfigure = { if (state.style.mode == WorkspaceMode.FLOATING) onConfigure() },
        onScale = {
            val style = state.style
            if (style.mode == WorkspaceMode.FLOATING) {
                state.applyStyle(style.copy(floating = style.floating.copy(scale = it)))
            }
        },
        onReset = {
            val style = state.style
            if (style.mode == WorkspaceMode.FLOATING) state.applyStyle(style.resetFloating())
        },
    )
    Spacer(Modifier.height(8.dp))
    PaintingPreferenceGroup(
        options.layerHeight, { options.layerHeight = it },
        state.style.leftHand, { state.applyStyle(state.style.copy(leftHand = it)) },
        options.selectionMaskOpacity, { options.selectionMaskOpacity = it },
        showHandedness = state.style.mode == WorkspaceMode.ATTACHED,
    ) {
        settingsRow(presets, selection.highlightTitle == presets) {
            RevoSettingNavigation(title = it, icon = { Icon(Icons.Rounded.Dashboard, null) }, onClick = onLayouts)
        }
        settingsRow(status, selection.highlightTitle == status) {
            RevoSettingSwitch(
                title = it, icon = { Icon(Icons.Rounded.SpaceBar, null) }, checked = state.style.status,
                onCheckedChange = { value -> state.applyStyle(state.style.copy(status = value)) },
            )
        }
        settingsRow(layerHeader, selection.highlightTitle == layerHeader) {
            RevoSettingSwitch(
                title = it, icon = { Icon(Icons.Rounded.Layers, null) },
                summary = stringResource(Res.string.settings_layer_header_inherit_alpha_desc),
                checked = state.layerHeaderInheritAlpha,
                onCheckedChange = { enabled -> state.layerHeaderInheritAlpha = enabled },
            )
        }
        settingsRow(historyToast, selection.highlightTitle == historyToast) {
            RevoSettingSwitch(
                title = it, icon = { Icon(Icons.Rounded.Notifications, null) },
                checked = state.history.toastEnabled,
                onCheckedChange = { enabled -> state.history.toastEnabled = enabled },
            )
        }
        settingsRow(historyBar, selection.highlightTitle == historyBar) {
            RevoSettingSwitch(
                title = it, icon = { Icon(Icons.Rounded.History, null) },
                summary = stringResource(Res.string.settings_undo_scrub_bar_desc),
                checked = state.history.barEnabled,
                onCheckedChange = state.history::updateBarEnabled,
            )
        }
        settingsRow(shortcuts, selection.highlightTitle == shortcuts) {
            RevoSettingNavigation(title = it, icon = { Icon(Icons.Rounded.Keyboard, null) }, onClick = onShortcuts)
        }
    }
}

@Composable
private fun InputPreferences(state: StudioState) {
    SettingsSection(stringResource(Res.string.settings_group_touch_stylus))
    StylusTouchSettings(
        penMode = state.penOnlyMode, onPenMode = { state.penOnlyMode = it },
        singleFingerPan = state.penModeSingleFingerPanEnabled,
        onSingleFingerPan = { state.penModeSingleFingerPanEnabled = it },
    )
    // Keep the list behind the dialog at its original height. Collapsing the details
    // would clamp the scroll position even if the user turns simulation back on.
    var simulationAtOpen by remember(state) { mutableStateOf<Boolean?>(null) }
    SimulatedPressureSettings(
        enabled = simulationAtOpen ?: state.speedPressure, influence = state.speedPressureInfluence,
        fingerOnly = state.speedPressureFingerOnly,
        onEnabled = { state.speedPressure = it }, onInfluence = { state.speedPressureInfluence = it },
        onFingerOnly = { state.speedPressureFingerOnly = it },
    )
    with(state.appearance) {
        CursorSettings(
            cursor,
            onBrushMode = { cursor = cursor.copy(brushMode = it) },
            onEraserMode = { cursor = cursor.copy(eraserMode = it) },
            onStyle = { cursor = cursor.copy(style = it) },
            onReflectSize = { cursor = cursor.copy(reflectSize = it) },
            supportsOutline = true,
        )
    }
    val sampler = state.sampling
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val style = stringResource(Res.string.settings_eyedropper_style_title)
    val offset = stringResource(Res.string.settings_eyedropper_offset_title)
    RevoSettingGroup {
        settingsRow(style, highlight == style) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                LoupeStyleSetting(sampler.loupe) { sampler.loupe = it }
            }
        }
        settingsRow(offset, highlight == offset) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                LoupeOffsetSetting(sampler.offset) { sampler.offset = it }
            }
        }
    }
    PressureResponseSettings(state.pressureSmoothing, { state.pressureSmoothing = it }) {
        val curve = state.pressureCurve
        GlobalPressureCurveSettings(
            curve.points, curve.preset, curve::select, curve::edit,
            test = PressureTestSettings(
                state.speedPressure, state.speedPressureInfluence, state.pressureSmoothing,
                fingerOnly = state.speedPressureFingerOnly, source = state.speedPressureSource,
            ) { state.speedPressure = it },
            onEditorVisibilityChange = { visible -> simulationAtOpen = if (visible) state.speedPressure else null },
        )
    }
}
