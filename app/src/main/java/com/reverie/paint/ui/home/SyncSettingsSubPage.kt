/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.LocalBackupPreferences
import com.reverie.paint.studio.home.BackupScheduleSettings
import com.reverie.paint.studio.home.SyncServerSettings
import com.reverie.paint.studio.home.syncTransfers
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.LocalBackupDirectory
import com.reverie.paint.model.sync.SyncException
import com.reverie.paint.ui.theme.PaintCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoLinearProgressIndicator
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingInfoCard
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun SyncSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    val colors = RevoTheme.colors
    val state = vm.syncState

    val isSyncRunning = state.backupStatus == SyncBackupStatus.RUNNING
    val canEdit = !isSyncRunning && state.status != SyncConnectionStatus.TESTING
    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri != null) {
            vm.executeExportBackup(uri)
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            vm.startInspectBackup(uri)
        }
    }

    PaintSettingsPage(
        title = R.string.sync_page_title,
        subtitle = R.string.sync_page_subtitle,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        SyncServerSettings(
            state.editing, state.connected, state.status == SyncConnectionStatus.TESTING, canEdit,
            state.serverUrl, state.remoteFolder, state.username, state.hasSavedPassword, state.lastBackupAtMs,
            onConnect = { server, user, password, folder -> vm.connectSync(server, user, password, folder) },
            onEdit = vm::openSyncEditor, onClose = vm::closeSyncEditor, onTest = vm::testSyncConnection,
            onDisconnect = vm::disconnectSync, inputGuard = { Modifier.settingsInputGuard(vm) },
        ) { SyncStatusLine(vm) }

        Spacer(Modifier.height(8.dp))
        SettingCategoryTitle(stringResource(R.string.sync_category_security))
        val trust = stringResource(R.string.sync_trust_self_signed)
        RevoSettingGroup {
            searchItem(trust) { title ->
                RevoSettingSwitch(
                    title = title,
                    summary = stringResource(R.string.sync_trust_self_signed_summary),
                    checked = state.trustSelfSigned,
                    onCheckedChange = { vm.setSyncTrustSelfSigned(it) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        SettingCategoryTitle(stringResource(R.string.sync_category_backup))
        val syncActionsEnabled =
            state.connected && !state.editing && canEdit && state.enabledCategories.isNotEmpty()
        val autoBackup = stringResource(R.string.sync_auto_backup)
        val wifi = stringResource(R.string.sync_wifi_only)
        val onExit = stringResource(R.string.sync_on_exit)
        val periodic = stringResource(R.string.sync_periodic_backup)
        RevoSettingGroup {
            searchItem(autoBackup) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(R.drawable.ic_cloud, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.sync_auto_backup_summary),
                    checked = state.autoBackupEnabled,
                    enabled = state.connected,
                    onCheckedChange = { vm.setSyncAutoBackupEnabled(it) },
                )
            }
            searchItem(wifi) { title ->
                RevoSettingSwitch(
                    title = title,
                    summary = stringResource(R.string.sync_wifi_only_summary),
                    checked = state.wifiOnly,
                    enabled = state.connected,
                    onCheckedChange = { vm.setSyncWifiOnly(it) },
                )
            }
            searchItem(onExit) { title ->
                RevoSettingSwitch(
                    title = title,
                    summary = stringResource(R.string.sync_on_exit_summary),
                    checked = state.syncOnExitEnabled,
                    enabled = state.connected,
                    onCheckedChange = { vm.setSyncOnExitEnabled(it) },
                )
            }
            searchItem(periodic) { title ->
                RevoSettingSwitch(
                    title = title,
                    summary = stringResource(R.string.sync_periodic_backup_summary),
                    checked = state.periodicBackupEnabled,
                    enabled = state.connected,
                    onCheckedChange = { vm.setSyncPeriodicBackup(it) },
                )
            }
            syncTransfers(syncActionsEnabled, vm::syncAll, vm::backupToCloud, vm::restoreFromCloud)
        }

        if (!state.connected) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.sync_backup_locked_hint),
                color = colors.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
        }

        Spacer(Modifier.height(8.dp))
        SyncResultLine(vm)

        Spacer(Modifier.height(14.dp))
        SettingCategoryTitle(stringResource(R.string.sync_category_scopes))
        RevoSettingGroup {
            BackupCategory.entries.forEach { category ->
                item(key = category) {
                    RevoSettingSwitch(
                        title = stringResource(backupCategoryTitleRes(category)),
                        summary = stringResource(backupCategoryDescRes(category)),
                        checked = category in state.enabledCategories,
                        enabled = state.connected && !isSyncRunning,
                        onCheckedChange = { vm.setSyncCategoryEnabled(category, it) },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        LocalBackupPreferences(
            onExport = vm::openExportBackupDialog,
            onRestore = { restoreBackupLauncher.launch(arrayOf("*/*")) },
            schedule = { LocalBackupPlanSettings(vm) },
        )

        Spacer(Modifier.height(16.dp))
        RevoSettingInfoCard(
            title = stringResource(R.string.sync_backup_info_title),
            text = stringResource(R.string.sync_backup_info_text),
        )

        Spacer(Modifier.height(12.dp))
        RevoSettingInfoCard(
            title = stringResource(R.string.sync_info_title),
            text = stringResource(R.string.sync_info_text),
        )
    }

    if (vm.localBackupState.showExportDialog) {
        LocalBackupExportDialog(
            vm = vm,
            onSaveAs = { createBackupLauncher.launch(LocalBackupDirectory.fileName(automatic = false)) },
            onDismiss = { vm.closeExportBackupDialog() },
        )
    }

    if (vm.localBackupState.showRestoreDialog) {
        LocalBackupRestoreDialog(
            vm = vm,
            onConfirmRestore = { vm.executeRestoreBackup() },
            onDismiss = { vm.closeRestoreBackupDialog() },
        )
    }

    LocalBackupProgressDialog(vm = vm)

    LocalBackupOutcomeDialog(
        vm = vm,
        onDismiss = { vm.closeBackupOutcomeDialog() },
    )
}

@Composable
private fun LocalBackupPlanSettings(vm: PaintViewModel) {
    val state = vm.localBackupState
    val plan = state.plan
    val configured = plan.tree.isNotEmpty()
    DisposableEffect(vm) {
        val unsubscribe = vm.observeLocalBackupPlan()
        onDispose { unsubscribe() }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseBackupDirectory(uri)
    }
    val choose = {
        if (!state.updatingPlan) picker.launch(plan.tree.takeIf { configured }?.let(Uri::parse))
    }
    BackupScheduleSettings(
        plan, state.updatingPlan, choose, { vm.chooseBackupDirectory(null) }, vm::setLocalBackupFrequency,
    )
}

@Composable
private fun SyncStatusLine(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val state = vm.syncState
    if (state.status == SyncConnectionStatus.IDLE) return
    val connected = stringResource(R.string.sync_status_ok)
    val (text, color) =
        when (state.status) {
            SyncConnectionStatus.IDLE -> return
            SyncConnectionStatus.TESTING -> stringResource(R.string.sync_status_testing) to colors.subText
            SyncConnectionStatus.OK -> connected to colors.accent
            SyncConnectionStatus.FAILED -> syncFailureText(state.statusDetail) to colors.error
        }
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        modifier = Modifier.padding(start = 6.dp),
    )
}

/** 把 connectSync/testSyncConnection 写入的失败码翻译成可读原因。 */
@Composable
private fun syncFailureText(detail: String): String =
    when (detail) {
        SYNC_DETAIL_NOT_CONFIGURED -> stringResource(R.string.sync_error_not_configured)
        SYNC_DETAIL_INVALID_FOLDER -> stringResource(R.string.sync_folder_invalid)
        SYNC_DETAIL_PASSWORD_REQUIRED -> stringResource(R.string.sync_error_password_required)
        SYNC_DETAIL_PASSWORD_NOT_SAVED -> stringResource(R.string.sync_password_not_saved)
        SyncException.Kind.AUTH.name -> stringResource(R.string.sync_error_auth)
        SyncException.Kind.NETWORK.name -> stringResource(R.string.sync_error_network)
        SyncException.Kind.NOT_FOUND.name -> stringResource(R.string.sync_error_not_found)
        SyncException.Kind.PROTOCOL.name -> stringResource(R.string.sync_error_protocol)
        else ->
            if (detail.contains("SSL", ignoreCase = true) || detail.contains("Cert", ignoreCase = true)) {
                stringResource(R.string.sync_error_tls)
            } else {
                stringResource(R.string.sync_status_failed) + " (" + detail + ")"
            }
    }

@Composable
private fun SyncResultLine(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val state = vm.syncState
    when (state.backupStatus) {
        SyncBackupStatus.IDLE -> Unit

        SyncBackupStatus.WAITING_WIFI -> {
            Text(
                text = stringResource(R.string.sync_status_waiting_wifi),
                color = colors.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
        }

        SyncBackupStatus.RUNNING -> {
            Column(modifier = Modifier.padding(start = 6.dp, end = 6.dp)) {
                Text(
                    text =
                        if (state.backupTotal > 0) {
                            stringResource(R.string.sync_running_progress, state.backupDone, state.backupTotal)
                        } else {
                            stringResource(R.string.sync_running)
                        },
                    color = colors.subText,
                    fontSize = 12.sp,
                )
                if (state.backupTotal > 0) {
                    Spacer(Modifier.height(6.dp))
                    val frac = (state.backupDone.toFloat() / state.backupTotal.toFloat()).coerceIn(0f, 1f)
                    RevoLinearProgressIndicator(
                        progress = frac,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = colors.accent,
                        trackColor = colors.panelHi,
                    )
                }
            }
        }

        SyncBackupStatus.DONE, SyncBackupStatus.FAILED -> {
            Column(modifier = Modifier.padding(start = 6.dp)) {
                if (state.backupStatus == SyncBackupStatus.FAILED) {
                    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.sync_status_failed) + " (" + state.lastBackupError + ")",
                            color = colors.error,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        val saveSuccessPattern = stringResource(R.string.diagnostics_save_success_toast)
                        Text(
                            text = stringResource(R.string.settings_export_log),
                            color = colors.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(PaintCornerShape(RevoTheme.corners.xs))
                                .background(colors.panelHi)
                                .clickable {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        val report = DiagnosticsManager.generateDiagnosticsReport(context)
                                        val path = DiagnosticsManager.exportReportToDownloads(context, report)
                                        withContext(Dispatchers.Main) {
                                            if (path != null) {
                                                Toast.makeText(
                                                    context,
                                                    String.format(saveSuccessPattern, path),
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            } else {
                                                DiagnosticsManager.shareReport(context, report)
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                } else {
                    val uploaded = state.lastBackupUploaded.takeIf { it > 0 }?.let { stringResource(R.string.sync_result_uploaded, it) }
                    val downloaded = state.lastRestoreDownloaded.takeIf { it > 0 }?.let { stringResource(R.string.sync_result_downloaded, it) }
                    val updated = state.lastRestoreUpdated.takeIf { it > 0 }?.let { stringResource(R.string.sync_result_updated, it) }
                    val cleaned =
                        (state.lastBackupDeleted + state.lastBackupRemovedLocal)
                            .takeIf { it > 0 }
                            ?.let { stringResource(R.string.sync_result_deleted, it) }
                    val remoteNewer = state.lastBackupRemoteNewer.takeIf { it > 0 }?.let { stringResource(R.string.sync_result_remote_newer, it) }
                    val conflicts = state.lastBackupConflicts.takeIf { it > 0 }?.let { stringResource(R.string.sync_result_conflicts, it) }
                    val failed = state.lastBackupFailed.takeIf { it > 0 }?.let { stringResource(R.string.sync_result_failed, it) }
                    val parts = listOfNotNull(uploaded, downloaded, updated, cleaned, remoteNewer, conflicts, failed)
                    Text(
                        text = if (parts.isEmpty()) stringResource(R.string.sync_result_none) else parts.joinToString(" · "),
                        color = if (state.lastBackupFailed > 0) colors.error else colors.accent,
                        fontSize = 12.sp,
                    )
                    if (state.lastBackupError.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(text = state.lastBackupError, color = colors.error, fontSize = 11.sp)
                    }
                    if (state.lastBackupNotice.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(text = state.lastBackupNotice, color = colors.subText, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
