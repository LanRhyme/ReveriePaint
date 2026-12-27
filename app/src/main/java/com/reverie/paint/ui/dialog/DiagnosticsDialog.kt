// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.DiagnosticsManager
import com.reverie.paint.studio.home.DiagnosticsPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiagnosticsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val success = stringResource(R.string.diagnostics_save_success_toast)
    val failure = stringResource(R.string.diagnostics_save_failed_toast)
    val scope = rememberCoroutineScope()
    val report by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) { DiagnosticsManager.generateDiagnosticsReport(context) }
    }
    DiagnosticsPreview(
        report = report, onDismiss = onDismiss,
        save = { content ->
            scope.launch {
                val path = withContext(Dispatchers.IO) { DiagnosticsManager.exportReportToDownloads(context, content) }
                val message = if (path == null) failure else String.format(success, path)
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        },
        secondary = { DiagnosticsManager.shareReport(context, it) },
    )
}
