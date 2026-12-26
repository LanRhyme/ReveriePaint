// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.applyDocumentWorkspace
import com.reverie.paint.core.setStudioWorkspace
import com.reverie.paint.model.workspace.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun studioTitle(item: DockItem) = stringResource(
    when (item) {
        DockItem.TOP -> R.string.studio_actions
        DockItem.TOOLS -> R.string.studio_tools
        DockItem.SLIDERS -> R.string.studio_sliders
        DockItem.CANVAS -> R.string.panel_tab_canvas
        DockItem.TIMELINE -> R.string.anim_timeline
        DockItem.BRUSH -> R.string.studio_brushes
        DockItem.LAYERS -> R.string.layer_title
        DockItem.COLOR -> R.string.color_window_title
        DockItem.REFERENCE -> R.string.tool_reference
        DockItem.QUICK_ACTION -> R.string.tool_quick_action
        DockItem.QUICK_BRUSH -> R.string.quick_brush_window_title
        DockItem.QUICK_COLOR -> R.string.quick_color_window_title
        DockItem.QUICK_OKLCH -> R.string.tool_quick_oklch
        DockItem.QUICK_LAYER -> R.string.quick_layer_window_title
        DockItem.MIXING -> R.string.tool_mixing_palette
        DockItem.PLUGINS -> R.string.quick_action_plugin_window
    },
)

private const val SAVED_LAYOUT = "studio_saved_layout"

internal data class LayoutFiles(val open: () -> Unit, val save: () -> Unit)

@Composable
internal fun rememberLayoutFiles(vm: PaintViewModel): LayoutFiles {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val readError = stringResource(R.string.studio_import_error)
    val writeError = stringResource(R.string.studio_export_error)
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val layout = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(WorkspaceCodec.LIMIT + 1)
                        var size = 0
                        while (size < buffer.size) {
                            val n = reader.read(buffer, size, buffer.size - size)
                            if (n <= 0) break
                            size += n
                        }
                        WorkspaceCodec.decode(String(buffer, 0, size))
                    }
                }.getOrNull()
            }
            if (layout == null) Toast.makeText(context, readError, Toast.LENGTH_SHORT).show()
            else vm.applyDocumentWorkspace(layout)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val data = vm.studioLayout
        if (uri != null) scope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                        .bufferedWriter().use { it.write(WorkspaceCodec.encode(data)) }
                }.isSuccess
            }
            if (!success) Toast.makeText(context, writeError, Toast.LENGTH_SHORT).show()
        }
    }
    return LayoutFiles({ open.launch(arrayOf("application/json", "text/plain")) }, { save.launch("ReveriePaint.json") })
}

@Composable
internal fun StudioGrip(
    vm: PaintViewModel,
    drag: StudioDrag,
    node: DockNode,
    bounds: DockRect,
    files: LayoutFiles,
    modifier: Modifier,
) {
    val frame = drag.frame
    val layout = frame.layout
    // The canvas tab group is unique and remains mounted even when a sibling tab is selected.
    if (layout.locked && node != frame.viewport.node) return
    var expanded by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    val label = stringResource(if (layout.locked) R.string.studio_unlock else R.string.studio_layout)
    Box(
        with(drag) { modifier.move(node, bounds) }.studioTap(label) {
            if (layout.locked) vm.setStudioWorkspace(layout.copy(locked = false)) else expanded = true
        },
        contentAlignment = Alignment.Center,
    ) {
        val tint = RevoTheme.colors.subText
        if (layout.locked) {
            Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(14.dp), tint)
        } else {
            val horizontal = (node is Rail && frame.geometry.rails.flow(node, bounds).vertical) ||
                (node.isBrushStrip && bounds.h > bounds.w)
            val grip = if (horizontal) Modifier.size(15.dp, 3.dp) else Modifier.size(3.dp, 14.dp)
            Box(grip.background(tint.copy(alpha = .5f), CircleShape))
        }
        RevoDropdownMenu(expanded, { expanded = false }) {
            fun apply(next: Workspace) {
                expanded = false
                vm.setStudioWorkspace(next)
            }
            if (!layout.locked) {
                if (layout.windows.none { it.root == node }) {
                    RevoDropdownMenuItem(stringResource(R.string.studio_float), {
                        val rect = bounds.copy(
                            x = bounds.x + 32f, y = bounds.y + 36f,
                            w = bounds.w.coerceAtMost(frame.geometry.width * .76f),
                            h = bounds.h.coerceAtMost(frame.geometry.height * .8f),
                        ).fit(node, frame.geometry.floatingArea)
                        apply(layout.move(node, null, rect))
                    })
                } else if (node is Rail) {
                    RevoDropdownMenuItem(stringResource(R.string.studio_rotate), { apply(layout.rotate(node)) })
                } else if (node.isBrushStrip) {
                    RevoDropdownMenuItem(stringResource(R.string.studio_rotate), { apply(layout.rotateBrushStrip()) })
                }
                if (node is Rail || node.isBrushStrip) {
                    RevoDropdownMenuItem(stringResource(R.string.studio_hide), {
                        apply(layout.hide(node.items.single()))
                    })
                }
                RevoDropdownMenuItem(stringResource(R.string.studio_layout), {
                    expanded = false
                    managing = true
                })
            }
            RevoDropdownMenuItem(
                stringResource(if (layout.locked) R.string.studio_unlock else R.string.studio_lock),
                { apply(layout.copy(locked = !layout.locked)) },
            )
        }
    }
    if (managing) StudioLayoutDialog(vm, files) { managing = false }
}

@Composable
private fun StudioLayoutDialog(vm: PaintViewModel, files: LayoutFiles, dismiss: () -> Unit) {
    val layout = vm.studioLayout
    fun apply(next: Workspace) {
        dismiss()
        vm.applyDocumentWorkspace(next)
    }
    RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 364.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.studio_layout), Modifier.weight(1f),
                color = RevoTheme.colors.text, fontSize = 16.sp,
            )
            RevoTextButton(onClick = dismiss) { Text(stringResource(R.string.common_done)) }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val spacing = Arrangement.spacedBy(8.dp)
            Row(horizontalArrangement = spacing) {
                RevoTextButton(
                    onClick = {
                        vm.prefs.edit { putString(SAVED_LAYOUT, WorkspaceCodec.encode(layout)) }
                        dismiss()
                    },
                    modifier = Modifier.weight(1f),
                    primary = true,
                ) { Text(stringResource(R.string.studio_save_layout)) }
                RevoTextButton(
                    onClick = { apply(WorkspaceCodec.decode(vm.prefs.getString(SAVED_LAYOUT, null)) ?: layout) },
                    modifier = Modifier.weight(1f),
                    enabled = vm.prefs.contains(SAVED_LAYOUT),
                ) { Text(stringResource(R.string.studio_recall_layout)) }
            }
            Row(horizontalArrangement = spacing) {
                RevoTextButton(onClick = {
                    dismiss()
                    files.open()
                }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_import)) }
                RevoTextButton(onClick = {
                    dismiss()
                    files.save()
                }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_export)) }
            }
            val hiddenItems = DockItem.entries.filter {
                (it.toolbar || (vm.anim.enabled && it == DockItem.TIMELINE)) && it !in layout.items
            }
            for (item in hiddenItems) {
                RevoTextButton(
                    onClick = {
                        dismiss()
                        vm.setStudioWorkspace(layout.focus(item))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.studio_show_bar, studioTitle(item)))
                }
            }
            RevoTextButton(onClick = { apply(Workspace.default()) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.studio_reset))
            }
        }
    }
}
