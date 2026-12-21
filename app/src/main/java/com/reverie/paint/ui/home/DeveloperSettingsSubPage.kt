/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.perf.PerfHud
import com.reverie.paint.ui.dialog.DiagnosticsDialog
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingItem
import top.reverienook.revo.ui.RevoSettingNavigation

@Composable
internal fun DeveloperSettingsSubPage(
    vm: PaintViewModel,
    onBack: () -> Unit,
    compact: Boolean = false,
) {
    BackHandler(onBack = onBack)

    var showDiagnosticsDialog by remember { mutableStateOf(false) }

    PaintSettingsPage(
        title = R.string.settings_developer_options,
        subtitle = R.string.settings_developer_options_sub,
        showBackButton = true,
        compact = compact,
        onBack = onBack,
    ) {
        // Section 1: 性能标尺与渲染实验 (Debug 构建展示全部选项, Release 为同名空实现)
        PerfHud.SettingsSection(vm)

        // Section 2: 系统运行诊断
        SettingCategoryTitle(stringResource(R.string.settings_category_diagnostics_tools))
        val export = stringResource(R.string.settings_diagnostics_export)
        RevoSettingGroup {
            searchItem(export) { title ->
                RevoSettingNavigation(
                    icon = { SettingIcon(Icons.AutoMirrored.Rounded.Article, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.settings_diagnostics_export_sub),
                    onClick = { showDiagnosticsDialog = true },
                )
            }
        }

        // Section 3: 环境与运行时信息
        SettingCategoryTitle(stringResource(R.string.settings_category_environment))
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val deviceModel = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL} " +
            "(Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"
        val device = stringResource(R.string.settings_env_device)
        val engine = stringResource(R.string.settings_env_engine)
        RevoSettingGroup {
            searchItem(device) { title ->
                RevoSettingItem(
                    icon = { SettingIcon(Icons.Rounded.Smartphone, tint = LocalContentColor.current) },
                    title = title,
                    summary = deviceModel,
                )
            }
            searchItem(engine) { title ->
                RevoSettingItem(
                    icon = { SettingIcon(Icons.Rounded.Memory, tint = LocalContentColor.current) },
                    title = title,
                    summary = "KisImage / KisPainter ($primaryAbi)",
                )
            }
        }
    }

    if (showDiagnosticsDialog) {
        DiagnosticsDialog(onDismiss = { showDiagnosticsDialog = false })
    }
}
