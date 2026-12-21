/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.LocalBackupStatus
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.BackupDataMerge
import com.reverie.paint.core.backup.ConflictResolution
import com.reverie.paint.core.executeExportBackup
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.pluralStringResource

@Composable
internal fun LocalBackupExportDialog(
    vm: PaintViewModel,
    onSaveAs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val state = vm.localBackupState
    val estimates = state.exportEstimates
    val selectedTotalBytes = remember(state.selectedExportCategories, estimates) {
        state.selectedExportCategories.sumOf { estimates[it]?.totalBytes ?: 0L }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.92f)
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.backup_export_dialog_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.text,
                    )
                    val allSelected = state.selectedExportCategories.size == BackupCategory.values().size
                    Text(
                        text = stringResource(if (allSelected) R.string.backup_deselect_all else R.string.backup_select_all),
                        fontSize = 13.sp,
                        color = colors.accent,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable {
                                state.selectedExportCategories = if (allSelected) {
                                    emptySet()
                                } else {
                                    BackupCategory.values().toSet()
                                }
                            }
                            .padding(4.dp),
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.backup_export_dialog_desc),
                    fontSize = 13.sp,
                    color = colors.subText,
                    lineHeight = 18.sp,
                )

                Spacer(Modifier.height(16.dp))

                for (cat in BackupCategory.values()) {
                    val isChecked = state.selectedExportCategories.contains(cat)
                    val estimate = estimates[cat]
                    val estimateDesc = estimate?.let {
                        stringResource(it.descRes, *it.descArgs)
                    }
                    val estimateLabel = when {
                        estimate != null && estimate.totalBytes > 0L ->
                            "$estimateDesc · ${BackupDataMerge.formatByteSize(estimate.totalBytes)}"
                        estimateDesc != null -> estimateDesc
                        state.isEstimating -> stringResource(R.string.backup_estimate_loading)
                        else -> ""
                    }
                    BackupCategoryItemRow(
                        category = cat,
                        isChecked = isChecked,
                        estimateText = estimateLabel,
                        onClick = {
                            state.selectedExportCategories = if (isChecked) {
                                state.selectedExportCategories - cat
                            } else {
                                state.selectedExportCategories + cat
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (state.isEstimating && estimates.isEmpty()) {
                        stringResource(R.string.backup_estimate_loading)
                    } else {
                        stringResource(
                            R.string.backup_estimate_total,
                            BackupDataMerge.formatByteSize(selectedTotalBytes),
                        )
                    },
                    fontSize = 12.sp,
                    color = colors.subText,
                )

                Spacer(Modifier.height(16.dp))

                val useFolder = state.plan.tree.isNotEmpty()
                if (useFolder) {
                    Text(
                        stringResource(R.string.backup_export_destination, state.plan.label),
                        color = colors.subText,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    ReTextButton(
                        text = stringResource(R.string.backup_save_as),
                        onClick = onSaveAs,
                        enabled = state.selectedExportCategories.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.cancel),
                        onClick = onDismiss,
                        textColor = colors.subText,
                    )
                    Spacer(Modifier.width(10.dp))
                    ReTextButton(
                        text = stringResource(R.string.backup_export_btn),
                        onClick = { if (useFolder) vm.executeExportBackup() else onSaveAs() },
                        primary = true,
                        enabled = state.selectedExportCategories.isNotEmpty(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LocalBackupRestoreDialog(
    vm: PaintViewModel,
    onConfirmRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val state = vm.localBackupState
    val inspection = state.inspectionResult ?: return

    val availableCategories = remember(inspection) {
        inspection.manifest.categories.mapNotNull { BackupCategory.fromIdOrNull(it) }
    }

    val dateFormatted = remember(inspection.manifest.createdAt) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(inspection.manifest.createdAt))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth(0.92f)
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.backup_restore_dialog_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                )

                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.backup_restore_dialog_desc),
                    fontSize = 13.sp,
                    color = colors.subText,
                )

                Spacer(Modifier.height(12.dp))

                // 备份文件信息卡片
                val metaShape = RoundedCornerShape(Theme.corners.md)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(metaShape)
                        .background(colors.panelHi.copy(alpha = 0.5f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.backup_meta_created_at, dateFormatted),
                            fontSize = 12.sp,
                            color = colors.subText,
                        )
                        if (inspection.manifest.appVersion.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.backup_meta_app_version, inspection.manifest.appVersion),
                                fontSize = 12.sp,
                                color = colors.subText,
                            )
                        }
                    }
                    if (inspection.manifest.totalFilesBytes > 0L) {
                        Text(
                            text = stringResource(
                                R.string.backup_meta_size,
                                BackupDataMerge.formatByteSize(inspection.manifest.totalFilesBytes),
                            ),
                            fontSize = 12.sp,
                            color = colors.subText,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 可选恢复的类别清单
                val m = inspection.manifest
                for (cat in availableCategories) {
                    val isChecked = state.selectedRestoreCategories.contains(cat)
                    val detail = when (cat) {
                        BackupCategory.PROJECTS -> stringResource(R.string.backup_detail_projects, m.projects.size)
                        BackupCategory.AUTOSAVE -> if (m.autosaveHistoryCount > 0) {
                            pluralStringResource(R.plurals.backup_detail_autosaves_history, m.autosaves.size, m.autosaves.size, m.autosaveHistoryCount)
                        } else {
                            stringResource(R.string.backup_detail_autosaves, m.autosaves.size)
                        }
                        BackupCategory.BRUSHES -> stringResource(
                            R.string.backup_detail_brushes,
                            m.brushPresets.size,
                            m.brushTips.size + m.brushPatterns.size,
                        )
                        BackupCategory.PALETTES -> pluralStringResource(R.plurals.backup_detail_palettes, m.palettesCount, m.palettesCount)
                        BackupCategory.SETTINGS_LAYOUT -> stringResource(R.string.backup_detail_settings)
                        BackupCategory.SHORTCUTS_STYLUS -> stringResource(R.string.backup_detail_shortcuts, m.shortcutsCount)
                        BackupCategory.REFERENCES_FONTS -> if (m.referencesCount + m.fontsCount + m.models3dCount > 0) {
                            stringResource(
                                R.string.backup_detail_references_detail,
                                m.referencesCount,
                                m.fontsCount,
                                m.models3dCount,
                            )
                        } else {
                            stringResource(R.string.backup_detail_references)
                        }
                        BackupCategory.TIMELAPSE -> stringResource(R.string.backup_detail_timelapse, m.timelapseFramesCount)
                    }
                    BackupCategoryItemRow(
                        category = cat,
                        isChecked = isChecked,
                        estimateText = detail,
                        onClick = {
                            state.selectedRestoreCategories = if (isChecked) {
                                state.selectedRestoreCategories - cat
                            } else {
                                state.selectedRestoreCategories + cat
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                }

                // 冲突解决: 画作同名处理 (保留两者 / 覆盖 / 跳过)
                if (inspection.existingProjectConflicts.isNotEmpty() &&
                    state.selectedRestoreCategories.contains(BackupCategory.PROJECTS)
                ) {
                    Spacer(Modifier.height(10.dp))
                    ConflictResolutionCard(
                        title = stringResource(R.string.backup_conflict_projects_title) +
                            " (${inspection.existingProjectConflicts.size})",
                        selected = state.projectConflictResolution,
                        keepBothLabel = stringResource(R.string.backup_conflict_keep_copy),
                        overwriteLabel = stringResource(R.string.backup_conflict_overwrite),
                        skipLabel = stringResource(R.string.backup_conflict_skip_projects),
                        onSelect = { state.projectConflictResolution = it },
                    )
                }

                // 冲突解决: 笔刷预设同名处理 (跳过 / 保留两者 / 覆盖)
                if (inspection.existingBrushConflicts.isNotEmpty() &&
                    state.selectedRestoreCategories.contains(BackupCategory.BRUSHES)
                ) {
                    Spacer(Modifier.height(10.dp))
                    ConflictResolutionCard(
                        title = stringResource(R.string.backup_conflict_brushes_title) +
                            " (${inspection.existingBrushConflicts.size})",
                        selected = state.brushConflictResolution,
                        keepBothLabel = stringResource(R.string.backup_conflict_keep_copy_brushes),
                        overwriteLabel = stringResource(R.string.backup_conflict_overwrite_brushes),
                        skipLabel = stringResource(R.string.backup_conflict_skip_brushes),
                        onSelect = { state.brushConflictResolution = it },
                    )
                }

                Spacer(Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.cancel),
                        onClick = onDismiss,
                        textColor = colors.subText,
                    )
                    Spacer(Modifier.width(10.dp))
                    ReTextButton(
                        text = stringResource(R.string.backup_action_restore_confirm),
                        onClick = onConfirmRestore,
                        primary = true,
                        enabled = state.selectedRestoreCategories.isNotEmpty(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConflictResolutionCard(
    title: String,
    selected: ConflictResolution,
    keepBothLabel: String,
    overwriteLabel: String,
    skipLabel: String,
    onSelect: (ConflictResolution) -> Unit,
) {
    val colors = Theme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi.copy(alpha = 0.4f))
            .padding(14.dp),
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )
        Spacer(Modifier.height(8.dp))
        ConflictRadioRow(
            title = keepBothLabel,
            selected = selected == ConflictResolution.KEEP_BOTH_COPY,
            onClick = { onSelect(ConflictResolution.KEEP_BOTH_COPY) },
        )
        Spacer(Modifier.height(6.dp))
        ConflictRadioRow(
            title = skipLabel,
            selected = selected == ConflictResolution.SKIP_EXISTING,
            onClick = { onSelect(ConflictResolution.SKIP_EXISTING) },
        )
        Spacer(Modifier.height(6.dp))
        ConflictRadioRow(
            title = overwriteLabel,
            selected = selected == ConflictResolution.OVERWRITE,
            onClick = { onSelect(ConflictResolution.OVERWRITE) },
        )
    }
}

@Composable
internal fun LocalBackupProgressDialog(vm: PaintViewModel) {
    val colors = Theme.current
    val state = vm.localBackupState
    val isInspecting = state.status == LocalBackupStatus.INSPECTING
    val isExporting = state.status == LocalBackupStatus.EXPORTING
    val isRestoring = state.status == LocalBackupStatus.RESTORING

    if (!isInspecting && !isExporting && !isRestoring) return

    val titleText = when {
        isInspecting -> stringResource(R.string.backup_progress_inspecting)
        isExporting -> stringResource(R.string.backup_progress_exporting)
        else -> stringResource(R.string.backup_progress_restoring)
    }
    val hasTotal = !isInspecting && state.totalCount > 0
    val fraction = if (hasTotal) {
        (state.doneCount.toFloat() / state.totalCount.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Box(
            modifier = Modifier
                .width(340.dp)
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (hasTotal) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = colors.accent,
                        trackColor = colors.panelHi,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(
                            R.string.backup_progress_count,
                            state.doneCount.coerceAtMost(state.totalCount),
                            state.totalCount,
                            (fraction * 100f).toInt(),
                        ),
                        fontSize = 12.sp,
                        color = colors.accent,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(44.dp),
                        color = colors.accent,
                        strokeWidth = 3.5.dp,
                    )
                    Spacer(Modifier.height(16.dp))
                }
                Text(
                    text = titleText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
                if (state.currentItem.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = state.currentItem,
                        fontSize = 12.sp,
                        color = colors.subText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LocalBackupOutcomeDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val state = vm.localBackupState
    val outcome = state.lastRestoreOutcome
    if (!state.showOutcomeDialog || outcome == null) return

    val lines = ArrayList<String>()
    if (outcome.restoredProjects > 0 || outcome.copiedProjects > 0 || outcome.skippedProjects > 0) {
        lines.add(
            stringResource(
                R.string.backup_outcome_projects,
                outcome.restoredProjects,
                outcome.copiedProjects,
                outcome.skippedProjects,
            ),
        )
    }
    if (outcome.restoredAutosaves > 0 || outcome.restoredAutosaveHistory > 0) {
        lines.add(
            stringResource(
                R.string.backup_outcome_autosaves,
                outcome.restoredAutosaves,
                outcome.restoredAutosaveHistory,
            ),
        )
    }
    if (outcome.restoredBrushes > 0 || outcome.restoredBrushThumbs > 0 ||
        outcome.restoredBrushOverrides > 0 || outcome.skippedBrushes > 0
    ) {
        lines.add(
            stringResource(
                R.string.backup_outcome_brushes,
                outcome.restoredBrushes,
                outcome.restoredBrushThumbs,
                outcome.restoredBrushOverrides,
                outcome.skippedBrushes,
            ),
        )
    }
    if (outcome.restoredPalettes) {
        lines.add(stringResource(R.string.backup_outcome_palettes))
    }
    if (outcome.restoredPreferences || outcome.restoredCustomBg ||
        outcome.restoredCustomIcons > 0 || outcome.restoredCreationStats
    ) {
        lines.add(stringResource(R.string.backup_outcome_settings))
    }
    if (outcome.restoredShortcuts) {
        lines.add(stringResource(R.string.backup_outcome_shortcuts))
    }
    if (outcome.restoredReferences > 0 || outcome.restoredFonts > 0 || outcome.restored3dModels > 0) {
        lines.add(
            stringResource(
                R.string.backup_outcome_references,
                outcome.restoredReferences,
                outcome.restoredFonts,
                outcome.restored3dModels,
            ),
        )
    }
    if (outcome.restoredTimelapseFrames > 0) {
        lines.add(stringResource(R.string.backup_outcome_timelapse, outcome.restoredTimelapseFrames))
    }
    if (outcome.checksumMismatches > 0) {
        lines.add(pluralStringResource(R.plurals.backup_outcome_checksum_mismatch, outcome.checksumMismatches, outcome.checksumMismatches))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth(0.9f)
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.backup_outcome_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (outcome.errors.isEmpty()) {
                        stringResource(R.string.backup_outcome_subtitle_ok)
                    } else {
                        pluralStringResource(R.plurals.backup_outcome_subtitle_errors, outcome.errors.size, outcome.errors.size)
                    },
                    fontSize = 13.sp,
                    color = if (outcome.errors.isEmpty()) colors.subText else colors.error,
                )
                Spacer(Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(Theme.corners.md))
                        .background(colors.panelHi.copy(alpha = 0.45f))
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (lines.isEmpty()) {
                        Text(
                            text = stringResource(R.string.backup_outcome_none),
                            fontSize = 12.5.sp,
                            color = colors.subText,
                        )
                    } else {
                        for (line in lines) {
                            Text(
                                text = "• $line",
                                fontSize = 12.5.sp,
                                color = colors.text,
                            )
                        }
                    }
                    if (outcome.errors.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.backup_outcome_errors_title),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.error,
                        )
                        for (err in outcome.errors) {
                            Text(
                                text = err,
                                fontSize = 11.5.sp,
                                color = colors.error,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.backup_outcome_done),
                        onClick = onDismiss,
                        primary = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun BackupCategoryItemRow(
    category: BackupCategory,
    isChecked: Boolean,
    estimateText: String,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }

    val titleRes = backupCategoryTitleRes(category)
    val descRes = backupCategoryDescRes(category)

    val rowShape = RoundedCornerShape(Theme.corners.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(if (isChecked) colors.accent.copy(alpha = 0.08f) else colors.panelHi.copy(alpha = 0.35f))
            .border(
                width = 1.dp,
                color = if (isChecked) colors.accent.copy(alpha = 0.4f) else Color.Transparent,
                shape = rowShape,
            )
            .pressScale(interaction, pressedScale = 0.98f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (isChecked) colors.accent else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (isChecked) colors.accent else colors.subText.copy(alpha = 0.5f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (isChecked) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.onAccent),
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(titleRes),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.text,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (estimateText.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = estimateText,
                        fontSize = 11.sp,
                        color = if (isChecked) colors.accent else colors.subText,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(descRes),
                fontSize = 11.sp,
                color = colors.subText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun backupCategoryTitleRes(category: BackupCategory): Int = when (category) {
    BackupCategory.PROJECTS -> R.string.backup_cat_projects
    BackupCategory.AUTOSAVE -> R.string.backup_cat_autosave
    BackupCategory.BRUSHES -> R.string.backup_cat_brushes
    BackupCategory.PALETTES -> R.string.backup_cat_palettes
    BackupCategory.SETTINGS_LAYOUT -> R.string.backup_cat_settings
    BackupCategory.SHORTCUTS_STYLUS -> R.string.backup_cat_shortcuts
    BackupCategory.REFERENCES_FONTS -> R.string.backup_cat_references
    BackupCategory.TIMELAPSE -> R.string.backup_cat_timelapse
}

internal fun backupCategoryDescRes(category: BackupCategory): Int = when (category) {
    BackupCategory.PROJECTS -> R.string.backup_cat_projects_desc
    BackupCategory.AUTOSAVE -> R.string.backup_cat_autosave_desc
    BackupCategory.BRUSHES -> R.string.backup_cat_brushes_desc
    BackupCategory.PALETTES -> R.string.backup_cat_palettes_desc
    BackupCategory.SETTINGS_LAYOUT -> R.string.backup_cat_settings_desc
    BackupCategory.SHORTCUTS_STYLUS -> R.string.backup_cat_shortcuts_desc
    BackupCategory.REFERENCES_FONTS -> R.string.backup_cat_references_desc
    BackupCategory.TIMELAPSE -> R.string.backup_cat_timelapse_desc
}

@Composable
private fun ConflictRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.sm))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .border(
                    width = 1.5.dp,
                    color = if (selected) colors.accent else colors.subText.copy(alpha = 0.5f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            fontSize = 12.sp,
            color = if (selected) colors.text else colors.subText,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
