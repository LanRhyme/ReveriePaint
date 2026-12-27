/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.studio.home.DeveloperNavigation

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

        DeveloperNavigation { showDeveloperSettings = true }
    }
}
