/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.perf.PerfHud
import com.reverie.paint.studio.home.DeveloperPreferences
import com.reverie.paint.studio.home.SettingsEnvironment
import com.reverie.paint.ui.dialog.DiagnosticsDialog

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

        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val deviceModel = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL} " +
            "(Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"
        DeveloperPreferences(
            SettingsEnvironment(deviceModel, "KisImage / KisPainter ($primaryAbi)") {
                showDiagnosticsDialog = true
            },
        )
    }

    if (showDiagnosticsDialog) {
        DiagnosticsDialog(onDismiss = { showDiagnosticsDialog = false })
    }
}
