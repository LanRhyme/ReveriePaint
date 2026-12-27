// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingBrushRevertButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = RevoTheme.colors
    PaintingRailIcon(
        painterResource(Res.drawable.ic_refresh), stringResource(Res.string.brush_studio_revert_changes),
        onClick, iconSize = 17.dp, enabled = enabled,
        tint = if (enabled) colors.accent else colors.subText.copy(alpha = .45f),
    )
}

@Composable
fun PaintingBrushRevertDialog(running: Boolean, dismiss: () -> Unit, revert: () -> Unit) {
    RevoConfirmDialog(
        title = stringResource(Res.string.brush_studio_revert_changes),
        message = stringResource(Res.string.brush_studio_revert_confirm),
        cancelText = stringResource(Res.string.common_cancel),
        confirmText = stringResource(Res.string.common_confirm),
        onConfirm = { if (!running) revert() },
        onDismissRequest = { if (!running) dismiss() },
    )
}

@Composable
fun PaintingScratchpadToggle(visible: Boolean, toggle: () -> Unit) {
    PaintingRailIcon(
        painterResource(Res.drawable.ic_pencil),
        stringResource(if (visible) Res.string.scratchpad_collapse else Res.string.scratchpad_expand),
        toggle, iconSize = 17.dp, tint = if (visible) RevoTheme.colors.accent else RevoTheme.colors.subText,
    )
}

@Composable
fun PaintingCollapsedScratchpad(show: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
            .pressScale(interaction)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
            .background(colors.panel)
            .clickable(interactionSource = interaction, indication = null, onClick = show)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(Res.drawable.ic_pencil), null, Modifier.size(13.dp), colors.subText)
            Text(stringResource(Res.string.brush_studio_scratchpad_toggle), color = colors.subText, fontSize = 11.sp)
        }
        Text(stringResource(Res.string.scratchpad_expand), color = colors.accent, fontSize = 11.sp)
    }
}

/** A missing callback means the host or current brush cannot perform that action. */
@Composable
fun PaintingBrushWorkbenchActions(
    create: () -> Unit,
    duplicate: (() -> Unit)?,
    rename: (() -> Unit)?,
    reset: (() -> Unit)?,
    delete: (() -> Unit)?,
    importBrush: (() -> Unit)? = null,
    importThumbnail: (() -> Unit)? = null,
    share: (() -> Unit)? = null,
    exportGroup: (() -> Unit)? = null,
    canCreate: Boolean = true,
    canReset: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val tint = RevoTheme.colors.subText
    PaintingRailIcon(
        painterResource(Res.drawable.ic_plus), stringResource(Res.string.brush_studio_new_brush),
        create, iconSize = 17.dp, tint = tint, enabled = canCreate,
    )
    if (duplicate != null) PaintingRailIcon(
        painterResource(Res.drawable.ic_copy), stringResource(Res.string.brush_studio_duplicate_brush),
        duplicate, iconSize = 17.dp, tint = tint, enabled = canCreate,
    )
    if (importBrush != null) PaintingRailIcon(
        painterResource(Res.drawable.ic_export_tab), stringResource(Res.string.brush_studio_import_brush),
        importBrush, iconSize = 17.dp, tint = tint,
    )
    if (reset == null && rename == null && delete == null && importThumbnail == null &&
        share == null && exportGroup == null
    ) return
    Box {
        PaintingRailIcon(
            painterResource(Res.drawable.ic_dots_vertical), stringResource(Res.string.brush_studio_more_ops),
            { open = true }, iconSize = 17.dp, tint = tint,
        )
        RevoDropdownMenu(open, { open = false }) {
            @Composable
            fun Action(
                label: StringResource, icon: DrawableResource, click: (() -> Unit)?,
                enabled: Boolean = true, destructive: Boolean = false,
            ) {
                if (click != null) RevoDropdownMenuItem(
                    text = stringResource(label),
                    leadingIcon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
                    enabled = enabled, isDestructive = destructive,
                    onClick = {
                        open = false
                        click()
                    },
                )
            }
            Action(Res.string.brush_studio_rename_brush, Res.drawable.ic_rename, rename)
            Action(Res.string.brush_studio_import_thumbnail, Res.drawable.ic_image, importThumbnail)
            Action(Res.string.brush_share_action, Res.drawable.ic_share, share)
            Action(Res.string.brush_export_group_action, Res.drawable.ic_export, exportGroup)
            Action(Res.string.brush_studio_reset_params, Res.drawable.ic_refresh, reset, enabled = canReset)
            Action(Res.string.brush_studio_delete_brush, Res.drawable.ic_trash, delete, destructive = true)
        }
    }
}

@Composable
internal fun StudioBrushWorkbenchActions(state: StudioState) {
    val library = state.presets
    if (library.names.isEmpty()) return
    val id = state.activePreset?.filename
    val manager = remember(state, id) { StudioBrushLibrary(state) }
    val editable = id?.takeIf { it in library.catalog.copies }
    val importTitle = stringResource(Res.string.brush_studio_import_brush)
    val group = id?.let(library.catalog::group)
    val groupTitle = group?.let { library.catalog.folders[it] ?: brushGroupLabel(it) }
    if (manager.prompt != null) {
        val all = library.catalog.entries(library.names)
        manager.Dialogs(state, all, all, emptyMap())
    }
    PaintingBrushWorkbenchActions(
        create = { manager.prompt = BrushPrompt.Name() },
        importBrush = library.importBrushes?.let { open -> { open(importTitle, manager::receive) } },
        share = if (library.exportBrushes != null && id != null) {
            { manager.export(listOf(id), library.catalog.displayName(id)) }
        } else null,
        exportGroup = if (library.exportBrushes != null && group != null && groupTitle != null) {
            { manager.exportGroup(group, groupTitle) }
        } else null,
        duplicate = id?.let { { manager.prompt = BrushPrompt.Name(it, duplicate = true) } },
        rename = editable?.let { { manager.prompt = BrushPrompt.Name(it) } },
        reset = id?.let { { manager.prompt = BrushPrompt.Reset(it) } },
        delete = editable?.let { { manager.prompt = BrushPrompt.Delete(setOf(it)) } },
        canCreate = !state.busy && library.catalog.copies.size < BrushCatalog.MAX_COPIES,
        canReset = !state.busy && library.defaults?.filename == id && state.currentSettings() != library.defaults,
    )
}

@Composable
internal fun StudioPresetResetDialog(state: StudioState, defaults: StudioPresetSettings, dismiss: () -> Unit) {
    RevoConfirmDialog(
        icon = { Icon(painterResource(Res.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
        title = stringResource(Res.string.brush_reset_action),
        message = stringResource(
            Res.string.brush_reset_dialog_msg, state.presets.catalog.displayName(defaults.filename),
        ),
        cancelText = stringResource(Res.string.common_cancel),
        confirmText = stringResource(Res.string.common_reset),
        isDestructive = true,
        onDismissRequest = dismiss,
        onConfirm = {
            if (state.activePreset?.filename == defaults.filename) {
                defaults.applyTo(state)
                state.rememberPresetEdits()
            }
            dismiss()
        },
    )
}
