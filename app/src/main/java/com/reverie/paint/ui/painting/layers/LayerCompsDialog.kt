/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.ui.painting.layers

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.Project
import com.reverie.paint.ui.components.*
import com.reverie.paint.ui.home.book3d.AlbumBook3dOverlay
import com.reverie.paint.ui.painting.PaintingIconButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.RevoConfirmDialog
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun LayerCompsDialog(vm: PaintViewModel, onDismiss: () -> Unit, onApplied: () -> Unit) {
    val colors = RevoTheme.colors
    val comps = vm.layerComps
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val success = stringResource(R.string.export_success)
    val failure = stringResource(R.string.comp_error)
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var deleteTarget by remember { mutableStateOf<LayerComp?>(null) }
    var exportTarget by remember { mutableStateOf<LayerComp?>(null) }
    val session = remember(vm) { vm.documentTasks }
    var task by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var pages by remember { mutableStateOf<List<Project>>(emptyList()) }
    var pageChoice by remember { mutableStateOf<CompletableDeferred<Project?>?>(null) }

    fun runTask(count: Int = 0, block: suspend () -> Unit) {
        if (task != null) return
        total = count
        task = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("LayerComps", "Operation failed", e)
                Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
            } finally {
                progress = 0
                task = null
            }
        }
    }

    fun export(uri: Uri?, single: LayerComp?) {
        if (uri == null || vm.documentTasks !== session) return
        runTask(if (single == null) comps.items.size else 1) {
            vm.exportLayerComps(uri, single) { progress = it }
            Toast.makeText(context, success, Toast.LENGTH_SHORT).show()
        }
    }

    val png = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        exportTarget?.let { export(uri, it) }
        exportTarget = null
    }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        export(it, null)
    }
    val enabled = vm.canUseLayerComps()
    val canRender = enabled && vm.active3DLayers.isEmpty() && comps.items.isNotEmpty()
    fun dismiss() {
        if (task == null) onDismiss() else if (progress > 0) task?.cancel()
    }
    RevoDialogSurface(onDismissRequest = ::dismiss, modifier = Modifier.padding(vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.layer_comps),
                Modifier.weight(1f),
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            PaintingIconButton(R.drawable.ic_x, stringResource(R.string.common_close), onClick = ::dismiss)
        }
        if (progress > 0) {
            Text(stringResource(R.string.comp_rendering, progress, total), color = colors.subText)
            RevoTextButton(onClick = { task?.cancel() }) {
                Text(stringResource(R.string.common_cancel))
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                userScrollEnabled = task == null,
            ) {
                item {
                    val hint = when {
                        !enabled -> R.string.comp_unavailable
                        vm.active3DLayers.isNotEmpty() -> R.string.comp_model_warning
                        else -> R.string.comp_hint
                    }
                    Text(stringResource(hint), color = colors.subText, fontSize = 12.sp)
                }
                item {
                    RevoTextButton(
                        onClick = { editIndex = -1 },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                        enabled = enabled && task == null,
                    ) {
                        Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(16.dp))
                        Text(stringResource(R.string.comp_new))
                    }
                }
                itemsIndexed(comps.items) { index, comp ->
                    CompRow(
                        comp = comp,
                        enabled = enabled && task == null,
                        canRender = canRender && task == null,
                        apply = {
                            runTask {
                                check(vm.applyLayerComp(comp))
                                onApplied()
                            }
                        },
                        replace = { editIndex = index },
                        delete = { deleteTarget = comp },
                        export = {
                            exportTarget = comp
                            png.launch(comp.fileName())
                        },
                    )
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.comp_auto_add),
                            Modifier.weight(1f),
                            color = colors.text,
                            fontSize = 13.sp,
                        )
                        RevoSwitch(comps.includeNew, { include ->
                            runTask { check(vm.editLayerComps { it.copy(includeNew = include) }) }
                        }, enabled = enabled && task == null)
                    }
                    Text(stringResource(R.string.comp_auto_add_hint), color = colors.subText, fontSize = 11.sp)
                }
            }
            if (comps.items.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RevoTextButton(
                        onClick = {
                            runTask(comps.items.size) {
                                vm.previewLayerComps({ progress = it }) { rendered ->
                                    val choice = CompletableDeferred<Project?>()
                                    pageChoice = choice
                                    pages = rendered
                                    val selected = try {
                                        choice.await()
                                    } finally {
                                        pages = emptyList()
                                        pageChoice = null
                                    }
                                    if (selected != null) {
                                        check(vm.applyLayerComp(comps.items[rendered.indexOf(selected)]))
                                        onApplied()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = canRender && task == null,
                    ) {
                        Icon(painterResource(R.drawable.ic_book_3d), null, Modifier.size(16.dp))
                        Text(stringResource(R.string.book3d_open), fontSize = 12.sp)
                    }
                    RevoTextButton(
                        onClick = { zip.launch("${vm.docName}.zip") },
                        modifier = Modifier.weight(1f),
                        enabled = canRender && task == null,
                    ) {
                        Icon(painterResource(R.drawable.ic_export), null, Modifier.size(16.dp))
                        Text(stringResource(R.string.comp_export_all), fontSize = 12.sp)
                    }
                }
            }
        }
    }

    editIndex?.let { index ->
        val nameFormat = stringResource(R.string.comp_default_name)
        CompEditor(
            existing = comps.items.getOrNull(index),
            defaultName = remember(comps, nameFormat) { comps.nextName { nameFormat.format(it) } },
            onDismiss = { editIndex = null },
            onSave = { name, style ->
                editIndex = null
                runTask { check(vm.captureLayerComp(name, style, index.takeIf { it >= 0 })) }
            },
        )
    }
    deleteTarget?.let { target ->
        RevoConfirmDialog(
            icon = {
                Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp))
            },
            title = stringResource(R.string.common_delete),
            message = stringResource(R.string.comp_delete, target.name),
            onDismissRequest = { deleteTarget = null },
            cancelText = stringResource(R.string.common_cancel),
            confirmText = stringResource(R.string.common_delete),
            isDestructive = true,
            onConfirm = {
                deleteTarget = null
                runTask {
                    check(vm.editLayerComps { book ->
                        book.copy(items = book.items.filterNot { it.id == target.id })
                    })
                }
            },
        )
    }
    if (pages.isNotEmpty()) {
        Dialog(
            onDismissRequest = { pageChoice?.complete(null) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            AlbumBook3dOverlay(
                albumName = vm.docName,
                projects = pages,
                onClose = { pageChoice?.complete(null) },
                onOpenProject = { pageChoice?.complete(it) },
            )
        }
    }
}

@Composable
private fun CompRow(
    comp: LayerComp,
    enabled: Boolean,
    canRender: Boolean,
    apply: () -> Unit,
    replace: () -> Unit,
    delete: () -> Unit,
    export: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(RevoTheme.corners.card)).background(colors.panel)
            .clickable(enabled = enabled, onClickLabel = stringResource(R.string.common_apply), onClick = apply)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaintingIconButton(R.drawable.ic_eye, stringResource(R.string.common_apply), apply, enabled = enabled)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(comp.name, color = colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(if (comp.recordsStyle) R.string.comp_style else R.string.comp_visibility),
                color = colors.subText,
                fontSize = 11.sp,
            )
        }
        PaintingIconButton(R.drawable.ic_refresh, stringResource(R.string.comp_replace), replace, enabled = enabled)
        PaintingIconButton(R.drawable.ic_export, stringResource(R.string.comp_png), export, enabled = canRender)
        PaintingIconButton(R.drawable.ic_trash, stringResource(R.string.common_delete), delete, enabled = enabled)
    }
}

@Composable
private fun CompEditor(
    existing: LayerComp?,
    defaultName: String,
    onDismiss: () -> Unit,
    onSave: (String, Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    var name by remember { mutableStateOf(existing?.name ?: defaultName) }
    var style by remember { mutableStateOf(existing?.recordsStyle == true) }
    PaintInputDialog(onDismissRequest = onDismiss, containerColor = colors.panel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (existing == null) R.string.comp_new else R.string.comp_replace),
                color = colors.text,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
            )
            if (existing != null) {
                Text(
                    stringResource(R.string.comp_replace_hint, existing.name),
                    color = colors.subText,
                    fontSize = 13.sp,
                )
            }
            RevoTextInput(name, { name = it.take(60) }, stringResource(R.string.comp_name))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.comp_record_style),
                    Modifier.weight(1f),
                    color = colors.text,
                    fontSize = 13.sp,
                )
                RevoSwitch(style, { style = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                RevoTextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
                RevoTextButton(
                    onClick = { onSave(name.trim(), style) },
                    enabled = name.isNotBlank(),
                    primary = true,
                ) {
                    Text(stringResource(R.string.common_save))
                }
            }
        }
    }
}
