/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.studio.StudioGroupCard
import com.reverie.paint.studio.BrushBundleDetails
import com.reverie.paint.studio.PaintingBrushMetadataField
import com.reverie.paint.studio.PaintingBrushExportDialog
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.ReverieBrushArchive
import com.reverie.paint.core.brushstore.BrushMetadata
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun BrushMetadataCard(vm: PaintViewModel, preset: BrushPresetInfo, onExportGroup: () -> Unit) {
    var editing by remember(preset.id) { mutableStateOf(false) }
    val canEdit = !preset.isBuiltIn && !BrushStoreBootstrap.readOnly
    StudioGroupCard(
        title = stringResource(R.string.brush_studio_prop_info_title),
        trailing = {
            if (canEdit) {
                RevoTextButton(onClick = { editing = true }) {
                    Icon(painterResource(R.drawable.ic_pencil), null, Modifier.size(16.dp))
                    Text(stringResource(R.string.common_edit), fontSize = 12.sp)
                }
            }
        },
    ) {
        Text(preset.name, color = RevoTheme.colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (preset.isBuiltIn) {
            Text(
                stringResource(R.string.brush_studio_prop_builtin_tag),
                color = RevoTheme.colors.subText,
                fontSize = 11.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                MetadataValue(stringResource(R.string.brush_studio_prop_author), vm.brushAuthor)
            }
            Column(Modifier.weight(1f)) {
                MetadataValue(stringResource(R.string.brush_studio_prop_version), vm.brushVersion)
            }
        }
        MetadataValue(stringResource(R.string.brush_studio_prop_group), brushCategoryDisplayName(preset.group))
        if (vm.brushDescription.isNotBlank()) {
            MetadataValue(stringResource(R.string.brush_studio_prop_desc), vm.brushDescription)
        }
        RevoTextButton(onClick = onExportGroup, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_export), null, Modifier.size(16.dp))
            Text(stringResource(R.string.brush_export_group_action), fontSize = 12.sp)
        }
    }
    if (editing && canEdit) {
        BrushMetadataEditor(vm, preset, onDismiss = { editing = false })
    }
}

@Composable
private fun MetadataValue(label: String, value: String) {
    Text(label, color = RevoTheme.colors.subText, fontSize = 11.sp)
    Text(value, color = RevoTheme.colors.text, fontSize = 13.sp)
}

@Composable
private fun BrushMetadataEditor(vm: PaintViewModel, preset: BrushPresetInfo, onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    val error = stringResource(R.string.brush_metadata_save_failed)
    var author by remember { mutableStateOf(vm.brushAuthor) }
    var version by remember { mutableStateOf(vm.brushVersion) }
    var description by remember { mutableStateOf(vm.brushDescription) }
    PaintInputDialog(onDismissRequest = onDismiss, containerColor = colors.panel) {
        Text(
            stringResource(R.string.brush_metadata_edit),
            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.text,
        )
        Text(preset.name, fontSize = 12.sp, color = colors.subText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (vm.brushIsAuthorLocked) {
                MetadataValue(stringResource(R.string.brush_metadata_author_locked), author)
            } else {
                PaintingBrushMetadataField(
                    stringResource(R.string.brush_studio_prop_author), author, BrushMetadata.AUTHOR_LIMIT,
                ) {
                    author = it
                }
            }
            PaintingBrushMetadataField(
                stringResource(R.string.brush_studio_prop_version), version, BrushMetadata.VERSION_LIMIT,
            ) {
                version = it
            }
            PaintingBrushMetadataField(
                stringResource(R.string.brush_studio_prop_desc), description,
                BrushMetadata.DESCRIPTION_LIMIT, lines = 4,
            ) { description = it }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                Text(stringResource(R.string.common_cancel))
            }
            Spacer(Modifier.width(8.dp))
            RevoTextButton(
                primary = true,
                enabled = (vm.brushIsAuthorLocked || author.isNotBlank()) && version.isNotBlank(),
                onClick = {
                    if (!vm.saveBrushMetadata(preset.id, author.trim(), version.trim(), description.trim())) {
                        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                    } else {
                        onDismiss()
                    }
                },
            ) {
                Text(stringResource(R.string.common_save))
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
