/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.studio.PaintingBrushNameFields
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.*
import top.reverienook.revo.ui.RevoConfirmDialog
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoTheme

@Composable
private fun BrushNameDialog(
    title: String,
    hint: String,
    name: String,
    onNameChange: (String) -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = name.isNotBlank(),
    note: String? = null,
    error: String? = null,
) {
    PaintInputDialog(onDismissRequest = onDismiss, maxWidth = 360.dp, containerColor = RevoTheme.colors.panel) {
        PaintingBrushNameFields(
            title, hint, name, onNameChange, confirmLabel, onConfirm, onDismiss, enabled, note, error,
        )
    }
}

@Composable
internal fun RenameBrushGroupDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val trimmed = name.trim()
    BrushNameDialog(
        title = stringResource(R.string.brush_group_rename_title),
        hint = stringResource(R.string.brush_group_rename_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_confirm),
        onConfirm = { onRename(trimmed) },
        onDismiss = onDismiss,
        enabled = trimmed.isNotBlank() && trimmed != initialName,
    )
}

internal sealed class BrushPresetAction(val preset: BrushPresetInfo) {
    class Reset(preset: BrushPresetInfo) : BrushPresetAction(preset)
    class Delete(preset: BrushPresetInfo) : BrushPresetAction(preset)
}

@Composable
internal fun BrushPresetActionDialog(vm: PaintViewModel, action: BrushPresetAction, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var running by remember(action) { mutableStateOf(false) }
    val deleting = action is BrushPresetAction.Delete
    val name = action.preset.name
    val success = if (deleting) {
        stringResource(R.string.brush_studio_toast_deleted)
    } else {
        stringResource(R.string.brush_reset_toast, name)
    }
    val failure = stringResource(if (deleting) R.string.brush_delete_failed else R.string.brush_reset_failed, name)

    RevoConfirmDialog(
        icon = {
            Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp))
        },
        title = stringResource(if (deleting) R.string.brush_studio_delete_dialog_title else R.string.brush_reset_action),
        message = stringResource(
            if (deleting) R.string.brush_studio_delete_dialog_msg else R.string.brush_reset_dialog_msg,
            name,
        ),
        cancelText = stringResource(R.string.common_cancel),
        confirmText = stringResource(if (deleting) R.string.common_delete else R.string.common_reset),
        isDestructive = true,
        onDismissRequest = { if (!running) onDismiss() },
        onConfirm = {
            if (running) return@RevoConfirmDialog
            running = true
            val complete: (Boolean) -> Unit = { ok ->
                onDismiss()
                Toast.makeText(context, if (ok) success else failure, Toast.LENGTH_SHORT).show()
            }
            val target = vm.brushPresets.firstOrNull { it.id == action.preset.id }
            when {
                target == null -> complete(false)
                deleting -> if (!vm.deleteBrushPreset(target.index, complete)) complete(false)
                else -> vm.resetBrushPresetToDefault(target.id, complete)
            }
        },
    )
}

@Composable
internal fun NewBrushPresetDialog(
    groups: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
) {
    val selectedGroup = groups.firstOrNull() ?: BrushGroupIds.CUSTOM
    var name by remember { mutableStateOf("") }
    BrushNameDialog(
        title = stringResource(R.string.brush_new_dialog_title),
        hint = stringResource(R.string.brush_new_dialog_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_create),
        onConfirm = { onCreate(name.trim(), selectedGroup) },
        onDismiss = onDismiss,
        note = stringResource(R.string.brush_new_base_template),
    )
}

@Composable
internal fun StudioNewBrushDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    val defaultGroup = stringResource(R.string.brush_preset_custom_tag)
    var name by remember { mutableStateOf("") }
    BrushNameDialog(
        title = stringResource(R.string.brush_studio_new_dialog_title),
        hint = stringResource(R.string.brush_studio_new_dialog_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_create),
        onConfirm = { onCreate(name.trim(), defaultGroup) },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun RenameBrushPresetDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    BrushNameDialog(
        title = stringResource(R.string.brush_studio_rename_dialog_title),
        hint = stringResource(R.string.brush_studio_rename_dialog_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_save),
        onConfirm = { onRename(name.trim()) },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun NewBrushGroupDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val trimmed = name.trim()
    val canonical = canonicalBrushGroupId(trimmed)
    val alreadyExists = canonical.isNotEmpty() && (canonical in existing || canonical in BrushGroupIds.BUILT_IN)
    BrushNameDialog(
        title = stringResource(R.string.brush_new_group_title),
        hint = stringResource(R.string.brush_new_group_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_create),
        onConfirm = { onCreate(trimmed) },
        onDismiss = onDismiss,
        enabled = trimmed.isNotBlank() && !alreadyExists,
        error = if (alreadyExists) stringResource(R.string.brush_group_already_exists) else null,
    )
}
