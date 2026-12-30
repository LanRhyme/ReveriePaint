// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** A local, explicitly selected set of originals. Independent of the settings and sync categories. */
class ArtworkBackupActions(val select: (ArtworkBackupRequest) -> Unit) {
    var dialog by mutableStateOf<ArtworkBackupDialog?>(null)

    fun dismiss() {
        val current = dialog
        if (current is ArtworkBackupDialog.Progress) current.cancel() else dialog = null
    }
}

data class ArtworkBackupRequest(val extracting: Boolean, val sourceTitle: String, val destinationTitle: String)

enum class ArtworkBackupStep { Inspect, Export, Extract }

sealed interface ArtworkBackupDialog {
    class Progress(val step: ArtworkBackupStep, private val requestCancel: () -> Unit) : ArtworkBackupDialog {
        var fraction by mutableStateOf<Float?>(null)
        var cancelling by mutableStateOf(false)
            private set

        fun cancel() {
            if (cancelling) return
            cancelling = true
            requestCancel()
        }
    }

    /** After publication the result has the actual destination and no further write action. */
    data class Summary(
        val extracting: Boolean,
        val sources: List<String>,
        val destination: String,
        val files: Int,
        val bytes: Long,
        val autosaves: Int,
        val confirm: (() -> Unit)? = null,
    ) : ArtworkBackupDialog

    class Failure(val message: StringResource) : ArtworkBackupDialog
}

@Composable
internal fun ArtworkBackupPreferences(actions: ArtworkBackupActions) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val export = stringResource(Res.string.artwork_backup_export)
    val extract = stringResource(Res.string.artwork_backup_extract)
    val choose = ArtworkBackupRequest(
        false, stringResource(Res.string.artwork_backup_files), stringResource(Res.string.artwork_backup_archive),
    )
    val open = ArtworkBackupRequest(
        true, stringResource(Res.string.artwork_backup_open), stringResource(Res.string.artwork_backup_folder),
    )
    SettingsSection(stringResource(Res.string.artwork_backup_section))
    RevoSettingGroup {
        settingsRow(export, highlight == export) { title ->
            RevoSettingNavigation(
                icon = { Icon(painterResource(Res.drawable.ic_save_as), null) },
                title = title, summary = stringResource(Res.string.artwork_backup_export_note),
                onClick = { actions.select(choose) },
            )
        }
        settingsRow(extract, highlight == extract) { title ->
            RevoSettingNavigation(
                icon = { Icon(painterResource(Res.drawable.ic_import), null) },
                title = title, summary = stringResource(Res.string.artwork_backup_extract_note),
                onClick = { actions.select(open) },
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    RevoSettingInfoCard(
        title = stringResource(Res.string.artwork_backup_limits),
        text = stringResource(Res.string.artwork_backup_scope),
    )
    actions.dialog?.let { ArtworkBackupPrompt(it, actions::dismiss) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtworkBackupPrompt(dialog: ArtworkBackupDialog, dismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val progress = dialog as? ArtworkBackupDialog.Progress
    val summary = dialog as? ArtworkBackupDialog.Summary
    val title = when (dialog) {
        is ArtworkBackupDialog.Progress -> when (dialog.step) {
            ArtworkBackupStep.Inspect -> Res.string.artwork_backup_checking
            ArtworkBackupStep.Export -> Res.string.artwork_backup_writing
            ArtworkBackupStep.Extract -> Res.string.artwork_backup_extracting
        }
        is ArtworkBackupDialog.Summary -> when {
            dialog.confirm == null && dialog.extracting -> Res.string.artwork_backup_extracted
            dialog.confirm == null -> Res.string.artwork_backup_exported
            dialog.extracting -> Res.string.artwork_backup_extract
            else -> Res.string.artwork_backup_export
        }
        is ArtworkBackupDialog.Failure -> Res.string.file_error
    }
    RevoDialogSurface(dismiss, maxWidth = 510.dp, dismissOnBackdropTap = progress == null) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(title), color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            when (dialog) {
                is ArtworkBackupDialog.Progress -> RevoLinearProgressIndicator(dialog.fraction)
                is ArtworkBackupDialog.Summary -> ArtworkSummary(dialog)
                is ArtworkBackupDialog.Failure -> Text(stringResource(dialog.message), color = colors.subText)
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
            val label = when {
                progress?.cancelling == true -> Res.string.artwork_backup_cancelling
                progress != null || summary?.confirm != null -> Res.string.cancel
                else -> Res.string.close
            }
            RevoTextButton(dismiss, enabled = progress?.cancelling != true, contentColor = colors.subText) {
                Text(stringResource(label))
            }
            summary?.confirm?.let { confirm ->
                RevoTextButton(confirm, primary = true) {
                    val action = if (summary.extracting) Res.string.artwork_backup_unpack else Res.string.confirm
                    Text(stringResource(action))
                }
            }
        }
    }
}

@Composable
private fun ArtworkSummary(summary: ArtworkBackupDialog.Summary) {
    val colors = RevoTheme.colors
    Text(
        stringResource(Res.string.artwork_backup_count, summary.files, galleryFileSize(summary.bytes)),
        color = colors.text,
    )
    if (summary.autosaves > 0) {
        Text(stringResource(Res.string.artwork_backup_drafts, summary.autosaves), color = colors.subText)
    }
    if (summary.confirm != null) {
        Text(stringResource(Res.string.artwork_backup_source), color = colors.subText, fontSize = 12.sp)
        for (path in summary.sources.take(3)) Text(path, color = colors.text, fontSize = 13.sp)
        if (summary.sources.size > 3) {
            Text(stringResource(Res.string.artwork_backup_more, summary.sources.size - 3), color = colors.subText)
        }
    }
    Text(stringResource(Res.string.artwork_backup_destination), color = colors.subText, fontSize = 12.sp)
    SelectionContainer { Text(summary.destination, color = colors.text, fontSize = 13.sp) }
    val note = when {
        summary.confirm != null && summary.extracting -> Res.string.artwork_backup_extract_note
        summary.confirm != null -> Res.string.artwork_backup_names
        summary.extracting -> Res.string.artwork_backup_result
        else -> null
    }
    if (note != null) Text(stringResource(note), color = colors.subText, fontSize = 13.sp)
}
