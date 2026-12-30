// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.BackupFrequency
import com.reverie.paint.model.backup.LocalBackupPlan
import com.reverie.paint.model.backup.BackupCategory.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

class SettingsScheduleActions(
    val plan: () -> LocalBackupPlan, val updating: () -> Boolean,
    val choose: (String) -> Unit, val clear: () -> Unit, val setFrequency: (BackupFrequency) -> Unit,
    val export: ((Set<BackupCategory>, () -> Unit) -> Unit)? = null,
)

class SettingsBackupActions(
    val export: (String, Set<BackupCategory>, () -> Unit) -> Unit,
    val inspect: (String, (SettingsBackupPreview) -> Unit) -> Unit,
    val schedule: SettingsScheduleActions? = null,
    val connect: (suspend (String, String, String, String) -> SettingsCloudConnection)? = null,
    val artwork: ArtworkBackupActions? = null,
)

class SettingsBackupPreview(
    val categories: Set<BackupCategory>,
    val restore: (Set<BackupCategory>) -> Boolean,
)

/** Each host supplies its folder picker and scheduler. */
@Composable
fun LocalBackupPreferences(
    onExport: () -> Unit,
    onRestore: () -> Unit,
    summary: String = stringResource(Res.string.backup_restore_summary),
    schedule: (@Composable () -> Unit)? = null,
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    SettingsSection(stringResource(Res.string.sync_category_local_backup))
    if (schedule != null) {
        schedule()
        Spacer(Modifier.height(8.dp))
    }
    val export = stringResource(Res.string.backup_export_title)
    val restore = stringResource(Res.string.backup_restore_title)
    RevoSettingGroup {
        settingsRow(export, highlight == export) { title ->
            RevoSettingNavigation(
                icon = { Icon(painterResource(Res.drawable.ic_save_as), null) },
                title = title, summary = stringResource(Res.string.backup_export_summary),
                onClick = onExport,
            )
        }
        settingsRow(restore, highlight == restore) { title ->
            RevoSettingNavigation(
                icon = { Icon(painterResource(Res.drawable.ic_import), null) },
                title = title, summary = summary, onClick = onRestore,
            )
        }
    }
}

@Composable
fun BackupSelectionHeader(restoring: Boolean, allSelected: Boolean = false, toggleAll: (() -> Unit)? = null) {
    val colors = RevoTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(
                if (restoring) Res.string.backup_restore_dialog_title else Res.string.backup_export_dialog_title,
            ),
            modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.text,
        )
        if (toggleAll != null) {
            Text(
                stringResource(if (allSelected) Res.string.backup_deselect_all else Res.string.backup_select_all),
                fontSize = 13.sp, color = colors.accent, fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(onClick = toggleAll).padding(4.dp),
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    Text(
        stringResource(if (restoring) Res.string.backup_restore_dialog_desc else Res.string.backup_export_dialog_desc),
        fontSize = 13.sp, color = colors.subText, lineHeight = 18.sp,
    )
}

@Composable
fun BackupCategoryRow(
    title: String, summary: String, isChecked: Boolean, estimateText: String = "", onClick: () -> Unit,
) {
    RevoSettingCheckbox(
        title = if (estimateText.isBlank()) title else "$title · $estimateText",
        summary = summary,
        checked = isChecked,
        onCheckedChange = { onClick() },
        modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(RevoTheme.colors.panelHi),
    )
}

@Composable
fun BackupDestination(folder: String, enabled: Boolean, onSaveAs: () -> Unit) {
    Text(
        stringResource(Res.string.backup_export_destination, folder),
        color = RevoTheme.colors.subText, fontSize = 12.sp,
    )
    Spacer(Modifier.height(6.dp))
    RevoTextButton(onClick = onSaveAs, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.backup_save_as))
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
internal fun PortableBackupPreferences(actions: SettingsBackupActions, notify: (String) -> Unit) {
    var export by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<SettingsBackupPreview?>(null) }
    val exportTitle = stringResource(Res.string.backup_export_title)
    val restoreTitle = stringResource(Res.string.backup_restore_title)
    val exported = stringResource(Res.string.backup_export_success_toast)
    val restored = stringResource(Res.string.backup_restore_success_toast)
    val failure = stringResource(Res.string.backup_restore_failed_toast)
    actions.connect?.let {
        PortableCloudSettings(it)
        Spacer(Modifier.height(16.dp))
    }
    LocalBackupPreferences(
        onExport = { export = true },
        onRestore = { actions.inspect(restoreTitle) { preview = it } },
        summary = stringResource(Res.string.backup_portable_summary),
        schedule = actions.schedule?.let { control ->
            {
                val title = stringResource(Res.string.backup_directory_title)
                BackupScheduleSettings(
                    control.plan(), control.updating(), { control.choose(title) }, control.clear, control.setFrequency,
                    stringResource(Res.string.backup_schedule_desktop),
                )
            }
        },
    )
    Spacer(Modifier.height(16.dp))
    RevoSettingInfoCard(
        title = stringResource(Res.string.sync_category_local_backup),
        text = stringResource(Res.string.backup_portable_info),
    )
    actions.artwork?.let { ArtworkBackupPreferences(it) }
    if (export) {
        val available = setOf(PALETTES, SETTINGS_LAYOUT, SHORTCUTS_STYLUS)
        val schedule = actions.schedule
        val destination = schedule?.plan?.invoke()?.label?.takeIf { it.isNotEmpty() && schedule.export != null }
        fun saveAs(selected: Set<BackupCategory>) {
            export = false
            actions.export(exportTitle, selected) { notify(exported) }
        }
        BackupPicker(
            available, restoring = false, dismiss = { export = false },
            destination = destination, saveAs = ::saveAs,
        ) { selected ->
            val direct = schedule?.export
            if (destination != null && direct != null) {
                export = false
                direct(selected) { notify(exported) }
            } else saveAs(selected)
        }
    }
    preview?.let { plan ->
        BackupPicker(plan.categories, restoring = true, dismiss = { preview = null }) { selected ->
            preview = null
            notify(if (plan.restore(selected)) restored else failure)
        }
    }
}

@Composable
private fun BackupPicker(
    available: Set<BackupCategory>, restoring: Boolean, dismiss: () -> Unit,
    destination: String? = null, saveAs: ((Set<BackupCategory>) -> Unit)? = null,
    apply: (Set<BackupCategory>) -> Unit,
) {
    val colors = RevoTheme.colors
    var selected by remember(available) { mutableStateOf(available) }
    RevoDialogSurface(onDismissRequest = dismiss, modifier = Modifier.widthIn(max = 540.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            BackupSelectionHeader(restoring, selected == available) {
                selected = if (selected == available) emptySet() else available
            }
            Spacer(Modifier.height(16.dp))
            for (category in available) {
                val (title, desc) = when (category) {
                    PALETTES -> Res.string.backup_cat_palettes to Res.string.backup_cat_palettes_desc
                    SETTINGS_LAYOUT -> Res.string.backup_cat_settings to Res.string.backup_portable_settings
                    SHORTCUTS_STYLUS -> Res.string.backup_cat_shortcuts to Res.string.backup_portable_input
                    else -> continue
                }
                val checked = category in selected
                BackupCategoryRow(stringResource(title), stringResource(desc), checked) {
                    selected = if (checked) selected - category else selected + category
                }
                Spacer(Modifier.height(8.dp))
            }
            if (destination != null && saveAs != null) {
                BackupDestination(destination, selected.isNotEmpty()) { saveAs(selected) }
            }
            if (restoring) {
                Text(stringResource(Res.string.backup_portable_confirm), fontSize = 12.sp, color = colors.subText)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss, contentColor = colors.subText) { Text(stringResource(Res.string.cancel)) }
                RevoTextButton({ apply(selected) }, primary = true, enabled = selected.isNotEmpty()) {
                    val label = if (restoring) Res.string.backup_action_restore_confirm
                    else Res.string.backup_export_btn
                    Text(stringResource(label))
                }
            }
        }
    }
}
