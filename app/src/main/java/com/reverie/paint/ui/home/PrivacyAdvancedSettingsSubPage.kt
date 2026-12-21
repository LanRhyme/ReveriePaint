/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingNavigation

/**
 * 隐私与高级: 崩溃遥测、参考图缓存与开发者选项。
 */
@Composable
internal fun PrivacyAdvancedSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    var showDeveloperSettings by remember { mutableStateOf(false) }

    if (showDeveloperSettings) {
        DeveloperSettingsSubPage(
            vm = vm,
            compact = compact,
            onBack = { showDeveloperSettings = false },
        )
        return
    }

    PaintSettingsPage(
        title = R.string.settings_privacy_advanced,
        subtitle = R.string.settings_privacy_advanced_sub,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        // 隐私 (崩溃遥测自动上报, 未配置端点时整节不渲染)
        TelemetrySettingsSection()

        // 参考图缓存
        ReferenceCacheSettings(vm = vm)

        // 高级
        SettingCategoryTitle(stringResource(R.string.settings_category_advanced))
        val developer = stringResource(R.string.settings_developer_options)
        RevoSettingGroup {
            searchItem(developer) { title ->
                RevoSettingNavigation(
                    icon = { SettingIcon(Icons.Rounded.DeveloperMode, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.settings_developer_options_sub),
                    onClick = { showDeveloperSettings = true },
                )
            }
        }
    }
}
