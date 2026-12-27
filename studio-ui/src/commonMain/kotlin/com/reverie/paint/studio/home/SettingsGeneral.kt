// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    keepHistoryVisible: Boolean = false,
    additionalControls: @Composable ColumnScope.() -> Unit = {},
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
                additionalControls()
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
                text = stringResource(Res.string.settings_auto_save_info_desc),
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}
