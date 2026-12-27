/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.annotation.StringRes
import com.reverie.paint.R

internal data class SettingsSearchEntry(
    @param:StringRes val titleRes: Int,
    @param:StringRes val summaryRes: Int?,
    @param:StringRes val sectionRes: Int,
    val subPage: SettingsSubPage,
)

// 设置搜索索引: 新增设置项时在这里补一条, 否则搜不到
internal fun settingsSearchIndex(telemetryConfigured: Boolean): List<SettingsSearchEntry> = listOf(
    // 通用
    e(R.string.settings_language, R.string.settings_language_sub, R.string.settings_category_basic, SettingsSubPage.GENERAL),
    e(R.string.layout_home_default_tab_title, R.string.layout_home_default_tab_desc, R.string.settings_category_basic, SettingsSubPage.GENERAL),
    e(R.string.settings_prompt_save_exit, R.string.settings_prompt_save_exit_sub, R.string.settings_category_basic, SettingsSubPage.GENERAL),
    e(R.string.settings_auto_save_enable, R.string.settings_auto_save_enable_sub, R.string.settings_auto_save, SettingsSubPage.GENERAL),
    e(R.string.settings_auto_save_interval, R.string.settings_auto_save_interval_sub, R.string.settings_auto_save, SettingsSubPage.GENERAL),
    e(R.string.settings_auto_save_max_snapshots, R.string.settings_auto_save_max_snapshots_sub, R.string.settings_auto_save, SettingsSubPage.GENERAL),
    e(R.string.settings_auto_save_toast, R.string.settings_auto_save_toast_sub, R.string.settings_auto_save, SettingsSubPage.GENERAL),
    e(R.string.settings_auto_save_history, R.string.settings_auto_save_history_sub, R.string.settings_auto_save, SettingsSubPage.GENERAL),
    e(R.string.settings_timelapse_enable, R.string.settings_timelapse_enable_sub, R.string.settings_category_timelapse, SettingsSubPage.GENERAL),
    e(R.string.settings_timelapse_resolution, R.string.settings_timelapse_resolution_sub, R.string.settings_category_timelapse, SettingsSubPage.GENERAL),
    e(R.string.settings_timelapse_quality, R.string.settings_timelapse_quality_sub, R.string.settings_category_timelapse, SettingsSubPage.GENERAL),
    e(R.string.settings_timelapse_min_interval, R.string.settings_timelapse_min_interval_sub, R.string.settings_category_timelapse, SettingsSubPage.GENERAL),
    e(R.string.settings_timelapse_max_frames, R.string.settings_timelapse_max_frames_sub, R.string.settings_category_timelapse, SettingsSubPage.GENERAL),
    e(
        R.string.settings_render_schedule_mode, R.string.settings_render_schedule_mode_sub,
        R.string.settings_category_storage_perf, SettingsSubPage.GENERAL,
    ),
    e(R.string.settings_max_undo_steps, R.string.settings_max_undo_steps_sub, R.string.settings_category_storage_perf, SettingsSubPage.GENERAL),

    // 主题
    e(R.string.theme_color_mode_title, R.string.theme_color_mode_summary, R.string.theme_category_color_appearance, SettingsSubPage.THEME),
    e(R.string.theme_contrast_title, R.string.theme_contrast_summary, R.string.theme_category_color_appearance, SettingsSubPage.THEME),
    e(R.string.theme_style_title, null, R.string.theme_category_color_appearance, SettingsSubPage.THEME),
    e(R.string.theme_monet_title, null, R.string.theme_category_color_appearance, SettingsSubPage.THEME),
    e(R.string.theme_canvas_bg_title, R.string.theme_canvas_bg_desc, R.string.theme_category_color_appearance, SettingsSubPage.THEME),
    e(R.string.theme_accent_palette, R.string.theme_accent_desc, R.string.theme_category_color_appearance, SettingsSubPage.THEME),
    e(
        R.string.settings_fit_canvas_to_edges,
        R.string.settings_fit_canvas_to_edges_desc,
        R.string.layout_category_canvas,
        SettingsSubPage.LAYOUT,
    ),
    e(R.string.theme_canvas_grid_title, R.string.theme_canvas_grid_desc, R.string.layout_category_canvas, SettingsSubPage.LAYOUT),
    e(R.string.theme_canvas_grid_opacity, R.string.theme_canvas_grid_opacity_desc, R.string.layout_category_canvas, SettingsSubPage.LAYOUT),
    e(R.string.theme_canvas_grid_size, R.string.theme_canvas_grid_size_desc, R.string.layout_category_canvas, SettingsSubPage.LAYOUT),
    e(R.string.theme_home_bg_title, R.string.theme_home_bg_desc, R.string.theme_home_bg_category, SettingsSubPage.THEME),
    e(R.string.theme_home_bg_opacity, R.string.theme_home_bg_opacity_desc, R.string.theme_home_bg_category, SettingsSubPage.THEME),
    e(R.string.theme_home_bg_blur, R.string.theme_home_bg_blur_desc, R.string.theme_home_bg_category, SettingsSubPage.THEME),
    e(R.string.theme_home_bg_scale_mode, null, R.string.theme_home_bg_category, SettingsSubPage.THEME),
    e(R.string.theme_home_bg_mask, R.string.theme_home_bg_mask_desc, R.string.theme_home_bg_category, SettingsSubPage.THEME),
    e(R.string.theme_blur_title, null, R.string.theme_category_effects, SettingsSubPage.THEME),
    e(R.string.theme_canvas_wave_title, null, R.string.theme_category_effects, SettingsSubPage.THEME),
    e(R.string.settings_anim_speed_title, R.string.settings_anim_speed_desc, R.string.theme_category_effects, SettingsSubPage.THEME),
    e(
        R.string.holiday_effects, R.string.holiday_effects_summary,
        R.string.theme_category_effects, SettingsSubPage.THEME,
    ),
    e(R.string.theme_home_shader_title, R.string.theme_home_shader_desc, R.string.theme_category_effects, SettingsSubPage.THEME),
    e(R.string.theme_home_shader_preset_title, null, R.string.theme_category_effects, SettingsSubPage.THEME),
    e(R.string.theme_home_shader_follow_artwork_title, R.string.theme_home_shader_follow_artwork_desc, R.string.theme_category_effects, SettingsSubPage.THEME),
    e(R.string.layout_app_ui_scale_title, R.string.layout_app_ui_scale_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.layout_app_font_scale_title, R.string.layout_app_font_scale_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.theme_opacity_main_panel, R.string.theme_opacity_main_panel_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.theme_opacity_floating_panel, R.string.theme_opacity_floating_panel_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.theme_ui_scale_title, R.string.theme_ui_scale_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.theme_quick_slider_height_title, R.string.theme_quick_slider_height_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.layout_quick_slider_style_title, R.string.layout_quick_slider_style_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.theme_corner_scale_title, R.string.theme_corner_scale_desc, R.string.theme_category_panels_scale, SettingsSubPage.LAYOUT),
    e(R.string.theme_layout_docked, R.string.theme_layout_docked_desc, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.theme_layout_floating, R.string.theme_layout_floating_desc, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.theme_layout_studio, R.string.theme_layout_studio_desc, R.string.theme_category_workspace_layout,
        SettingsSubPage.LAYOUT),
    e(R.string.panel_dock_dialog_title, R.string.panel_dock_dialog_tip, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.panel_dock_scale_title, R.string.panel_dock_scale_desc, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.panel_dock_reset, null, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.settings_layer_row_height, null, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.theme_left_hand_mode_title, R.string.theme_left_hand_mode_desc, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),
    e(R.string.theme_selection_mask_opacity_title, R.string.theme_selection_mask_opacity_desc, R.string.theme_category_workspace_layout, SettingsSubPage.LAYOUT),

    // 手写笔
    e(R.string.stylus_generic_title, R.string.stylus_generic_features, R.string.physical_keys, SettingsSubPage.STYLUS),
    e(R.string.volume_keys, R.string.volume_keys_desc, R.string.physical_keys, SettingsSubPage.STYLUS),
    e(R.string.settings_pen_mode, R.string.stylus_pen_mode_desc, R.string.stylus_category_touch_prediction, SettingsSubPage.STYLUS),
    e(R.string.settings_pen_mode_single_finger_pan_title, R.string.settings_pen_mode_single_finger_pan_desc, R.string.stylus_category_touch_prediction, SettingsSubPage.STYLUS),
    e(R.string.stylus_prediction_title, R.string.stylus_prediction_desc, R.string.stylus_category_touch_prediction, SettingsSubPage.STYLUS),
    e(R.string.setting_speed_simulated_pressure_title, R.string.setting_speed_simulated_pressure_desc, R.string.setting_speed_simulated_pressure_title, SettingsSubPage.STYLUS),
    e(R.string.setting_speed_pressure_influence_title, R.string.setting_speed_pressure_influence_desc, R.string.setting_speed_simulated_pressure_title, SettingsSubPage.STYLUS),
    e(R.string.setting_speed_pressure_finger_only_title, R.string.setting_speed_pressure_finger_only_desc, R.string.setting_speed_simulated_pressure_title, SettingsSubPage.STYLUS),
    e(R.string.stylus_brush_cursor, R.string.stylus_brush_cursor_desc, R.string.stylus_category_cursor, SettingsSubPage.STYLUS),
    e(R.string.stylus_eraser_cursor, R.string.stylus_eraser_cursor_desc, R.string.stylus_category_cursor, SettingsSubPage.STYLUS),
    e(R.string.stylus_cursor_style, R.string.stylus_cursor_style_desc, R.string.stylus_category_cursor, SettingsSubPage.STYLUS),
    e(R.string.stylus_cursor_outline_actual_size, R.string.stylus_cursor_outline_actual_size_desc, R.string.stylus_category_cursor, SettingsSubPage.STYLUS),
    e(R.string.stylus_tip_offset_row_title, R.string.stylus_tip_offset_row_summary, R.string.stylus_category_cursor, SettingsSubPage.STYLUS),
    e(R.string.stylus_sound_paper, R.string.stylus_sound_paper_desc, R.string.stylus_sound_title, SettingsSubPage.STYLUS),
    e(R.string.stylus_sound_type, R.string.stylus_sound_type_desc, R.string.stylus_sound_title, SettingsSubPage.STYLUS),
    e(R.string.stylus_sound_volume, R.string.stylus_sound_volume_desc, R.string.stylus_sound_title, SettingsSubPage.STYLUS),
    e(R.string.stylus_curve_title, null, R.string.stylus_curve_title, SettingsSubPage.STYLUS),
    e(R.string.stylus_brand_devices, null, R.string.stylus_brand_devices, SettingsSubPage.STYLUS),

    // 插件管理
    e(
        R.string.plugin_manager_entry,
        R.string.plugin_manager_entry_desc,
        R.string.plugin_manager_entry,
        SettingsSubPage.PLUGINS,
    ),

    // 隐私与高级
    e(R.string.reference_cache_title, null, R.string.reference_cache_title, SettingsSubPage.PRIVACY),
    e(
        R.string.settings_telemetry_title,
        R.string.settings_telemetry_sub,
        R.string.settings_category_privacy,
        SettingsSubPage.PRIVACY,
    ),
    e(R.string.reference_cache_clear, null, R.string.reference_cache_title, SettingsSubPage.PRIVACY),
    e(
        R.string.settings_developer_options,
        R.string.settings_developer_options_sub,
        R.string.settings_category_advanced,
        SettingsSubPage.PRIVACY,
    ),

    // 作者
    e(R.string.author_switch_title, R.string.author_switch_summary, R.string.author_category_enable, SettingsSubPage.AUTHOR),
    e(R.string.author_category_info, null, R.string.author_category_info, SettingsSubPage.AUTHOR),
    e(R.string.author_field_full_name, null, R.string.author_category_info, SettingsSubPage.AUTHOR),
    e(R.string.author_field_nickname, null, R.string.author_category_info, SettingsSubPage.AUTHOR),
    e(R.string.author_field_organization, null, R.string.author_category_info, SettingsSubPage.AUTHOR),
    e(R.string.author_category_contact, null, R.string.author_category_contact, SettingsSubPage.AUTHOR),
    e(R.string.author_field_email, null, R.string.author_category_contact, SettingsSubPage.AUTHOR),
    e(R.string.author_field_website, null, R.string.author_category_contact, SettingsSubPage.AUTHOR),
    e(R.string.author_category_copyright, null, R.string.author_category_copyright, SettingsSubPage.AUTHOR),
    e(R.string.author_field_copyright, null, R.string.author_category_copyright, SettingsSubPage.AUTHOR),

    // 创作统计
    e(R.string.stats_category_overview, null, R.string.stats_category_overview, SettingsSubPage.STATISTICS),
    e(R.string.stats_heatmap_title, null, R.string.stats_heatmap_title, SettingsSubPage.STATISTICS),
    e(R.string.stats_category_preferences, null, R.string.stats_category_preferences, SettingsSubPage.STATISTICS),
    e(R.string.stats_pin_widget_title, null, R.string.stats_pin_widget_title, SettingsSubPage.STATISTICS),
    e(R.string.stats_reset_title, null, R.string.stats_reset_title, SettingsSubPage.STATISTICS),

    // 同步与备份
    e(R.string.sync_field_server, null, R.string.sync_category_server, SettingsSubPage.SYNC),
    e(R.string.sync_field_folder, null, R.string.sync_category_server, SettingsSubPage.SYNC),
    e(R.string.sync_field_username, null, R.string.sync_category_server, SettingsSubPage.SYNC),
    e(R.string.sync_field_password, null, R.string.sync_category_server, SettingsSubPage.SYNC),
    e(R.string.sync_connect_entry, null, R.string.sync_category_server, SettingsSubPage.SYNC),
    e(R.string.sync_trust_self_signed, R.string.sync_trust_self_signed_summary, R.string.sync_category_security, SettingsSubPage.SYNC),
    e(R.string.sync_auto_backup, R.string.sync_auto_backup_summary, R.string.sync_category_backup, SettingsSubPage.SYNC),
    e(R.string.sync_wifi_only, R.string.sync_wifi_only_summary, R.string.sync_category_backup, SettingsSubPage.SYNC),
    e(R.string.sync_on_exit, R.string.sync_on_exit_summary, R.string.sync_category_backup, SettingsSubPage.SYNC),
    e(R.string.sync_periodic_backup, R.string.sync_periodic_backup_summary, R.string.sync_category_backup, SettingsSubPage.SYNC),
    e(R.string.backup_directory_title, null, R.string.sync_category_local_backup, SettingsSubPage.SYNC),
    e(R.string.backup_schedule_title, null, R.string.sync_category_local_backup, SettingsSubPage.SYNC),
    e(R.string.backup_export_title, R.string.backup_export_summary, R.string.sync_category_local_backup, SettingsSubPage.SYNC),
    e(R.string.backup_restore_title, R.string.backup_restore_summary, R.string.sync_category_local_backup, SettingsSubPage.SYNC),

    // 关于
    e(R.string.settings_website, R.string.settings_website_sub, R.string.settings_group_project_community, SettingsSubPage.ABOUT),
    e(R.string.settings_contributors, R.string.settings_contributors_sub, R.string.settings_group_project_community, SettingsSubPage.ABOUT),
    e(R.string.settings_sponsors, R.string.settings_sponsors_sub, R.string.settings_group_project_community, SettingsSubPage.ABOUT),
    e(R.string.settings_version_title, null, R.string.settings_group_app_system, SettingsSubPage.ABOUT),
    e(R.string.settings_changelog_title, R.string.settings_changelog_sub, R.string.settings_group_app_system, SettingsSubPage.ABOUT),
    e(R.string.settings_auto_check_update, R.string.settings_auto_check_update_sub, R.string.settings_group_app_system, SettingsSubPage.ABOUT),
    e(R.string.settings_licenses, R.string.settings_licenses_sub, R.string.settings_group_app_system, SettingsSubPage.ABOUT),
    e(R.string.settings_disclaimer, R.string.settings_disclaimer_sub, R.string.settings_group_app_system, SettingsSubPage.ABOUT),
    e(R.string.settings_export_log, R.string.settings_export_log_sub, R.string.settings_group_app_system, SettingsSubPage.ABOUT),
).filter { telemetryConfigured || it.titleRes != R.string.settings_telemetry_title }

private fun e(
    @StringRes titleRes: Int,
    @StringRes summaryRes: Int?,
    @StringRes sectionRes: Int,
    subPage: SettingsSubPage,
) = SettingsSearchEntry(titleRes, summaryRes, sectionRes, subPage)
