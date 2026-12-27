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
import com.reverie.paint.studio.resources.*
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

@Composable
internal fun StudioPresetReset(state: StudioState) {
    val defaults = state.presets.defaults?.takeIf { it.filename == state.activePreset?.filename } ?: return
    var open by remember(defaults) { mutableStateOf(false) }
    var confirming by remember(defaults) { mutableStateOf(false) }
    Box {
        PaintingRailIcon(
            painterResource(Res.drawable.ic_dots_vertical), stringResource(Res.string.brush_studio_more_ops),
            { open = true }, iconSize = 17.dp, tint = RevoTheme.colors.subText,
        )
        RevoDropdownMenu(open, { open = false }) {
            RevoDropdownMenuItem(
                stringResource(Res.string.brush_reset_action),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_refresh), null, Modifier.size(18.dp)) },
                enabled = state.currentSettings() != defaults,
                onClick = { open = false; confirming = true },
            )
        }
    }
    if (confirming) StudioPresetResetDialog(state, defaults) { confirming = false }
}

@Composable
internal fun StudioPresetResetDialog(state: StudioState, defaults: StudioPresetSettings, dismiss: () -> Unit) {
    RevoConfirmDialog(
        icon = { Icon(painterResource(Res.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
        title = stringResource(Res.string.brush_reset_action),
        message = stringResource(Res.string.brush_reset_dialog_msg, defaults.preset.name),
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
