// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.isSelectionLabel
import com.reverie.paint.model.LayerComp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** The host resolves each saved comp by ID again after any queued document edits. */
sealed interface CompEdit {
    data class Capture(val name: String, val style: Boolean, val replace: LayerComp? = null) : CompEdit
    data class Rename(val comp: LayerComp, val name: String) : CompEdit
    data class Delete(val comp: LayerComp) : CompEdit
    data class IncludeNew(val enabled: Boolean) : CompEdit
    data class Apply(val comp: LayerComp) : CompEdit
}

fun StudioState.canUseLayerComps(): Boolean {
    val display = flipbook.display
    if (!available(Command.PickLayer) || layerOpacity.dragging || display.solo != null) return false
    // Preserve the existing rule for an unpinned single-frame preview.
    return display.mode != FrameMode.CURRENT || display.pin || display.projection(document) == null
}

private const val COMP_NAME_LENGTH = 60

@Composable
internal fun StudioLayerComps(state: StudioState, dismiss: () -> Unit, edit: (CompEdit) -> Unit) {
    StudioInputDialogEffect(state)
    val colors = RevoTheme.colors
    val comps = state.layerComps
    DisposableEffect(state) { onDispose { state.layerCompExported = false } }
    val list = rememberLazyListState()
    val enabled = state.canUseLayerComps()
    val export = state.exportLayerComps
    val canPreview = state.layerCompPreview != null
    var page by remember { mutableStateOf<String?>(null) }
    val progress = state.layerCompProgress
    if (progress != null) {
        StudioRenderProgress(progress, state.cancelLayerCompExport)
        return
    }
    val index = if (page == null) -1 else comps.items.indexOfFirst { it.id == page }
    if (index >= 0 && canPreview) {
        CompPreviewPage(
            state, index, back = { page = null }, show = { page = it.id }, apply = { edit(CompEdit.Apply(it)) },
        )
        return
    }
    var editing by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf<LayerComp?>(null) }
    var rename by remember { mutableStateOf<LayerComp?>(null) }
    var delete by remember { mutableStateOf<LayerComp?>(null) }
    RevoDialogSurface(dismiss, modifier = Modifier.padding(vertical = 16.dp), maxWidth = 440.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.layer_comps), Modifier.weight(1f), color = colors.text,
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            )
            PaintingLayerButton(painterResource(Res.drawable.ic_x), stringResource(Res.string.common_close)) {
                dismiss()
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            item {
                Text(
                    stringResource(if (enabled || state.busy) Res.string.comp_hint else Res.string.comp_unavailable),
                    color = colors.subText, fontSize = 12.sp,
                )
            }
            item {
                RevoTextButton(
                    onClick = { replace = null; editing = true },
                    modifier = Modifier.fillMaxWidth(), primary = true, enabled = enabled,
                ) {
                    Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(16.dp))
                    Text(stringResource(Res.string.comp_new))
                }
            }
            items(comps.items, key = { it.id }) { comp ->
                CompRow(
                    state, comp, enabled, apply = { edit(CompEdit.Apply(comp)) },
                    rename = { rename = comp }, replace = { replace = comp; editing = true },
                    delete = { delete = comp },
                )
            }
            item {
                CompToggle(Res.string.comp_auto_add, comps.includeNew, enabled) { edit(CompEdit.IncludeNew(it)) }
                Text(stringResource(Res.string.comp_auto_add_hint), color = colors.subText, fontSize = 11.sp)
            }
        }
        if (state.layerCompExported) {
            Text(stringResource(Res.string.export_success), color = colors.accent, fontSize = 12.sp)
        }
        if (comps.items.isNotEmpty() && (canPreview || export != null)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canPreview) {
                    RevoTextButton(
                        onClick = { page = comps.items.first().id }, modifier = Modifier.weight(1f), enabled = enabled,
                    ) {
                        Icon(painterResource(Res.drawable.ic_eye), null, Modifier.size(16.dp))
                        Text(stringResource(Res.string.comp_preview), fontSize = 12.sp)
                    }
                }
                if (export != null) {
                    RevoTextButton(onClick = { export(null) }, modifier = Modifier.weight(1f), enabled = enabled) {
                        Icon(painterResource(Res.drawable.ic_export), null, Modifier.size(16.dp))
                        Text(stringResource(Res.string.comp_export_all), fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (editing) {
        val format = stringResource(Res.string.comp_default_name)
        val initial = remember(comps, format, replace) {
            replace?.name ?: comps.nextName { format.replace("%1\$d", it.toString()) }
        }
        CompEditor(initial, replace, enabled, dismiss = { editing = false }) {
            editing = false
            edit(it)
        }
    }
    rename?.let { target ->
        NameDialog(
            state, stringResource(Res.string.common_rename), target.name, dismiss = { rename = null },
            valid = { enabled && it != target.name && isSelectionLabel(it, COMP_NAME_LENGTH) },
        ) {
            rename = null
            edit(CompEdit.Rename(target, it))
        }
    }
    delete?.let { target ->
        RevoConfirmDialog(
            title = stringResource(Res.string.layer_comps),
            message = stringResource(Res.string.comp_delete, target.name),
            onDismissRequest = { delete = null },
            cancelText = stringResource(Res.string.common_cancel),
            confirmText = stringResource(Res.string.common_delete),
            confirmEnabled = enabled,
            isDestructive = true,
            onConfirm = {
                delete = null
                edit(CompEdit.Delete(target))
            },
        )
    }
}

@Composable
private fun CompRow(
    state: StudioState, comp: LayerComp, enabled: Boolean,
    apply: () -> Unit, rename: () -> Unit, replace: () -> Unit, delete: () -> Unit,
) {
    val colors = RevoTheme.colors
    val action = stringResource(Res.string.common_apply)
    val preview = rememberCompPreview(state, comp, 192)?.image
    Row(
        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.card)).background(colors.panel)
            .clickable(enabled = enabled, onClickLabel = action, onClick = apply)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val image = preview
        if (image == null) {
            PaintingLayerButton(painterResource(Res.drawable.ic_eye), action, enabled, onClick = apply)
        } else {
            Image(image, action, Modifier.size(36.dp), contentScale = ContentScale.Fit)
        }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(comp.name, color = colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(if (comp.recordsStyle) Res.string.comp_style else Res.string.comp_visibility),
                color = colors.subText, fontSize = 11.sp,
            )
        }
        PaintingLayerButton(
            painterResource(Res.drawable.ic_rename), stringResource(Res.string.common_rename),
            enabled, onClick = rename,
        )
        PaintingLayerButton(
            painterResource(Res.drawable.ic_refresh), stringResource(Res.string.comp_replace),
            enabled, onClick = replace,
        )
        state.exportLayerComps?.let { export ->
            PaintingLayerButton(
                painterResource(Res.drawable.ic_export), stringResource(Res.string.comp_png), enabled,
            ) { export(comp) }
        }
        PaintingLayerButton(
            painterResource(Res.drawable.ic_trash), stringResource(Res.string.common_delete), enabled, onClick = delete,
        )
    }
}

@Composable
private fun CompEditor(
    initial: String, existing: LayerComp?, enabled: Boolean, dismiss: () -> Unit, save: (CompEdit.Capture) -> Unit,
) {
    val colors = RevoTheme.colors
    var name by remember { mutableStateOf(initial) }
    var style by remember { mutableStateOf(existing?.recordsStyle == true) }
    RevoDialogSurface(dismiss, containerColor = colors.panel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (existing == null) Res.string.comp_new else Res.string.comp_replace),
                color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
            )
            if (existing != null) {
                Text(
                    stringResource(Res.string.comp_replace_hint, existing.name),
                    color = colors.subText, fontSize = 13.sp,
                )
            }
            RevoTextInput(name, { name = it.take(COMP_NAME_LENGTH) }, stringResource(Res.string.comp_name))
            CompToggle(Res.string.comp_record_style, style, enabled) { style = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                RevoTextButton(onClick = dismiss) { Text(stringResource(Res.string.common_cancel)) }
                RevoTextButton(
                    onClick = { save(CompEdit.Capture(name.trim(), style, existing)) },
                    enabled = enabled && isSelectionLabel(name.trim(), COMP_NAME_LENGTH), primary = true,
                ) {
                    Text(stringResource(Res.string.common_save))
                }
            }
        }
    }
}

@Composable
private fun CompToggle(label: StringResource, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    val title = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 13.sp)
        RevoSwitch(value, change, Modifier.semantics { contentDescription = title }, enabled = enabled)
    }
}
