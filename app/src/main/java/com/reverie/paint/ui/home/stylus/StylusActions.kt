/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.pluginShortcutsRevision
import com.reverie.paint.core.stylus.StylusAction
import com.reverie.paint.model.dynamicShortcutDefinitions
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme

internal data class ActionOption(val id: String, val label: String, val group: Int = R.string.button_common)

private fun StylusAction.option(label: String, group: Int = R.string.button_common) =
    ActionOption(actionId, label, group)

@Composable
internal fun buttonActions(
    vm: PaintViewModel,
    system: Boolean = false,
    allowHold: Boolean = false,
    plugins: Boolean = true,
): List<ActionOption> {
    val brush = R.string.tool_brush
    val canvas = R.string.panel_tab_canvas
    val more = R.string.common_more
    val actions = mutableListOf(
        StylusAction.NONE.option(stringResource(R.string.stylus_action_none)),
        StylusAction.UNDO.option(stringResource(R.string.stylus_action_undo)),
        StylusAction.REDO.option(stringResource(R.string.stylus_action_redo)),
        StylusAction.TOGGLE_ERASER.option(stringResource(R.string.stylus_action_switch_brush_eraser)),
        StylusAction.COLOR_PICKER.option(stringResource(R.string.stylus_action_eyedropper)),
        StylusAction.TOGGLE_LAST_TOOL.option(stringResource(R.string.stylus_action_prev_tool)),
        StylusAction.TOGGLE_QUICK_MENU.option(stringResource(R.string.stylus_action_quick_menu)),
        StylusAction.ERASER_MODE.option(stringResource(R.string.stylus_action_eraser_mode), brush),
        StylusAction.BRUSH_SIZE_INC.option(stringResource(R.string.stylus_action_brush_size_inc), brush),
        StylusAction.BRUSH_SIZE_DEC.option(stringResource(R.string.stylus_action_brush_size_dec), brush),
        StylusAction.BRUSH_OPACITY_INC.option(stringResource(R.string.stylus_action_brush_opacity_inc), brush),
        StylusAction.BRUSH_OPACITY_DEC.option(stringResource(R.string.stylus_action_brush_opacity_dec), brush),
        StylusAction.SHOW_COLOR_PALETTE.option(stringResource(R.string.stylus_action_quick_palette), brush),
        StylusAction.PAN_CANVAS.option(stringResource(R.string.stylus_action_pan), canvas),
        StylusAction.ZOOM_IN.option(stringResource(R.string.stylus_action_zoom_in), canvas),
        StylusAction.ZOOM_OUT.option(stringResource(R.string.stylus_action_zoom_out), canvas),
        StylusAction.ROTATE_CCW.option(stringResource(R.string.shortcut_def_rotate_fine_ccw), canvas),
        StylusAction.ROTATE_CW.option(stringResource(R.string.shortcut_def_rotate_fine_cw), canvas),
        StylusAction.FLIP_CANVAS.option(stringResource(R.string.stylus_action_flip), canvas),
        StylusAction.LAYER_PREV.option(stringResource(R.string.stylus_action_layer_prev), more),
        StylusAction.LAYER_NEXT.option(stringResource(R.string.stylus_action_layer_next), more),
        StylusAction.TOGGLE_REF_WINDOW.option(stringResource(R.string.stylus_action_ref_window), more),
    )
    if (system) actions.add(1, ActionOption("system", stringResource(R.string.stylus_action_follow_system)))
    if (plugins) {
        val defs = remember(vm.pluginShortcutsRevision) { dynamicShortcutDefinitions().filter { it.stylusBindable } }
        for (def in defs) {
            if (def.holdAction && !allowHold) continue
            val label = def.dynamicLabel ?: stringResource(def.nameRes)
            actions.add(ActionOption(def.id, stringResource(R.string.stylus_action_plugin_prefix, label), more))
        }
    }
    return actions
}

@Composable
internal fun StylusActionRow(
    vm: PaintViewModel,
    title: Int,
    value: String,
    system: Boolean = false,
    allowHold: Boolean = false,
    delayMs: Long? = null,
    onSelect: (String) -> Unit,
) {
    ButtonActionRow(title, value, buttonActions(vm, system, allowHold), onSelect = onSelect)
    if (delayMs != null && value != "none") DoubleClickNote(delayMs)
}

@Composable
internal fun DoubleClickNote(ms: Long) {
    Text(
        stringResource(R.string.button_delay, ms),
        color = Theme.current.subText,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
    )
}

@Composable
internal fun ButtonActionRow(
    title: Int,
    value: String,
    options: List<ActionOption>,
    hint: Int? = null,
    onSelect: (String) -> Unit,
) {
    val colors = Theme.current
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.id == value }?.label ?: stringResource(R.string.button_unavailable)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (hint != null) {
                Text(stringResource(hint), color = colors.subText, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Text(
            label, Modifier.weight(1.12f), textAlign = TextAlign.End, fontSize = 13.sp, lineHeight = 17.sp,
            color = if (value == "none") colors.subText else colors.accent,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(15.dp), tint = colors.subText)
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(
                Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth()
                    .reDialogSurface(RoundedCornerShape(Theme.corners.dialog), containerColor = colors.panel)
                    .padding(16.dp),
            ) {
                StylusDialogHeader(iconRes = R.drawable.ic_pen_generic, title = stringResource(title), onClose = {
                    open = false
                })
                Spacer(Modifier.height(12.dp))
                ButtonActionPicker(options, value) {
                    open = false
                    onSelect(it)
                }
            }
        }
    }
}

@Composable
internal fun ButtonTabs(labels: List<Int>, index: Int, onSelect: (Int) -> Unit) {
    val colors = Theme.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi).padding(3.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { i, label ->
            val active = i == index
            Box(
                Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(Theme.corners.sm))
                    .background(if (active) colors.accent.copy(alpha = .2f) else Color.Transparent)
                    .selectable(active, role = Role.Tab) { onSelect(i) }.padding(2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(label), textAlign = TextAlign.Center,
                    color = if (active) colors.text else colors.subText,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ButtonActionPicker(options: List<ActionOption>, value: String, onSelect: (String) -> Unit) {
    val colors = Theme.current
    val groups = options.map { it.group }.distinct()
    var index by remember(value, groups) {
        mutableIntStateOf(groups.indexOf(options.firstOrNull { it.id == value }?.group).coerceAtLeast(0))
    }
    if (groups.size > 1) {
        ButtonTabs(groups, index) { index = it }
        Spacer(Modifier.height(12.dp))
    }
    androidx.compose.runtime.key(index) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            StylusDialogCard {
                options.filter { it.group == groups[index] }.forEachIndexed { i, item ->
                    val selected = item.id == value
                    if (i > 0) StylusDialogDivider()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = Role.RadioButton) { onSelect(item.id) }
                            .background(if (selected) colors.accent.copy(alpha = .12f) else colors.panelHi)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            item.label, Modifier.weight(1f), fontSize = 14.sp,
                            color = if (selected) colors.accent else colors.text,
                        )
                        if (selected) {
                            Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), colors.accent)
                        }
                    }
                }
            }
        }
    }
}
