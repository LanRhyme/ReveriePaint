// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.BackupCategory.*
import com.reverie.paint.model.backup.SettingsTransfer
import com.reverie.paint.studio.resources.*
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

class SettingsConnectionFailure(val reason: StringResource) : Exception()

class SettingsCloudConnection(
    val server: String, val username: String, val folder: String,
    val test: suspend () -> Unit,
    val inspect: suspend (SettingsTransfer, Set<BackupCategory>) -> SettingsCloudReview,
)

class SettingsCloudReview(
    val mode: SettingsTransfer, val categories: Set<BackupCategory>,
    val writes: Int, val replacements: Int, val apply: suspend () -> Unit,
)

private val cloudScopes = mapOf(
    PALETTES to (Res.string.backup_cat_palettes to Res.string.backup_cat_palettes_desc),
    SETTINGS_LAYOUT to (Res.string.backup_cat_settings to Res.string.backup_portable_settings),
    SHORTCUTS_STYLUS to (Res.string.backup_cat_shortcuts to Res.string.backup_portable_input),
)

private val SettingsTransfer.title get() = when (this) {
    SettingsTransfer.UPLOAD -> Res.string.sync_upload_only
    SettingsTransfer.RESTORE -> Res.string.sync_restore_only
    SettingsTransfer.TWO_WAY -> Res.string.sync_now
}

@Composable
internal fun PortableCloudSettings(connect: suspend (String, String, String, String) -> SettingsCloudConnection) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<SettingsCloudConnection?>(null) }
    var editing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<SettingsCloudReview?>(null) }
    var selected by remember(session) { mutableStateOf(emptySet<BackupCategory>()) }
    var lastBackup by remember(session) { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf<StringResource?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var result by remember { mutableStateOf<StringResource?>(null) }
    val link = session
    val enabled = link != null && !editing && busy == null && pending == null

    fun perform(progress: StringResource, failure: StringResource, action: suspend () -> Unit) {
        if (busy != null) return
        busy = progress
        error = null
        result = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: SettingsConnectionFailure) {
                error = failure.reason
            } catch (_: Exception) {
                // Never display, persist or log untrusted server messages, endpoint URLs or authentication data.
                error = failure
            } finally {
                busy = null
            }
        }
    }
    fun inspect(mode: SettingsTransfer) {
        if (link == null || !enabled || selected.isEmpty()) return
        val categories = selected
        perform(Res.string.sync_preparing, Res.string.sync_check_failed) {
            pending = link.inspect(mode, categories)
        }
    }
    SyncServerSettings(
        editing, link != null, busy == Res.string.sync_status_testing, busy == null,
        link?.server.orEmpty(), link?.folder.orEmpty(), link?.username.orEmpty(), false, lastBackup,
        onConnect = { server, user, password, folder ->
            perform(Res.string.sync_status_testing, Res.string.sync_status_failed) {
                session = connect(server, user, password, folder)
                editing = false
                result = Res.string.sync_status_ok
            }
        },
        onEdit = {
            editing = true
            selected = emptySet()
            error = null
            result = null
        },
        onClose = {
            editing = false
            error = null
        },
        onTest = {
            if (link != null) perform(Res.string.sync_status_testing, Res.string.sync_status_failed) {
                link.test()
                result = Res.string.sync_status_ok
            }
        },
        onDisconnect = {
            session = null
            error = null
            result = null
        },
    ) {
        val label = busy ?: error ?: result
        if (label != null) {
            Text(
                stringResource(label), color = if (error == null) RevoTheme.colors.accent else RevoTheme.colors.error,
                modifier = Modifier.padding(start = 6.dp), fontSize = 12.sp,
            )
        }
        Text(
            stringResource(Res.string.sync_session_info), color = RevoTheme.colors.subText, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }

    SettingsSection(stringResource(Res.string.sync_category_backup))
    RevoSettingGroup {
        syncTransfers(
            enabled && selected.isNotEmpty(), { inspect(SettingsTransfer.TWO_WAY) },
            { inspect(SettingsTransfer.UPLOAD) }, { inspect(SettingsTransfer.RESTORE) },
        )
    }
    if (link == null) {
        Text(
            stringResource(Res.string.sync_backup_locked_hint), color = RevoTheme.colors.subText,
            modifier = Modifier.padding(start = 6.dp, top = 6.dp), fontSize = 12.sp,
        )
    }
    SettingsSection(stringResource(Res.string.sync_category_scopes))
    RevoSettingGroup {
        for ((category, labels) in cloudScopes) {
            item(key = category) {
                RevoSettingSwitch(
                    title = stringResource(labels.first), summary = stringResource(labels.second),
                    checked = category in selected, enabled = enabled,
                    onCheckedChange = { selected = if (it) selected + category else selected - category },
                )
            }
        }
    }
    pending?.let { plan ->
        val target = listOfNotNull(link?.server, link?.folder?.takeIf(String::isNotBlank)).joinToString("/")
        val labels = plan.categories.map { stringResource(cloudScopes.getValue(it).first) }.joinToString(" · ")
        val description = when (plan.mode) {
            SettingsTransfer.RESTORE -> stringResource(Res.string.backup_portable_confirm)
            SettingsTransfer.UPLOAD -> stringResource(Res.string.sync_review_upload, plan.writes, plan.replacements)
            SettingsTransfer.TWO_WAY -> stringResource(Res.string.sync_review_both, plan.writes, plan.replacements)
        }
        RevoConfirmDialog(
            stringResource(plan.mode.title), "$target\n$labels\n\n$description",
            stringResource(Res.string.common_confirm), stringResource(Res.string.cancel),
            onConfirm = {
                pending = null
                perform(Res.string.sync_applying, Res.string.sync_apply_failed) {
                    plan.apply()
                    if (plan.writes > 0) lastBackup = Clock.System.now().toEpochMilliseconds()
                    selected = emptySet()
                    result = Res.string.sync_apply_done
                }
            },
            onDismissRequest = { pending = null },
        )
    }
}
