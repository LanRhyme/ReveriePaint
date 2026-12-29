/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.dialog

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.home.CrashRecoveryContent
import com.reverie.paint.ui.home.homePalette
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.revoDialogSurface
import java.io.File

@Composable
fun CrashRecoveryDialog(
    recoveryFile: File,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val displayName = remember(recoveryFile.name) {
        recoveryFile.nameWithoutExtension.removeSuffix(".autosave").removeSuffix(".emergency")
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .revoDialogSurface(
                    containerColor = colors.panel,
                )
                .padding(22.dp),
        ) {
            CrashRecoveryContent(
                displayName, recoveryFile.lastModified(), recoveryFile.length(),
                colors.homePalette(), Theme.cornerShape(14.dp), onRestore, onDismiss,
            )
        }
    }
}
