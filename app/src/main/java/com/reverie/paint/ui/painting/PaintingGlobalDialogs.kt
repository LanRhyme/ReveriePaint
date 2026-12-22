/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.painting.plugin.PluginConsoleDialog
import com.reverie.paint.ui.painting.plugin.PluginDialogHost
import com.reverie.paint.ui.painting.plugin.PluginParamFormDialog

/**
 * Renders modal confirmation and information dialogs for PaintingPage:
 * Exit Save, Discard Confirm, External Image Import, Toolbar Squeezed,
 * Low Storage Warning, and Brush Import Progress.
 */
@Composable
internal fun PaintingGlobalDialogs(
    vm: PaintViewModel,
    showExitSaveDialog: Boolean,
    showDiscardConfirmDialog: Boolean,
    onCloseExitSaveDialog: () -> Unit,
    onDiscardFromExitSave: () -> Unit,
    onCloseDiscardConfirmDialog: () -> Unit,
) {
    PaintingRevoTheme(vm) {
        if (showExitSaveDialog) {
            val exitContext = LocalContext.current
            val savedToastMsg = stringResource(R.string.toast_project_saved)
            ExitSaveDialog(
                vm = vm,
                onDiscard = onDiscardFromExitSave,
                onSaveAndExit = {
                    onCloseExitSaveDialog()
                    vm.saveProject(vm.docName) {
                        Toast.makeText(exitContext, savedToastMsg, Toast.LENGTH_SHORT).show()
                        vm.goHome()
                    }
                },
                onDismiss = onCloseExitSaveDialog,
            )
        }

        if (showDiscardConfirmDialog) {
            DiscardConfirmDialog(
                onDiscard = {
                    onCloseDiscardConfirmDialog()
                    vm.discardAndExit()
                },
                onDismiss = onCloseDiscardConfirmDialog,
            )
        }

        val droppedImageUri = vm.pendingExternalImageUri
        if (droppedImageUri != null) {
            ExternalImageImportDialog(
                uri = droppedImageUri,
                vm = vm,
                onDismiss = { vm.pendingExternalImageUri = null },
            )
        }

        if (vm.showToolbarSqueezedDialog) {
            ToolbarSqueezedDialog(
                vm = vm,
                onDismiss = { vm.showToolbarSqueezedDialog = false },
            )
        }

        if (vm.showLowStorageDialog) {
            LowStorageDialog(
                message = vm.lowStorageMessage,
                onDismiss = { vm.showLowStorageDialog = false },
            )
        }

        if (vm.showLowMemoryDialog) {
            LowMemoryDialog(
                message = vm.lowMemoryMessage,
                onReleaseAndSave = { vm.releaseCachesAndSave() },
                onDismiss = { vm.showLowMemoryDialog = false },
            )
        }

        vm.brushImportProgress?.let { progress ->
            BrushImportProgressDialog(progress = progress)
        }
    }

    if (vm.collab.showLobbyDialog) {
        com.reverie.paint.ui.painting.collab.CollabLobbyDialog(
            vm = vm,
            onDismiss = { vm.collab.showLobbyDialog = false },
        )
    }

    if (vm.collab.showRoomSheet) {
        com.reverie.paint.ui.painting.collab.CollabRoomSheet(
            vm = vm,
            onDismiss = { vm.collab.showRoomSheet = false },
        )
    }

    if (vm.collab.showEndSaveDialog) {
        com.reverie.paint.ui.painting.collab.CollabEndSaveDialog(vm = vm)
    }

    if (vm.pluginManagerOpen) {
        com.reverie.paint.ui.painting.plugin.PluginManagerDialog(vm = vm)
    }

    // 管理页会自行挂载参数表单，单独打开的弹窗也需要继承绘画页的主题与行高。
    val showForm = vm.pluginFormDialogId != null && !vm.pluginManagerOpen
    if (vm.pluginConsoleOpen || showForm || vm.pluginDialogSession != null) {
        PaintingRevoTheme(vm) {
            if (vm.pluginConsoleOpen) PluginConsoleDialog(vm)
            if (showForm) PluginParamFormDialog(vm)
            PluginDialogHost(vm)
        }
    }

    com.reverie.paint.ui.painting.plugin.PluginExportHost(vm = vm)
}
