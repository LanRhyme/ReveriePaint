/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.model.BrushCredits
import com.reverie.paint.studio.PaintingBrushMetadataCard
import com.reverie.paint.studio.PaintingBrushMetadataFields
import com.reverie.paint.studio.BrushBundleDetails
import com.reverie.paint.studio.PaintingBrushExportDialog
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.ReverieBrushArchive
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun BrushMetadataCard(vm: PaintViewModel, preset: BrushPresetInfo, onExportGroup: () -> Unit) {
    var editing by remember(preset.id) { mutableStateOf(false) }
    val canEdit = !preset.isBuiltIn && !BrushStoreBootstrap.readOnly
    val initial = BrushCredits(vm.brushAuthor, vm.brushVersion, vm.brushDescription, vm.brushIsAuthorLocked)
    PaintingBrushMetadataCard(
        preset.name, brushCategoryDisplayName(preset.group), preset.isBuiltIn, initial,
        onEdit = if (canEdit) { { editing = true } } else null,
        onExportGroup = onExportGroup,
    )
    if (editing && canEdit) {
        val context = LocalContext.current
        val error = stringResource(R.string.brush_metadata_save_failed)
        val dismiss = { editing = false }
        PaintInputDialog(onDismissRequest = dismiss, containerColor = RevoTheme.colors.panel) {
            PaintingBrushMetadataFields(preset.name, initial, dismiss) {
                if (vm.saveBrushMetadata(preset.id, it.author, it.version, it.description)) dismiss()
                else Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
internal fun BrushBundleExportDialog(
    vm: PaintViewModel,
    selection: BrushExportSelection,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val groupName = brushCategoryDisplayName(selection.group)
    if (selection.presets.isEmpty()) {
        val empty = stringResource(R.string.brush_group_empty_export)
        LaunchedEffect(selection) {
            Toast.makeText(context, empty, Toast.LENGTH_SHORT).show()
            onDismiss()
        }
        return
    }
    val single = selection.single
    var native by remember { mutableStateOf(true) }
    var details by remember(selection) {
        mutableStateOf(BrushBundleDetails(if (single) selection.presets.single().name else groupName))
    }
    var exporting by remember { mutableStateOf(false) }
    val options = BrushExportOptions(
        details.title.trim(), details.author.trim(), details.description.trim(), single, native,
    )
    val complete: (Boolean) -> Unit = { success ->
        exporting = false
        if (success) onDismiss()
    }
    val mime = if (native) ReverieBrushArchive.MIME else KritaBundleManager.MIME_TYPE
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) {
        if (it != null) {
            exporting = true
            // Save always produces the archive requested by the document picker, even for a bare KPP.
            vm.exportBrushes(context, selection, options.copy(singleFile = false), it, complete)
        }
    }
    PaintingBrushExportDialog(
        details, selection.presets.size, single, exporting,
        onChange = { details = it },
        dismiss = onDismiss,
        save = { save.launch(KritaBundleManager.bundleFileName(details.title, native)) },
        share = {
            exporting = true
            vm.exportBrushes(context, selection, options, onComplete = complete)
        },
        native = native, onFormat = { native = it },
    )
}
