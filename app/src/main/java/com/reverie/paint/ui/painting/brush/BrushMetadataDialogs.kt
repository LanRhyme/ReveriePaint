/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.studio.StudioGroupCard
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.ReverieBrushArchive
import top.reverienook.revo.ui.RevoSegmentedBar
import com.reverie.paint.core.brushstore.BrushMetadata
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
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
private fun MetadataField(label: String, value: String, limit: Int, lines: Int = 1, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = RevoTheme.colors.subText, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("${value.length}/$limit", color = RevoTheme.colors.subText, fontSize = 11.sp)
    }
    RevoTextInput(
        value = value,
        onValueChange = { if (it.length <= limit) onChange(it) },
        modifier = Modifier.semantics { contentDescription = label },
        placeholder = "",
        maxLines = lines,
    )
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
    val colors = RevoTheme.colors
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
    var title by remember { mutableStateOf(if (single) selection.presets.single().name else groupName) }
    var author by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    val options = BrushExportOptions(title.trim(), author.trim(), description.trim(), single, native)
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
    RevoDialogSurface(onDismissRequest = { if (!exporting) onDismiss() }) {
        Text(
            if (single) stringResource(R.string.brush_export_single, title)
            else stringResource(R.string.brush_bundle_title, selection.presets.size),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        )
        if (exporting) {
            Text(
                stringResource(R.string.brush_bundle_exporting), color = colors.accent,
                modifier = Modifier.padding(top = 16.dp),
            )
            return@RevoDialogSurface
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RevoSegmentedBar(
                2, if (native) 0 else 1, { native = it == 0 }, Modifier.fillMaxWidth().height(36.dp),
            ) { index, selected ->
                Text(
                    stringResource(if (index == 0) R.string.brush_export_native else R.string.brush_export_krita),
                    color = if (selected) colors.onAccent else colors.subText, fontSize = 13.sp,
                )
            }
            Text(
                stringResource(if (native) R.string.brush_native_hint else R.string.brush_krita_hint),
                fontSize = 12.sp, color = colors.subText,
            )
            if (single) return@Column
            Text(stringResource(R.string.brush_bundle_hint), fontSize = 12.sp, color = colors.subText)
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
            RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                Text(stringResource(R.string.common_cancel))
            }
            RevoTextButton(
                enabled = title.isNotBlank(),
                onClick = {
                    exporting = true
                    vm.exportBrushes(context, selection, options, onComplete = complete)
                },
            ) {
                Text(stringResource(R.string.common_share))
            }
            RevoTextButton(
                primary = true,
                enabled = title.isNotBlank(),
                onClick = { save.launch(KritaBundleManager.bundleFileName(title, native)) },
            ) {
                Text(stringResource(R.string.common_save))
            }
        }
    }
}
