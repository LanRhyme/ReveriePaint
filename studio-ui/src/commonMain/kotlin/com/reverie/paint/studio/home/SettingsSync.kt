// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.sync.SyncCredentials
import com.reverie.paint.model.sync.SyncTimeFormat
import com.reverie.paint.model.backup.BackupFrequency
import com.reverie.paint.model.backup.LocalBackupPlan
import com.reverie.paint.studio.resources.*
import kotlin.time.Clock
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun SyncServerSettings(
    editing: Boolean, connected: Boolean, testing: Boolean, canEdit: Boolean,
    serverUrl: String, remoteFolder: String, username: String, hasSavedPassword: Boolean, lastBackupAtMs: Long,
    onConnect: (String, String, String, String) -> Unit, onEdit: () -> Unit, onClose: () -> Unit,
    onTest: () -> Unit, onDisconnect: () -> Unit,
    inputGuard: @Composable () -> Modifier = { Modifier }, statusLine: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    val highlight = LocalSettingsSelection.current?.highlightTitle
    SettingsSection(stringResource(Res.string.sync_category_server))
    val connect = stringResource(Res.string.sync_connect_entry)
    when {
        editing -> {
            var draftServer by remember { mutableStateOf(serverUrl) }
            var draftFolder by remember { mutableStateOf(remoteFolder) }
            var draftUser by remember { mutableStateOf(username) }
            var draftPass by remember { mutableStateOf("") }
            val server = stringResource(Res.string.sync_field_server)
            val folder = stringResource(Res.string.sync_field_folder)
            val user = stringResource(Res.string.sync_field_username)
            val password = stringResource(Res.string.sync_field_password)
            RevoSettingGroup {
                settingsRow(server, highlight == server) { label ->
                    SettingsTextInput(
                        label, draftServer, { draftServer = it },
                        inputGuard = inputGuard,
                        placeholder = stringResource(Res.string.sync_field_server_placeholder),
                        keyboardType = KeyboardType.Uri,
                    )
                }
                settingsRow(folder, highlight == folder) { label ->
                    SettingsTextInput(
                        label, draftFolder, { draftFolder = it },
                        inputGuard = inputGuard,
                        placeholder = stringResource(Res.string.sync_field_folder_hint),
                    )
                }
                settingsRow(user, highlight == user) { label ->
                    SettingsTextInput(
                        label, draftUser, { draftUser = it },
                        inputGuard = inputGuard,
                        placeholder = stringResource(Res.string.sync_field_username_placeholder),
                    )
                }
                settingsRow(password, highlight == password) { label ->
                    val keepPassword = hasSavedPassword && draftUser == username &&
                        SyncCredentials.normalizeServerUrl(draftServer) == serverUrl
                    SettingsTextInput(
                        label, draftPass, { draftPass = it },
                        inputGuard = inputGuard,
                        placeholder = stringResource(
                            if (keepPassword) Res.string.sync_password_keep_hint
                            else Res.string.sync_field_password_placeholder,
                        ),
                        keyboardType = KeyboardType.Password,
                        visualTransformation = PasswordVisualTransformation(),
                        imeAction = ImeAction.Done,
                    )
                }
            }

            Text(
                stringResource(Res.string.sync_folder_help),
                color = colors.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Spacer(Modifier.height(8.dp))
            RevoSettingGroup {
                settingsRow(connect, highlight == connect) {
                    SyncAction(
                        text = stringResource(
                            if (testing) Res.string.sync_status_testing else Res.string.sync_connect_action,
                        ),
                        enabled = canEdit,
                    ) { onConnect(draftServer, draftUser, draftPass, draftFolder) }
                }
                item {
                    SyncAction(stringResource(Res.string.cancel), color = colors.subText, enabled = !testing) {
                        onClose()
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // 编辑态同样要显示连接状态/失败原因, 否则连接失败时界面毫无反馈
            statusLine()
        }

        connected -> {
            RevoSettingCard {
                SyncSummaryItem(
                    server = SyncCredentials.redactServerUrl(serverUrl),
                    folder = remoteFolder,
                    username = username,
                    passwordSaved = hasSavedPassword,
                    lastBackupAtMs = lastBackupAtMs,
                )
            }

            Spacer(Modifier.height(8.dp))
            RevoSettingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SyncAction(
                        stringResource(Res.string.sync_test_connection),
                        enabled = canEdit,
                        modifier = Modifier.weight(1f),
                    ) { onTest() }
                    SyncAction(
                        stringResource(Res.string.sync_edit),
                        enabled = canEdit,
                        modifier = Modifier.weight(1f).settingsAnchor(connect),
                    ) { onEdit() }
                    SyncAction(
                        stringResource(Res.string.sync_disconnect),
                        color = colors.error,
                        enabled = canEdit,
                        modifier = Modifier.weight(1f),
                    ) { onDisconnect() }
                }
            }

            Spacer(Modifier.height(8.dp))
            statusLine()

        }

        else -> {
            RevoSettingGroup {
                settingsRow(connect, highlight == connect) { title ->
                    SyncAction(title) { onEdit() }
                }
            }
            Spacer(Modifier.height(8.dp))
            statusLine()
        }
    }
}

fun RevoSettingGroupScope.syncTransfers(
    enabled: Boolean, onSync: () -> Unit, onUpload: () -> Unit, onRestore: () -> Unit,
) {
    item {
        SyncAction(stringResource(Res.string.sync_now), enabled = enabled) { onSync() }
    }
    item {
        SyncAction(stringResource(Res.string.sync_upload_only), enabled = enabled) {
            onUpload()
        }
    }
    item {
        SyncAction(stringResource(Res.string.sync_restore_only), enabled = enabled) {
            onRestore()
        }
    }
}

@Composable
fun BackupScheduleSettings(
    plan: LocalBackupPlan, updating: Boolean, choose: () -> Unit, clear: () -> Unit,
    setFrequency: (BackupFrequency) -> Unit,
    summary: String = stringResource(Res.string.backup_schedule_summary),
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val configured = plan.tree.isNotEmpty()
    val directory = stringResource(Res.string.backup_directory_title)
    val schedule = stringResource(Res.string.backup_schedule_title)
    RevoSettingGroup {
        settingsRow(directory, highlight == directory) { title ->
            RevoSettingNavigation(
                title = title,
                icon = { Icon(painterResource(Res.drawable.ic_folder), null) },
                summary = plan.label.ifEmpty { stringResource(Res.string.backup_directory_hint) },
                enabled = !updating,
                onClick = choose,
            )
        }
        settingsRow(schedule, highlight == schedule) { title ->
            if (configured) {
                RevoSettingDropdown(
                    title = title,
                    summary = summary,
                    selectedIndex = plan.frequency.ordinal,
                    options = listOf(
                        stringResource(Res.string.backup_schedule_off),
                        stringResource(Res.string.backup_schedule_daily),
                        stringResource(Res.string.backup_schedule_weekly),
                    ),
                    enabled = !updating,
                    onSelect = { setFrequency(BackupFrequency.entries[it]) },
                )
            } else {
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(Res.string.backup_schedule_choose_first),
                    enabled = !updating,
                    onClick = choose,
                )
            }
        }
        if (configured) {
            item {
                SyncAction(
                    text = stringResource(Res.string.backup_directory_clear),
                    color = RevoTheme.colors.subText,
                    enabled = !updating,
                ) { clear() }
            }
        }
    }
    if (plan.failed || plan.lastSuccess > 0L || updating) {
        val status = when {
            updating -> stringResource(Res.string.backup_plan_updating)
            plan.failed -> stringResource(Res.string.backup_schedule_failed)
            else -> stringResource(Res.string.backup_schedule_last, SyncRelativeTime(plan.lastSuccess))
        }
        Text(
            status,
            color = if (plan.failed) RevoTheme.colors.error else RevoTheme.colors.subText,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 8.dp, top = 6.dp),
        )
    }
}

@Composable
private fun SyncAction(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = RevoTheme.colors.accent,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    RevoTextButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        containerColor = Color.Transparent,
        contentColor = color,
        enabled = enabled,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SyncSummaryItem(
    server: String,
    folder: String,
    username: String,
    passwordSaved: Boolean,
    lastBackupAtMs: Long,
) {
    Column(
        modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                SyncSummaryLine(stringResource(Res.string.sync_summary_server), server)
            }
            Spacer(Modifier.width(8.dp))
            RevoBadge(stringResource(Res.string.sync_connected_badge))
        }
        Spacer(Modifier.height(6.dp))
        SyncSummaryLine(stringResource(Res.string.sync_summary_folder), folder.ifEmpty { "/" })
        Spacer(Modifier.height(6.dp))
        val passwordText =
            stringResource(if (passwordSaved) Res.string.sync_password_saved else Res.string.sync_password_not_saved)
        SyncSummaryLine(stringResource(Res.string.sync_summary_username), "$username · $passwordText")
        Spacer(Modifier.height(6.dp))
        SyncSummaryLine(stringResource(Res.string.sync_last_backup), SyncRelativeTime(lastBackupAtMs))
    }
}

@Composable
private fun SyncRelativeTime(lastBackupAtMs: Long): String {
    val rel = SyncTimeFormat.relative(Clock.System.now().toEpochMilliseconds(), lastBackupAtMs)
        ?: return stringResource(Res.string.sync_time_never)
    return when (rel.unit) {
        SyncTimeFormat.Unit.JUST_NOW -> stringResource(Res.string.sync_time_just_now)
        SyncTimeFormat.Unit.MINUTES -> stringResource(Res.string.sync_time_minutes, rel.value)
        SyncTimeFormat.Unit.HOURS -> stringResource(Res.string.sync_time_hours, rel.value)
        SyncTimeFormat.Unit.DAYS -> stringResource(Res.string.sync_time_days, rel.value)
    }
}

@Composable
private fun SyncSummaryLine(
    label: String,
    value: String,
) {
    val colors = RevoTheme.colors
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
