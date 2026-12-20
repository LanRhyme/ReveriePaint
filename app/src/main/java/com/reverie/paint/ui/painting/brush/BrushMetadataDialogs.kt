/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.BrushMetadata
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTextInput
import com.reverie.paint.ui.theme.Morandi

@Composable
internal fun BrushMetadataCard(vm: PaintViewModel, preset: BrushPresetInfo, onExportGroup: () -> Unit) {
    var editing by remember(preset.id) { mutableStateOf(false) }
    val canEdit = !preset.isBuiltIn && !BrushStoreBootstrap.readOnly
    StudioGroupCard(
        title = stringResource(R.string.brush_studio_prop_info_title),
        trailing = {
            if (canEdit) {
                ReTextButton(
                    text = stringResource(R.string.common_edit),
                    icon = R.drawable.ic_pencil,
                    fontSize = 12.sp,
                    onClick = { editing = true },
                )
            }
        },
    ) {
        Text(preset.name, color = Morandi.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (preset.isBuiltIn) {
            Text(stringResource(R.string.brush_studio_prop_builtin_tag), color = Morandi.subText, fontSize = 11.sp)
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
        ReTextButton(
            text = stringResource(R.string.brush_export_group_action),
            icon = R.drawable.ic_export,
            onClick = onExportGroup,
            modifier = Modifier.fillMaxWidth(),
            fontSize = 12.sp,
        )
    }
    if (editing && canEdit) {
        BrushMetadataEditor(vm, preset, onDismiss = { editing = false })
    }
}

@Composable
private fun MetadataValue(label: String, value: String) {
    Text(label, color = Morandi.subText, fontSize = 11.sp)
    Text(value, color = Morandi.text, fontSize = 13.sp)
}

@Composable
private fun MetadataField(label: String, value: String, limit: Int, lines: Int = 1, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Morandi.subText, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("${value.length}/$limit", color = Morandi.subText, fontSize = 11.sp)
    }
    ReTextInput(
        value = value,
        onValueChange = { if (it.length <= limit) onChange(it) },
        modifier = Modifier.semantics { contentDescription = label },
        placeholder = "",
        maxLines = lines,
    )
}

@Composable
private fun BrushMetadataEditor(vm: PaintViewModel, preset: BrushPresetInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val error = stringResource(R.string.brush_metadata_save_failed)
    var author by remember { mutableStateOf(vm.brushAuthor) }
    var version by remember { mutableStateOf(vm.brushVersion) }
    var description by remember { mutableStateOf(vm.brushDescription) }
    ReDialogSurface(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.brush_metadata_edit),
            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Morandi.text,
        )
        Text(preset.name, fontSize = 12.sp, color = Morandi.subText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (vm.brushIsAuthorLocked) {
                MetadataValue(stringResource(R.string.brush_metadata_author_locked), author)
            } else {
                MetadataField(stringResource(R.string.brush_studio_prop_author), author, BrushMetadata.AUTHOR_LIMIT) {
                    author = it
                }
            }
            MetadataField(stringResource(R.string.brush_studio_prop_version), version, BrushMetadata.VERSION_LIMIT) {
                version = it
            }
            MetadataField(
                stringResource(R.string.brush_studio_prop_desc), description,
                BrushMetadata.DESCRIPTION_LIMIT, lines = 4,
            ) { description = it }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                text = stringResource(R.string.common_save),
                primary = true,
                enabled = (vm.brushIsAuthorLocked || author.isNotBlank()) && version.isNotBlank(),
                onClick = {
                    if (!vm.saveBrushMetadata(preset.id, author.trim(), version.trim(), description.trim())) {
                        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                    } else {
                        onDismiss()
                    }
                },
            )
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
    var title by remember { mutableStateOf(groupName) }
    var author by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    val options = BrushExportOptions(title.trim(), author.trim(), description.trim())
    val complete: (Boolean) -> Unit = { success ->
        exporting = false
        if (success) onDismiss()
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(KritaBundleManager.MIME_TYPE)) {
        if (it != null) {
            exporting = true
            vm.exportBrushes(context, selection, options, it, complete)
        }
    }
    ReDialogSurface(onDismissRequest = { if (!exporting) onDismiss() }) {
        Text(
            stringResource(R.string.brush_bundle_title, selection.presets.size),
            color = Morandi.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        )
        Text(stringResource(R.string.brush_bundle_hint), fontSize = 12.sp, color = Morandi.subText)
        if (exporting) {
            Text(
                stringResource(R.string.brush_bundle_exporting), color = Morandi.accent,
                modifier = Modifier.padding(top = 16.dp),
            )
            return@ReDialogSurface
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetadataField(stringResource(R.string.brush_bundle_name), title, 80) { title = it }
            MetadataField(stringResource(R.string.brush_bundle_author), author, BrushMetadata.AUTHOR_LIMIT) {
                author = it
            }
            MetadataField(
                stringResource(R.string.brush_bundle_description), description,
                BrushMetadata.DESCRIPTION_LIMIT, lines = 3,
            ) { description = it }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
            ReTextButton(
                text = stringResource(R.string.common_share),
                enabled = title.isNotBlank(),
                onClick = {
                    exporting = true
                    vm.exportBrushes(context, selection, options, onComplete = complete)
                },
            )
            ReTextButton(
                text = stringResource(R.string.common_save),
                primary = true,
                enabled = title.isNotBlank(),
                onClick = { save.launch(KritaBundleManager.bundleFileName(title)) },
            )
        }
    }
}
