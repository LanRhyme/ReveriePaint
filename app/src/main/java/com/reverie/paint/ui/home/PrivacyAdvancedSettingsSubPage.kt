/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getHomeCustomBgFile
import com.reverie.paint.ui.theme.Theme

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
    val colors = Theme.current
    var showDeveloperSettings by remember { mutableStateOf(false) }

    if (showDeveloperSettings) {
        DeveloperSettingsSubPage(
            vm = vm,
            compact = compact,
            onBack = { showDeveloperSettings = false },
        )
        return
    }

    SettingsScrollContainer(
        backgroundColor = if (vm.homeCustomBgEnabled && vm.getHomeCustomBgFile() != null) Color.Transparent else colors.bg,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = LocalSettingsContentMaxWidth.current)
                .padding(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 12.dp else 20.dp),
        ) {
            SettingSubPageHeader(
                title = stringResource(R.string.settings_privacy_advanced),
                subtitle = stringResource(R.string.settings_privacy_advanced_sub),
                showBackButton = showBackButton,
                compact = compact,
                onBack = onBack,
            )

            // 隐私 (崩溃遥测自动上报, 未配置端点时整节不渲染)
            TelemetrySettingsSection()

            // 参考图缓存
            ReferenceCacheSettings(vm = vm)

            // 高级
            SettingCategoryTitle(stringResource(R.string.settings_category_advanced))
            SettingGroup {
                SettingNavGroupItem(
                    icon = Icons.Rounded.DeveloperMode,
                    title = stringResource(R.string.settings_developer_options),
                    summary = stringResource(R.string.settings_developer_options_sub),
                    shape = settingGroupShape(0, 1),
                    onClick = { showDeveloperSettings = true },
                )
            }

            Spacer(Modifier.height(80.dp))
        }
    }
}
