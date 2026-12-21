/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.BackupFrequency
import com.reverie.paint.core.backup.LocalBackupDirectory
import com.reverie.paint.core.sync.SyncCredentials
import com.reverie.paint.core.sync.SyncException
import com.reverie.paint.core.sync.SyncTimeFormat
import com.reverie.paint.ui.components.ReTextInput
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.theme.Theme
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SyncSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    val colors = Theme.current
    val state = vm.syncState

    var draftServer by remember { mutableStateOf("") }
    var draftFolder by remember { mutableStateOf("") }
    var draftUser by remember { mutableStateOf("") }
    var draftPass by remember { mutableStateOf("") }

    LaunchedEffect(state.editing) {
        if (state.editing) {
            draftServer = state.serverUrl
            draftFolder = state.remoteFolder
            draftUser = state.username
            draftPass = ""
        }
    }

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

    SettingsScrollContainer(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = LocalSettingsContentMaxWidth.current)
                    .padding(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 12.dp else 20.dp),
        ) {
            SettingSubPageHeader(
                title = stringResource(R.string.sync_page_title),
                subtitle = stringResource(R.string.sync_page_subtitle),
                showBackButton = showBackButton,
                compact = compact,
                onBack = onBack,
            )

            when {
                state.editing -> {
                    SettingCategoryTitle(stringResource(R.string.sync_category_server))
                    SettingGroup {
                        SyncInputFieldItem(
                            label = stringResource(R.string.sync_field_server),
                            value = draftServer,
                            placeholder = stringResource(R.string.sync_field_server_placeholder),
                            keyboardType = KeyboardType.Uri,
                            shape = settingGroupShape(0, 4),
                            onValueChange = { draftServer = it },
                        )
                        SyncInputFieldItem(
                            label = stringResource(R.string.sync_field_folder),
                            value = draftFolder,
                            placeholder = stringResource(R.string.sync_field_folder_hint),
                            shape = settingGroupShape(1, 4),
                            onValueChange = { draftFolder = it },
                        )
                        SyncInputFieldItem(
                            label = stringResource(R.string.sync_field_username),
                            value = draftUser,
                            placeholder = stringResource(R.string.sync_field_username_placeholder),
                            shape = settingGroupShape(2, 4),
                            onValueChange = { draftUser = it },
                        )
                        SyncInputFieldItem(
                            label = stringResource(R.string.sync_field_password),
                            value = draftPass,
                            placeholder =
                                stringResource(
                                    if (state.hasSavedPassword && draftUser == state.username &&
                                        SyncCredentials.normalizeServerUrl(draftServer) == state.serverUrl
                                    ) {
                                        R.string.sync_password_keep_hint
                                    } else {
                                        R.string.sync_field_password_placeholder
                                    },
                                ),
                            keyboardType = KeyboardType.Password,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = settingGroupShape(3, 4),
                            onValueChange = { draftPass = it },
                        )
                    }

                    Text(
                        stringResource(R.string.sync_folder_help),
                        color = colors.subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    val testing = state.status == SyncConnectionStatus.TESTING
                    Spacer(Modifier.height(8.dp))
                    SettingGroup {
                        SyncActionRow(
                            index = 0,
                            total = 2,
                            text = stringResource(if (testing) R.string.sync_status_testing else R.string.sync_connect_action),
                            color = colors.accent,
                            enabled = canEdit,
                        ) { vm.connectSync(draftServer, draftUser, draftPass, draftFolder) }
                        SyncActionRow(
                            index = 1,
                            total = 2,
                            text = stringResource(R.string.cancel),
                            color = colors.subText,
                            enabled = !testing,
                        ) { vm.closeSyncEditor() }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 编辑态同样要显示连接状态/失败原因, 否则连接失败时界面毫无反馈
                    SyncStatusLine(vm)
                }

                state.connected -> {
                    SettingCategoryTitle(stringResource(R.string.sync_category_server))
                    SettingGroup {
                        SyncSummaryItem(
                            server = SyncCredentials.redactServerUrl(state.serverUrl),
                            folder = state.remoteFolder,
                            username = state.username,
                            passwordSaved = state.hasSavedPassword,
                            lastBackupAtMs = state.lastBackupAtMs,
                            shape = settingGroupShape(0, 1),
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    SettingGroup {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(settingGroupShape(0, 1))
                                    .background(colors.panel),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SyncInlineAction(
                                text = stringResource(R.string.sync_test_connection),
                                color = colors.accent,
                                enabled = canEdit,
                                modifier = Modifier.weight(1f),
                            ) { vm.testSyncConnection() }
                            SyncDivider()
                            SyncInlineAction(
                                text = stringResource(R.string.sync_edit),
                                color = colors.accent,
                                enabled = canEdit,
                                modifier = Modifier.weight(1f),
                            ) { vm.openSyncEditor() }
                            SyncDivider()
                            SyncInlineAction(
                                text = stringResource(R.string.sync_disconnect),
                                color = colors.error,
                                enabled = canEdit,
                                modifier = Modifier.weight(1f),
                            ) { vm.disconnectSync() }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    SyncStatusLine(vm)

                }

                else -> {
                    SettingGroup {
                        SyncActionRow(
                            index = 0,
                            total = 1,
                            text = stringResource(R.string.sync_connect_entry),
                            color = colors.accent,
                        ) { vm.openSyncEditor() }
                    }
                    Spacer(Modifier.height(8.dp))
                    SyncStatusLine(vm)
                }
            }

            Spacer(Modifier.height(8.dp))
            SettingCategoryTitle(stringResource(R.string.sync_category_security))
            SettingGroup {
                SettingSwitchGroupItem(
                    title = stringResource(R.string.sync_trust_self_signed),
                    summary = stringResource(R.string.sync_trust_self_signed_summary),
                    checked = state.trustSelfSigned,
                    shape = settingGroupShape(0, 1),
                    onCheckedChange = { vm.setSyncTrustSelfSigned(it) },
                )
            }

            Spacer(Modifier.height(8.dp))
            SettingCategoryTitle(stringResource(R.string.sync_category_backup))
            val syncActionsEnabled =
                state.connected && !state.editing && canEdit && state.enabledCategories.isNotEmpty()
            SettingGroup {
                SettingSwitchGroupItem(
                    icon = R.drawable.ic_cloud,
                    title = stringResource(R.string.sync_auto_backup),
                    summary = stringResource(R.string.sync_auto_backup_summary),
                    checked = state.autoBackupEnabled,
                    enabled = state.connected,
                    shape = settingGroupShape(0, 7),
                    onCheckedChange = { vm.setSyncAutoBackupEnabled(it) },
                )
                SettingSwitchGroupItem(
                    title = stringResource(R.string.sync_wifi_only),
                    summary = stringResource(R.string.sync_wifi_only_summary),
                    checked = state.wifiOnly,
                    enabled = state.connected,
                    shape = settingGroupShape(1, 7),
                    onCheckedChange = { vm.setSyncWifiOnly(it) },
                )
                SettingSwitchGroupItem(
                    title = stringResource(R.string.sync_on_exit),
                    summary = stringResource(R.string.sync_on_exit_summary),
                    checked = state.syncOnExitEnabled,
                    enabled = state.connected,
                    shape = settingGroupShape(2, 7),
                    onCheckedChange = { vm.setSyncOnExitEnabled(it) },
                )
                SettingSwitchGroupItem(
                    title = stringResource(R.string.sync_periodic_backup),
                    summary = stringResource(R.string.sync_periodic_backup_summary),
                    checked = state.periodicBackupEnabled,
                    enabled = state.connected,
                    shape = settingGroupShape(3, 7),
                    onCheckedChange = { vm.setSyncPeriodicBackup(it) },
                )
                SyncActionRow(
                    index = 4,
                    total = 7,
                    text = stringResource(R.string.sync_now),
                    color = colors.accent,
                    enabled = syncActionsEnabled,
                ) { vm.syncAll() }
                SyncActionRow(
                    index = 5,
                    total = 7,
                    text = stringResource(R.string.sync_upload_only),
                    color = colors.accent,
                    enabled = syncActionsEnabled,
                ) { vm.backupToCloud() }
                SyncActionRow(
                    index = 6,
                    total = 7,
                    text = stringResource(R.string.sync_restore_only),
                    color = colors.accent,
                    enabled = syncActionsEnabled,
                ) { vm.restoreFromCloud() }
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
            SettingGroup {
                val cats = BackupCategory.values()
                cats.forEachIndexed { idx, cat ->
                    SettingSwitchGroupItem(
                        title = stringResource(backupCategoryTitleRes(cat)),
                        summary = stringResource(backupCategoryDescRes(cat)),
                        checked = state.enabledCategories.contains(cat),
                        enabled = state.connected && !isSyncRunning,
                        shape = settingGroupShape(idx, cats.size),
                        onCheckedChange = { vm.setSyncCategoryEnabled(cat, it) },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            SettingCategoryTitle(stringResource(R.string.sync_category_local_backup))
            LocalBackupPlanSettings(vm)
            Spacer(Modifier.height(8.dp))
            SettingGroup {
                SettingNavGroupItem(
                    icon = R.drawable.ic_save_as,
                    title = stringResource(R.string.backup_export_title),
                    summary = stringResource(R.string.backup_export_summary),
                    shape = settingGroupShape(0, 2),
                    onClick = { vm.openExportBackupDialog() },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_import,
                    title = stringResource(R.string.backup_restore_title),
                    summary = stringResource(R.string.backup_restore_summary),
                    shape = settingGroupShape(1, 2),
                    onClick = { restoreBackupLauncher.launch(arrayOf("*/*")) },
                )
            }

            Spacer(Modifier.height(16.dp))
            SettingInfoCard(
                title = stringResource(R.string.sync_backup_info_title),
                text = stringResource(R.string.sync_backup_info_text),
            )

            Spacer(Modifier.height(12.dp))
            SettingInfoCard(
                title = stringResource(R.string.sync_info_title),
                text = stringResource(R.string.sync_info_text),
            )

            Spacer(Modifier.height(60.dp))
        }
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
    SettingGroup {
        SettingNavGroupItem(
            icon = R.drawable.ic_folder,
            title = stringResource(R.string.backup_directory_title),
            summary = plan.label.ifEmpty { stringResource(R.string.backup_directory_hint) },
            shape = settingGroupShape(0, if (configured) 3 else 2),
            onClick = choose,
        )
        if (configured) {
            val labels = listOf(
                stringResource(R.string.backup_schedule_off),
                stringResource(R.string.backup_schedule_daily),
                stringResource(R.string.backup_schedule_weekly),
            )
            SettingDropdownGroupItem(
                title = stringResource(R.string.backup_schedule_title),
                summary = stringResource(R.string.backup_schedule_summary),
                currentText = labels[plan.frequency.ordinal],
                options = labels,
                shape = settingGroupShape(1, 3),
                onSelect = { vm.setLocalBackupFrequency(BackupFrequency.entries[it]) },
            )
            SyncActionRow(
                index = 2,
                total = 3,
                text = stringResource(R.string.backup_directory_clear),
                color = Theme.current.subText,
                enabled = !state.updatingPlan,
            ) { vm.chooseBackupDirectory(null) }
        } else {
            SettingNavGroupItem(
                title = stringResource(R.string.backup_schedule_title),
                summary = stringResource(R.string.backup_schedule_choose_first),
                shape = settingGroupShape(1, 2),
                onClick = choose,
            )
        }
    }
    if (plan.failed || plan.lastSuccess > 0L || state.updatingPlan) {
        val status = when {
            state.updatingPlan -> stringResource(R.string.backup_plan_updating)
            plan.failed -> stringResource(R.string.backup_schedule_failed)
            else -> stringResource(R.string.backup_schedule_last, SyncRelativeTime(plan.lastSuccess))
        }
        Text(
            status,
            color = if (plan.failed) Theme.current.error else Theme.current.subText,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 8.dp, top = 6.dp),
        )
    }
}

@Composable
private fun SyncActionRow(
    index: Int,
    total: Int,
    text: String,
    color: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(settingGroupShape(index, total))
                .background(colors.panel)
                .then(
                    if (enabled) {
                        Modifier
                            .pressScale(interaction, pressedScale = 0.98f)
                            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (enabled) color else colors.subText.copy(alpha = 0.4f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SyncInlineAction(
    text: String,
    color: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .pressScale(interaction, pressedScale = 0.95f)
                .clickable(enabled = enabled, interactionSource = interaction, indication = null, onClick = onClick)
                .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) color else Theme.current.subText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SyncDivider() {
    val colors = Theme.current
    Box(
        modifier =
            Modifier
                .width(1.dp)
                .height(20.dp)
                .background(colors.hairline),
    )
}

@Composable
private fun SyncSummaryItem(
    server: String,
    folder: String,
    username: String,
    passwordSaved: Boolean,
    lastBackupAtMs: Long,
    shape: RoundedCornerShape,
) {
    val colors = Theme.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.panel)
                .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                SyncSummaryLine(stringResource(R.string.sync_summary_server), server)
            }
            Spacer(Modifier.width(8.dp))
            SyncConnectedBadge()
        }
        Spacer(Modifier.height(6.dp))
        SyncSummaryLine(stringResource(R.string.sync_summary_folder), folder.ifEmpty { "/" })
        Spacer(Modifier.height(6.dp))
        val passwordText =
            if (passwordSaved) stringResource(R.string.sync_password_saved) else stringResource(R.string.sync_password_not_saved)
        SyncSummaryLine(stringResource(R.string.sync_summary_username), "$username · $passwordText")
        Spacer(Modifier.height(6.dp))
        SyncSummaryLine(stringResource(R.string.sync_last_backup), SyncRelativeTime(lastBackupAtMs))
    }
}

@Composable
private fun SyncRelativeTime(lastBackupAtMs: Long): String {
    val rel = SyncTimeFormat.relative(System.currentTimeMillis(), lastBackupAtMs) ?: return stringResource(R.string.sync_time_never)
    return when (rel.unit) {
        SyncTimeFormat.Unit.JUST_NOW -> stringResource(R.string.sync_time_just_now)
        SyncTimeFormat.Unit.MINUTES -> stringResource(R.string.sync_time_minutes, rel.value)
        SyncTimeFormat.Unit.HOURS -> stringResource(R.string.sync_time_hours, rel.value)
        SyncTimeFormat.Unit.DAYS -> stringResource(R.string.sync_time_days, rel.value)
    }
}

@Composable
private fun SyncConnectedBadge() {
    val colors = Theme.current
    Box(
        modifier =
            Modifier
                .clip(Theme.cornerShape(6.dp))
                .background(colors.accent.copy(alpha = 0.15f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = stringResource(R.string.sync_connected_badge),
            color = colors.accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SyncSummaryLine(
    label: String,
    value: String,
) {
    val colors = Theme.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, color = colors.subText, fontSize = 12.sp, modifier = Modifier.width(64.dp))
        Text(
            text = value,
            color = colors.text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SyncStatusLine(vm: PaintViewModel) {
    val colors = Theme.current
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
    val colors = Theme.current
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
                    LinearProgressIndicator(
                        progress = { frac },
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
                                .clip(RoundedCornerShape(Theme.corners.xs))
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

@Composable
private fun SyncInputFieldItem(
    label: String,
    value: String,
    placeholder: String,
    shape: RoundedCornerShape,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onValueChange: (String) -> Unit,
) {
    val colors = Theme.current

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.panel)
                .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(4.dp))
        ReTextInput(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = visualTransformation,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = ImeAction.Next,
                ),
        )
    }
}
