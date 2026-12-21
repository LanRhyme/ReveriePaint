/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.HomeEntryMode
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.ui.dialog.RecentAutoSavesDialog
import top.reverienook.revo.ui.RevoSettingDropdown
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingInfoCard
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingSwitch

@Composable
internal fun GeneralSettingsSubPage(
    vm: PaintViewModel,
    onBack: () -> Unit,
    compact: Boolean = false,
    showBackButton: Boolean = true,
) {
    var showAutoSaveHistoryDialog by remember { mutableStateOf(false) }
    PaintSettingsPage(
        vm = vm,
        title = R.string.settings_general,
        subtitle = R.string.settings_general_sub,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        SettingCategoryTitle(stringResource(R.string.settings_category_basic))
        BasicSettings(vm)
        SettingCategoryTitle(stringResource(R.string.settings_auto_save))
        AutoSaveSettings(vm, onHistory = { showAutoSaveHistoryDialog = true })
        SettingCategoryTitle(stringResource(R.string.settings_category_timelapse))
        TimelapseSettings(vm)
        SettingCategoryTitle(stringResource(R.string.settings_category_storage_perf))
        PerformanceSettings(vm)
    }
    if (showAutoSaveHistoryDialog) {
        RecentAutoSavesDialog(vm = vm, onDismiss = { showAutoSaveHistoryDialog = false })
    }
}

@Composable
private fun BasicSettings(vm: PaintViewModel) {
    val language = stringResource(R.string.settings_language)
    val home = stringResource(R.string.layout_home_default_tab_title)
    val save = stringResource(R.string.settings_prompt_save_exit)
    RevoSettingGroup {
        searchItem(language) { title ->
            val activity = LocalActivity.current
            val current = LanguageManager.currentLanguage
            val options = listOf(
                AppLanguage.FOLLOW_SYSTEM to stringResource(R.string.settings_lang_follow_system),
                AppLanguage.ZH_CN to stringResource(R.string.settings_lang_zh_cn),
                AppLanguage.EN to stringResource(R.string.settings_lang_en),
                AppLanguage.JA to stringResource(R.string.settings_lang_ja),
                AppLanguage.ZH_TW to stringResource(R.string.settings_lang_zh_tw),
                AppLanguage.CAT to stringResource(R.string.settings_lang_cat),
            )
            RevoSettingDropdown(
                title = title,
                summary = stringResource(R.string.settings_language_sub),
                icon = { Icon(Icons.Rounded.Language, null) },
                options = options.map { it.second },
                selectedIndex = options.indexOfFirst { it.first == current }.coerceAtLeast(0),
                enabled = activity != null,
                onSelect = { index ->
                    val selected = options[index].first
                    if (activity != null && selected != current) LanguageManager.setLanguage(activity, selected)
                },
            )
        }
        searchItem(home) { title ->
            PaintSettingSegment(
                title = title,
                icon = R.drawable.ic_home,
                summary = stringResource(R.string.layout_home_default_tab_desc),
                options = listOf(
                    HomeEntryMode.STUDIO to stringResource(R.string.layout_home_default_studio),
                    HomeEntryMode.GALLERY to stringResource(R.string.layout_home_default_gallery),
                    HomeEntryMode.HIDDEN to stringResource(R.string.layout_home_default_hidden),
                ),
                selected = vm.currentHomeEntryMode(),
                onSelect = vm::updateHomeEntryMode,
            )
        }
        searchItem(save) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.AutoMirrored.Rounded.ExitToApp, null) },
                summary = stringResource(R.string.settings_prompt_save_exit_sub),
                checked = vm.promptSaveOnExit,
                onCheckedChange = vm::updatePromptSaveOnExit,
            )
        }
    }
}

@Composable
private fun AutoSaveSettings(vm: PaintViewModel, onHistory: () -> Unit) {
    val enabled = vm.autoSaveEnabled
    SettingGroup {
        PaintSettingCard(R.string.settings_auto_save_enable, first = true, last = !enabled) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.Save, null) },
                summary = stringResource(R.string.settings_auto_save_enable_sub),
                checked = enabled,
                onCheckedChange = vm::updateAutoSaveEnabled,
            )
        }
        PaintSettingDetails(enabled) {
            PaintSettingCard(R.string.settings_auto_save_interval) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.Schedule,
                    summary = stringResource(R.string.settings_auto_save_interval_sub),
                    options = listOf(1, 3, 5, 10, 15, 30).map {
                        it to stringResource(R.string.settings_minute_unit, it)
                    },
                    selected = vm.autoSaveIntervalMinutes,
                    onSelect = vm::updateAutoSaveIntervalMinutes,
                )
            }
            PaintSettingCard(R.string.settings_auto_save_max_snapshots) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.History,
                    summary = stringResource(R.string.settings_auto_save_max_snapshots_sub),
                    options = listOf(3, 5, 8, 12, 16, 24).map {
                        val unit = if (it == 8) R.string.settings_snapshot_count_default
                        else R.string.settings_snapshot_count_unit
                        it to stringResource(unit, it)
                    },
                    selected = vm.autoSaveMaxSnapshots,
                    onSelect = vm::updateAutoSaveMaxSnapshots,
                )
            }
            PaintSettingCard(R.string.settings_auto_save_toast) { title ->
                RevoSettingSwitch(
                    title = title,
                    icon = { Icon(Icons.Rounded.NotificationsActive, null) },
                    summary = stringResource(R.string.settings_auto_save_toast_sub),
                    checked = vm.autoSaveToastEnabled,
                    onCheckedChange = vm::updateAutoSaveToastEnabled,
                )
            }
            PaintSettingCard(R.string.settings_auto_save_history, last = true) { title ->
                RevoSettingNavigation(
                    title = title,
                    icon = { Icon(Icons.Rounded.History, null) },
                    summary = stringResource(R.string.settings_auto_save_history_sub),
                    onClick = onHistory,
                )
            }
            RevoSettingInfoCard(
                title = stringResource(R.string.settings_auto_save_info_title),
                text = stringResource(R.string.settings_auto_save_info_desc),
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

@Composable
private fun TimelapseSettings(vm: PaintViewModel) {
    val enabled = vm.timelapseRecordingEnabled
    SettingGroup {
        PaintSettingCard(R.string.settings_timelapse_enable, first = true, last = !enabled) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.History, null) },
                summary = stringResource(R.string.settings_timelapse_enable_sub),
                checked = enabled,
                onCheckedChange = vm::updateTimelapseRecordingEnabled,
            )
        }
        PaintSettingDetails(enabled) {
            PaintSettingCard(R.string.settings_timelapse_resolution) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.AspectRatio,
                    summary = stringResource(R.string.settings_timelapse_resolution_sub),
                    options = listOf(
                        720 to stringResource(R.string.settings_timelapse_res_720p),
                        1080 to stringResource(R.string.settings_timelapse_res_1080p),
                        1440 to stringResource(R.string.settings_timelapse_res_2k),
                        2160 to stringResource(R.string.settings_timelapse_res_4k),
                    ),
                    selected = vm.timelapseResolution,
                    onSelect = vm::updateTimelapseResolution,
                )
            }
            PaintSettingCard(R.string.settings_timelapse_quality) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.AutoFixHigh,
                    summary = stringResource(R.string.settings_timelapse_quality_sub),
                    options = listOf(
                        75 to stringResource(R.string.settings_timelapse_quality_standard),
                        85 to stringResource(R.string.settings_timelapse_quality_high),
                        95 to stringResource(R.string.settings_timelapse_quality_ultra),
                    ),
                    selected = vm.timelapseQuality,
                    onSelect = vm::updateTimelapseQuality,
                )
            }
            PaintSettingCard(R.string.settings_timelapse_min_interval) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.Schedule,
                    summary = stringResource(R.string.settings_timelapse_min_interval_sub),
                    options = listOf(
                        200L to stringResource(R.string.settings_timelapse_interval_sec_unit, "0.2"),
                        500L to stringResource(R.string.settings_timelapse_interval_sec_unit, "0.5"),
                        1000L to stringResource(R.string.settings_timelapse_interval_sec_unit, "1.0"),
                        2000L to stringResource(R.string.settings_timelapse_interval_sec_unit, "2.0"),
                    ),
                    selected = vm.timelapseMinIntervalMs,
                    onSelect = vm::updateTimelapseMinInterval,
                )
            }
            PaintSettingCard(R.string.settings_timelapse_max_frames, last = true) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.Speed,
                    summary = stringResource(R.string.settings_timelapse_max_frames_sub),
                    options = listOf(1000, 2000, 3000, 5000).map {
                        it to pluralStringResource(R.plurals.settings_timelapse_frames_unit, it, it)
                    },
                    selected = vm.timelapseMaxFrames,
                    onSelect = vm::updateTimelapseMaxFrames,
                )
            }
        }
    }
}

@Composable
private fun PerformanceSettings(vm: PaintViewModel) {
    val schedule = stringResource(R.string.settings_render_schedule_mode)
    val undo = stringResource(R.string.settings_max_undo_steps)
    RevoSettingGroup {
        searchItem(schedule) { title ->
            val description = when (vm.renderScheduleMode) {
                RenderScheduleMode.PERFORMANCE -> R.string.settings_schedule_mode_perf_desc
                RenderScheduleMode.BALANCED -> R.string.settings_schedule_mode_balanced_desc
                RenderScheduleMode.POWER_SAVER -> R.string.settings_schedule_mode_saver_desc
            }
            PaintSettingSegment(
                title = title,
                icon = Icons.Rounded.Speed,
                summary = stringResource(description),
                options = listOf(
                    RenderScheduleMode.PERFORMANCE to stringResource(R.string.settings_schedule_mode_perf),
                    RenderScheduleMode.BALANCED to stringResource(R.string.settings_schedule_mode_balanced),
                    RenderScheduleMode.POWER_SAVER to stringResource(R.string.settings_schedule_mode_saver),
                ),
                selected = vm.renderScheduleMode,
                onSelect = vm::updateRenderScheduleMode,
            )
        }
        searchItem(undo) { title ->
            val steps = listOf(30, 50, 100, 200)
            val current = vm.maxUndoSteps
            RevoSettingDropdown(
                title = title,
                icon = { Icon(Icons.Rounded.History, null) },
                summary = stringResource(R.string.settings_max_undo_steps_sub),
                options = steps.map {
                    val unit = if (it == 50) R.plurals.settings_step_recommend else R.plurals.settings_step_unit
                    pluralStringResource(unit, it, it)
                },
                selectedIndex = steps.indexOf(current),
                placeholder = pluralStringResource(R.plurals.settings_step_unit, current, current),
                onSelect = { vm.updateMaxUndoSteps(steps[it]) },
            )
        }
    }
}
