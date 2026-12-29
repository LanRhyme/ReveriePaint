// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.studio.ArtworkPreview
import com.reverie.paint.studio.RecentArtwork
import com.reverie.paint.studio.home.CrashRecoveryContent
import com.reverie.paint.studio.home.homePalette
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import java.io.File
import java.text.DateFormat
import java.util.Date

internal fun recoveryDate(file: File): String = DateFormat.getDateTimeInstance().format(Date(file.lastModified()))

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
    val active = dialog.snapshots.isNotEmpty()
    val empty = !active && dialog.files.isEmpty()
    RevoDialogSurface(dismiss, maxWidth = 540.dp) {
        val title = if (active) Res.string.auto_save_history_title else Res.string.recovery_title
        Text(stringResource(title), color = RevoTheme.colors.text, fontSize = 18.sp)
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).weight(1f, fill = false)) {
            if (active) {
                item { HistoryHint(stringResource(Res.string.snapshot_copy_hint)) }
                items(dialog.snapshots) { snapshot -> SnapshotRow(controller, snapshot) }
            }
            if (empty) item { HistoryHint(stringResource(Res.string.recovery_empty)) }
            if (dialog.files.isNotEmpty()) item { HistoryHint(stringResource(Res.string.recovery_detail)) }
            items(dialog.files) { file ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(recoveryDate(file), Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 13.sp)
                    RevoTextButton({ controller.modal = Modal.DiscardRecovery(file, dialog) }) {
                        Text(stringResource(Res.string.discard))
                    }
                    RevoButton({ controller.restore(file) }) { Text(stringResource(Res.string.recovery_restore)) }
                }
            }
        }
        RevoTextButton(dismiss, Modifier.align(Alignment.End)) {
            Text(stringResource(if (dialog.files.isEmpty()) Res.string.common_close else Res.string.recovery_skip))
        }
    }
}

@Composable
private fun HistoryHint(text: String) {
    Text(text, Modifier.padding(vertical = 6.dp), color = RevoTheme.colors.subText, fontSize = 13.sp)
}

@Composable
private fun SnapshotRow(controller: DesktopController, snapshot: FileVersion) {
    val preview by produceState<ArtworkPreview?>(null, snapshot) {
        value = controller.preview(RecentArtwork(snapshot.path.toString(), "", ""))
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            preview?.image?.let { Image(it, null, Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f)) {
            val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
            val timestamp = date.format(Date(checkNotNull(snapshot.modifiedMillis)))
            Text(timestamp, color = RevoTheme.colors.text, fontSize = 13.sp)
            preview?.let {
                Text("${it.width} × ${it.height} px", color = RevoTheme.colors.subText, fontSize = 12.sp)
            }
        }
        RevoButton({ controller.copySnapshot(snapshot) }) { Text(stringResource(Res.string.snapshot_copy)) }
    }
}
