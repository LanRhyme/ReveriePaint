// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

class PerformanceHudSetting(
    val title: StringResource,
    val summary: StringResource,
    val enabled: Boolean,
    val onChange: (Boolean) -> Unit,
)

class SettingsEnvironment(
    val device: String,
    val engine: String,
    val bundledKrita: Boolean = false,
    val performanceHud: PerformanceHudSetting? = null,
    val tablet: TabletSettings? = null,
    val diagnostics: () -> Unit,
)

@Composable
fun ReferenceCachePreferences(
    size: String,
    clearing: Boolean,
    clear: () -> Unit,
    enabled: Boolean = true,
    confirmation: String = stringResource(Res.string.reference_cache_confirm),
) {
    var confirm by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.reference_cache_clear)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    SettingsSection(stringResource(Res.string.reference_cache_title))
    RevoSettingGroup {
        settingsRow(label, highlight == label) { title ->
            RevoSettingNavigation(
                title = if (clearing) stringResource(Res.string.reference_cache_clearing) else title,
                icon = { Icon(Icons.Rounded.DeleteOutline, null) },
                summary = stringResource(Res.string.reference_cache_size, size),
                enabled = enabled && !clearing,
                onClick = { confirm = true },
            )
        }
    }
    if (confirm) {
        RevoConfirmDialog(
            title = label, message = confirmation, confirmText = stringResource(Res.string.clear),
            cancelText = stringResource(Res.string.common_cancel), isDestructive = true,
            onConfirm = {
                confirm = false
                if (enabled && !clearing) clear()
            },
            onDismissRequest = { confirm = false },
        )
    }
}

@Composable
fun DeveloperNavigation(
    summary: String = stringResource(Res.string.settings_developer_options_sub),
    onClick: () -> Unit,
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val developer = stringResource(Res.string.settings_developer_options)
    SettingsSection(stringResource(Res.string.settings_category_advanced))
    RevoSettingGroup {
        settingsRow(developer, highlight == developer) { title ->
            RevoSettingNavigation(
                icon = { Icon(Icons.Rounded.DeveloperMode, null) },
                title = title, summary = summary, onClick = onClick,
            )
        }
    }
}

@Composable
fun DeveloperPreferences(
    environment: SettingsEnvironment,
    summary: String = stringResource(Res.string.settings_diagnostics_export_sub),
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val hud = environment.performanceHud
    val hudTitle = hud?.let { stringResource(it.title) }
    val export = stringResource(Res.string.settings_diagnostics_export)
    SettingsSection(stringResource(Res.string.settings_category_diagnostics_tools))
    RevoSettingGroup {
        if (hud != null && hudTitle != null) {
            settingsRow(hudTitle, highlight == hudTitle) { title ->
                RevoSettingSwitch(
                    icon = { Icon(Icons.Rounded.Schedule, null) },
                    title = title, summary = stringResource(hud.summary),
                    checked = hud.enabled, onCheckedChange = hud.onChange,
                )
            }
        }
        settingsRow(export, highlight == export) { title ->
            RevoSettingNavigation(
                icon = { Icon(Icons.AutoMirrored.Rounded.Article, null) },
                title = title, summary = summary, onClick = environment.diagnostics,
            )
        }
    }
    SettingsSection(stringResource(Res.string.settings_category_environment))
    val device = stringResource(Res.string.settings_env_device)
    val engine = stringResource(Res.string.settings_env_engine)
    RevoSettingGroup {
        settingsRow(device, highlight == device) { title ->
            RevoSettingItem(
                icon = { Icon(Icons.Rounded.Smartphone, null) },
                title = title, summary = environment.device,
            )
        }
        settingsRow(engine, highlight == engine) { title ->
            RevoSettingItem(
                icon = { Icon(Icons.Rounded.Memory, null) },
                title = title, summary = environment.engine,
            )
        }
    }
}
