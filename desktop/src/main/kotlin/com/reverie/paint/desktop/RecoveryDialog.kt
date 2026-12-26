// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import java.io.File
import java.text.DateFormat
import java.util.Date

internal fun recoveryDate(file: File): String = DateFormat.getDateTimeInstance().format(Date(file.lastModified()))

@Composable
internal fun RecoveryDialog(controller: DesktopController, dialog: Modal.Recovery) {
    val dismiss = { controller.modal = null }
    RevoDialogSurface(dismiss) {
        Text(stringResource(Res.string.recovery_title), color = RevoTheme.colors.text, fontSize = 18.sp)
        Spacer(Modifier.height(10.dp))
        val empty = dialog.files.isEmpty()
        Text(
            stringResource(if (empty) Res.string.recovery_empty else Res.string.recovery_detail),
            color = RevoTheme.colors.subText, fontSize = 13.sp,
        )
        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            dialog.files.forEach { file ->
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
            Text(stringResource(if (empty) Res.string.confirm else Res.string.recovery_skip))
        }
    }
}
