// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.UpdateManager
import com.reverie.paint.studio.home.AppSystemPreferences
import com.reverie.paint.studio.home.SettingsAbout
import com.reverie.paint.studio.home.SettingsPlatform
import com.reverie.paint.ui.dialog.ChangelogDialog
import com.reverie.paint.ui.dialog.ContributorsDialog
import com.reverie.paint.ui.dialog.SponsorsDialog
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingSwitch

@Composable
fun AboutSettingsSubPage(
    onBack: () -> Unit,
    vm: PaintViewModel? = null,
    compact: Boolean = false,
    showBackButton: Boolean = true,
) {
    val context = LocalContext.current

    var showContributorsDialog by remember { mutableStateOf(false) }
    var showSponsorsDialog by remember { mutableStateOf(false) }
    var showChangelogDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var autoCheckUpdates by remember { mutableStateOf(UpdateManager.isAutoCheckEnabled(context)) }

    PaintSettingsPage(
        title = R.string.settings_about,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        SettingsAbout(
            compact = compact,
            version = "v${BuildConfig.VERSION_NAME}",
            onContributors = { showContributorsDialog = true },
            onSponsors = { showSponsorsDialog = true },
        )

        val version = stringResource(R.string.settings_version_title)
        val changelog = stringResource(R.string.settings_changelog_title)
        val updates = stringResource(R.string.settings_auto_check_update)
        AppSystemPreferences(SettingsPlatform.Android, diagnostics = { showDiagnosticsDialog = true }) {
            searchItem(version) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_version_summary, BuildConfig.VERSION_NAME),
                    icon = { Icon(Icons.Rounded.Info, null) },
                    badge = stringResource(
                        if (UpdateManager.isChecking) R.string.settings_checking_update
                        else R.string.settings_check_update,
                    ),
                    enabled = !UpdateManager.isChecking,
                    onClick = { UpdateManager.checkForUpdates(context, isManual = true) },
                )
            }
            searchItem(changelog) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_changelog_sub),
                    icon = { Icon(Icons.Rounded.NewReleases, null) },
                    onClick = { showChangelogDialog = true },
                )
            }
            searchItem(updates) { title ->
                RevoSettingSwitch(
                    title = title,
                    summary = stringResource(R.string.settings_auto_check_update_sub),
                    icon = { Icon(Icons.Rounded.Sync, null) },
                    checked = autoCheckUpdates,
                    onCheckedChange = { checked ->
                        autoCheckUpdates = checked
                        UpdateManager.setAutoCheckEnabled(context, checked)
                    },
                )
            }
        }
    }

    // 贡献者对话框 (MicYou 浮动气泡动画)
    if (showContributorsDialog) {
        ContributorsDialog(onDismiss = { showContributorsDialog = false })
    }

    // 赞助者对话框 (爱发电支持)
    if (showSponsorsDialog) {
        SponsorsDialog(onDismiss = { showSponsorsDialog = false })
    }

    // 应用内版本更新日志对话框 (随当前应用语言切换中英文)
    if (showChangelogDialog) {
        ChangelogDialog(onDismiss = { showChangelogDialog = false })
    }

    // 全景系统运行诊断与混合日志对话框
    if (showDiagnosticsDialog) {
        com.reverie.paint.ui.dialog.DiagnosticsDialog(onDismiss = { showDiagnosticsDialog = false })
    }
}
