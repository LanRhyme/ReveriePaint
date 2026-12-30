// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.desktop.files.RecentPreview
import com.reverie.paint.studio.home.AutoSaveClearConfirmDialog
import com.reverie.paint.studio.home.AutoSaveHistoryActions
import com.reverie.paint.studio.home.AutoSaveRestoreConfirmDialog
import com.reverie.paint.studio.home.AutoSaveSnapshotCard
import com.reverie.paint.studio.home.CrashRecoveryContent
import com.reverie.paint.studio.home.homePalette
import com.reverie.paint.studio.home.snapshotHistorySummary
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun recoveryDate(version: FileVersion): String =
    DateFormat.getDateTimeInstance().format(Date(checkNotNull(version.modifiedMillis)))

@Composable
internal fun StartupRecoveryDialog(draft: RecoveryStore.Draft, restore: (File) -> Unit, dismiss: () -> Unit) {
    val colors = homePalette()
    RevoDialogSurface(dismiss, maxWidth = 480.dp, containerColor = colors.panel) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // Desktop checkpoints use private slot numbers and carry no original filename.
            CrashRecoveryContent(
                stringResource(Res.string.gallery_status_autosave), draft.modifiedMillis, draft.sizeBytes,
                colors, RoundedCornerShape(RevoTheme.corners.md), { restore(draft.file) }, dismiss,
            )
        }
    }
}

@Composable
internal fun RecoveryDialog(controller: DesktopController, dialog: Modal.Recovery) {
    val dismiss = { controller.modal = null }
    val colors = homePalette()
    var showClearConfirm by remember(dialog) { mutableStateOf(false) }
    var pendingRestore by remember(dialog) { mutableStateOf<FileVersion?>(null) }
    val artwork = controller.session.source?.nameWithoutExtension ?: controller.name
    val draft = stringResource(Res.string.gallery_status_autosave)
    val empty = dialog.snapshots.isEmpty() && dialog.files.isEmpty()
    RevoDialogSurface(dismiss, maxWidth = 600.dp, containerColor = colors.panel) {
        val limit = controller.state.autoSaveMaxSnapshots
        val count = dialog.snapshots.size + dialog.files.size
        val total = remember(dialog) {
            dialog.snapshots.sumOf { it.sizeBytes ?: 0L } + dialog.files.sumOf { it.sizeBytes ?: 0L }
        }
        val summary = snapshotHistorySummary(
            count, limit, String.format(Locale.getDefault(), "%.1f", total / (1024.0 * 1024.0)),
            includesOtherSessions = dialog.files.isNotEmpty(),
        )
        val actions: @Composable () -> Unit = {
            AutoSaveHistoryActions(
                colors, RoundedCornerShape(RevoTheme.corners.sm), limit, controller::updateSnapshotLimit,
                hasSnapshots = !empty, onClear = { showClearConfirm = true },
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 416.dp
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(colors.panelHi),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.History, null, Modifier.size(22.dp), tint = colors.accent)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(Res.string.auto_save_history_title), color = colors.text,
                            fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            summary, color = colors.subText,
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (!compact) {
                        actions()
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(colors.panelHi).clickable(onClick = dismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, stringResource(Res.string.common_close), Modifier.size(18.dp), tint = colors.icon)
                    }
                }
                if (compact) {
                    Spacer(Modifier.height(10.dp))
                    actions()
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (empty) {
            Column(
                Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(RevoTheme.corners.lg))
                    .background(colors.panelHi),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.History, null, Modifier.size(42.dp), tint = colors.subText)
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(Res.string.auto_save_history_empty), color = colors.subText,
                    fontSize = 15.sp, fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(4.dp))
                Text(stringResource(Res.string.auto_save_history_empty_sub), color = colors.subText.copy(alpha = .7f), fontSize = 12.sp)
            }
        } else {
            val scroll = rememberLazyListState()
            Box(Modifier.fillMaxWidth().heightIn(max = 530.dp).weight(1f, fill = false)) {
                LazyColumn(Modifier.fillMaxWidth(), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (dialog.snapshots.isNotEmpty()) {
                        items(dialog.snapshots, key = { it.path.toString() }) { snapshot ->
                            SnapshotRow(controller, snapshot, artwork) { pendingRestore = snapshot }
                        }
                    }
                    if (dialog.files.isNotEmpty()) {
                        item { HistoryHint(stringResource(Res.string.recovery_detail)) }
                        items(dialog.files, key = { it.path.toString() }) { version ->
                            SnapshotRow(controller, version, draft, dialog) { pendingRestore = version }
                        }
                    }
                }
                RevoTopRightScrollIndicator(listState = scroll, topPadding = 6.dp, endPadding = 4.dp)
            }
        }
    }
    pendingRestore?.let { version ->
        val displayName = if (version in dialog.files) draft else artwork
        val copyName = stringResource(Res.string.project_default_copy_name, displayName) +
            "." + version.path.toFile().extension
        AutoSaveRestoreConfirmDialog(
            displayName, controller.state.document.modified, colors,
            onDismiss = { pendingRestore = null },
            onRestoreReplace = {
                pendingRestore = null
                controller.restoreHistory(dialog, version)
            },
            onRestoreAsCopy = {
                pendingRestore = null
                controller.copyHistory(dialog, version, copyName)
            },
        )
    }
    if (showClearConfirm) {
        AutoSaveClearConfirmDialog(
            onConfirm = {
                showClearConfirm = false
                controller.clearRecoveryHistory(dialog)
            },
            onDismiss = { showClearConfirm = false },
        )
    }
}

@Composable
private fun HistoryHint(text: String) {
    Text(text, color = RevoTheme.colors.subText, fontSize = 13.sp)
}

@Composable
private fun SnapshotRow(
    controller: DesktopController, version: FileVersion, name: String,
    abandoned: Modal.Recovery? = null, onRestore: () -> Unit,
) {
    val preview by produceState<RecentPreview?>(null, version) {
        value = controller.recoveryPreview(version)
    }
    AutoSaveSnapshotCard(
        displayName = name, timestamp = checkNotNull(version.modifiedMillis), fileSize = checkNotNull(version.sizeBytes),
        strokeCount = preview?.strokes, layerCount = preview?.layers, thumbnail = preview?.image,
        isEmergency = false, colors = homePalette(),
        cardShape = RoundedCornerShape(RevoTheme.corners.lg), thumbShape = RoundedCornerShape(RevoTheme.corners.md),
        badgeShape = RoundedCornerShape(RevoTheme.corners.xs),
        onRestore = onRestore,
        onDelete = if (abandoned == null) null else {
            { controller.modal = Modal.DiscardRecovery(version, abandoned) }
        },
    )
}
