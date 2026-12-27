// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.model.UndoLimits
import com.reverie.paint.studio.paintingPlural
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

enum class SettingsLanguage(val code: String, val label: StringResource) {
    System("", Res.string.settings_lang_follow_system),
    SimplifiedChinese("zh-CN", Res.string.settings_lang_zh_cn),
    English("en", Res.string.settings_lang_en),
    Japanese("ja", Res.string.settings_lang_ja),
    TraditionalChinese("zh-TW", Res.string.settings_lang_zh_tw),
    Cat("cat", Res.string.settings_lang_cat);

    companion object {
        fun fromCode(code: String) = entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: System
    }
}

@Composable
fun PerformancePreferences(
    schedule: RenderScheduleMode,
    onSchedule: (RenderScheduleMode) -> Unit,
    maxUndoSteps: Int,
    onMaxUndoSteps: (Int) -> Unit,
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val policy = stringResource(Res.string.settings_render_schedule_mode)
    val undo = stringResource(Res.string.settings_max_undo_steps)
    SettingsSection(stringResource(Res.string.settings_category_storage_perf))
    RevoSettingGroup {
        settingsRow(policy, highlight == policy) { title ->
            val description = when (schedule) {
                RenderScheduleMode.PERFORMANCE -> Res.string.settings_schedule_mode_perf_desc
                RenderScheduleMode.BALANCED -> Res.string.settings_schedule_mode_balanced_desc
                RenderScheduleMode.POWER_SAVER -> Res.string.settings_schedule_mode_saver_desc
            }
            RevoSettingSegment(
                title = title, icon = { Icon(Icons.Rounded.Speed, null) },
                summary = stringResource(description),
                options = RenderScheduleMode.entries.map { mode ->
                    stringResource(when (mode) {
                        RenderScheduleMode.PERFORMANCE -> Res.string.settings_schedule_mode_perf
                        RenderScheduleMode.BALANCED -> Res.string.settings_schedule_mode_balanced
                        RenderScheduleMode.POWER_SAVER -> Res.string.settings_schedule_mode_saver
                    })
                },
                selectedIndex = schedule.ordinal,
                onSelect = { onSchedule(RenderScheduleMode.entries[it]) },
            )
        }
        settingsRow(undo, highlight == undo) { title ->
            UndoLimitSetting(title, maxUndoSteps, onMaxUndoSteps)
        }
    }
}

@Composable
fun UndoLimitSetting(title: String, current: Int, onChange: (Int) -> Unit) {
    val steps = UndoLimits.choices
    RevoSettingDropdown(
        title = title,
        icon = { Icon(Icons.Rounded.History, null) },
        summary = stringResource(Res.string.settings_max_undo_steps_sub),
        options = steps.map { count ->
            val unit = if (count == UndoLimits.DEFAULT) Res.plurals.settings_step_recommend else Res.plurals.settings_step_unit
            paintingPlural(unit, count, count)
        },
        selectedIndex = steps.indexOf(current),
        placeholder = paintingPlural(Res.plurals.settings_step_unit, current, current),
        onSelect = { onChange(steps[it]) },
    )
}

@Composable
fun BasicPreferences(
    language: String,
    homeEntry: Int,
    promptSaveOnExit: Boolean,
    onLanguage: ((String) -> Unit)?,
    onHomeEntry: (Int) -> Unit,
    onPromptSaveOnExit: (Boolean) -> Unit,
    saveSummary: String = stringResource(Res.string.settings_prompt_save_exit_sub),
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val languageTitle = stringResource(Res.string.settings_language)
    val start = stringResource(Res.string.layout_home_default_tab_title)
    val save = stringResource(Res.string.settings_prompt_save_exit)
    SettingsSection(stringResource(Res.string.settings_category_basic))
    RevoSettingGroup {
        if (onLanguage != null) {
            settingsRow(languageTitle, highlight == languageTitle) { title ->
                val current = SettingsLanguage.fromCode(language)
                RevoSettingDropdown(
                    title = title, icon = { Icon(Icons.Rounded.Language, null) },
                    summary = stringResource(Res.string.settings_language_sub),
                    options = SettingsLanguage.entries.map { stringResource(it.label) },
                    selectedIndex = current.ordinal,
                    onSelect = { index ->
                        val selected = SettingsLanguage.entries[index]
                        if (selected != current) onLanguage(selected.code)
                    },
                )
            }
        }
        settingsRow(start, highlight == start) { LandingTabSetting(it, homeEntry, onHomeEntry) }
        settingsRow(save, highlight == save) {
            RevoSettingSwitch(
                title = it, icon = { Icon(Icons.AutoMirrored.Rounded.ExitToApp, null) },
                summary = saveSummary, checked = promptSaveOnExit, onCheckedChange = onPromptSaveOnExit,
            )
        }
    }
}

@Composable
fun AutoSavePreferences(
    enabled: Boolean,
    minutes: Int,
    onEnabled: (Boolean) -> Unit,
    onInterval: (Int) -> Unit,
    onHistory: () -> Unit,
    maxSnapshots: Int,
    onMaxSnapshots: (Int) -> Unit,
    toast: Boolean,
    onToast: (Boolean) -> Unit,
    keepHistoryVisible: Boolean = false,
    info: String = stringResource(Res.string.settings_auto_save_info_desc),
) {
    val toggle = stringResource(Res.string.settings_auto_save_enable)
    val interval = stringResource(Res.string.settings_auto_save_interval)
    val history = stringResource(Res.string.settings_auto_save_history)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val motion = RevoTheme.motion
    SettingsSection(stringResource(Res.string.settings_auto_save))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        RevoSettingCard(
            modifier = Modifier.settingsAnchor(toggle),
            first = true, last = !enabled && !keepHistoryVisible, highlighted = highlight == toggle,
        ) {
            AutoSaveSetting(toggle, enabled, onEnabled)
        }
        AnimatedVisibility(enabled, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                RevoSettingCard(
                    modifier = Modifier.settingsAnchor(interval),
                    first = false, last = false, highlighted = highlight == interval,
                ) {
                    AutoSaveIntervalSetting(interval, minutes, onInterval)
                }
                SnapshotSettings(maxSnapshots, onMaxSnapshots, toast, onToast)
            }
        }
        if (enabled || keepHistoryVisible) {
            RevoSettingCard(
                modifier = Modifier.settingsAnchor(history),
                first = false, last = true, highlighted = highlight == history,
            ) {
                RecoverySetting(history, onHistory)
            }
        }
        if (enabled) {
            RevoSettingInfoCard(
                title = stringResource(Res.string.settings_auto_save_info_title),
                text = info,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

@Composable
private fun SnapshotSettings(
    maxSnapshots: Int, onMaxSnapshots: (Int) -> Unit, toast: Boolean, onToast: (Boolean) -> Unit,
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val snapshotsTitle = stringResource(Res.string.settings_auto_save_max_snapshots)
    val toastTitle = stringResource(Res.string.settings_auto_save_toast)
    RevoSettingCard(
        modifier = Modifier.settingsAnchor(snapshotsTitle),
        first = false, last = false, highlighted = highlight == snapshotsTitle,
    ) {
        val counts = SnapshotLimits.choices
        RevoSettingSegment(
            title = snapshotsTitle, icon = { Icon(Icons.Rounded.History, null) },
            summary = stringResource(Res.string.settings_auto_save_max_snapshots_sub),
            options = counts.map { count ->
                val unit = if (count == SnapshotLimits.DEFAULT) Res.string.settings_snapshot_count_default
                else Res.string.settings_snapshot_count_unit
                stringResource(unit, count)
            },
            selectedIndex = counts.indexOf(maxSnapshots).coerceAtLeast(0),
            onSelect = { onMaxSnapshots(counts[it]) },
        )
    }
    RevoSettingCard(
        modifier = Modifier.settingsAnchor(toastTitle),
        first = false, last = false, highlighted = highlight == toastTitle,
    ) {
        RevoSettingSwitch(
            title = toastTitle, icon = { Icon(Icons.Rounded.NotificationsActive, null) },
            summary = stringResource(Res.string.settings_auto_save_toast_sub),
            checked = toast, onCheckedChange = onToast,
        )
    }
}
