// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.document.isSavedSelectionName
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class PaintingSavedSelection(
    val id: String, val name: String, val thumbnail: ImageBitmap?,
    val hostId: Long? = null, val readOnly: Boolean = false,
)

/** Place above the selection toolbar. The host owns visibility and placement relative to its canvas. */
@Composable
fun PaintingSavedSelectionsPopup(
    items: List<PaintingSavedSelection>,
    onSave: () -> Unit,
    onLoad: (id: String, mode: Int) -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onUpdate: (id: String) -> Unit,
    onDelete: (id: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    saveEnabled: Boolean = true,
    textInputGuard: @Composable () -> Unit = {},
) {
    var renameId by remember { mutableStateOf<String?>(null) }
    val shape = RevoSmoothCornerShape(RevoTheme.corners.lg)
    Column(
        modifier.width(290.dp).clip(shape).background(RevoTheme.colors.panel).glassBorder(shape)
            // Join hit testing on panel padding so that tapping it does not paint on the canvas.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SavedSelectionHeader(items.size, saveEnabled, onSave, onDismiss)
        if (items.isEmpty()) {
            EmptySelectionHistory()
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    SavedSelectionRow(
                        item, onLoad, onUpdate, onDelete, rename = { renameId = item.id },
                    )
                }
            }
        }
    }
    val id = renameId ?: return
    val target = items.firstOrNull { it.id == id }
    if (target == null || target.readOnly) {
        LaunchedEffect(id) { renameId = null }
    } else {
        TrackToolPopup()
        textInputGuard()
        SelectionRenameDialog(
            target, dismiss = { renameId = null },
            confirm = { name ->
                renameId = null
                onRename(id, name)
            },
        )
    }
}

@Composable
private fun SavedSelectionHeader(count: Int, saveEnabled: Boolean, onSave: () -> Unit, dismiss: () -> Unit) {
    val colors = RevoTheme.colors
    @Composable
    fun Button(icon: DrawableResource, label: StringResource, save: Boolean, click: () -> Unit) {
        val source = remember { MutableInteractionSource() }
        Box(
            Modifier.size(28.dp).pressScale(source).clip(CircleShape).background(colors.panelHi)
                .clickable(source, indication = null, enabled = !save || saveEnabled, role = Role.Button, onClick = click),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon), stringResource(label), Modifier.size(if (save) 15.dp else 14.dp),
                tint = when {
                    !save -> colors.subText
                    saveEnabled -> colors.accent
                    else -> colors.subText.copy(alpha = .45f)
                },
            )
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(Res.drawable.ic_bookmark_plus), null, Modifier.size(18.dp), tint = colors.accent)
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(Res.string.selection_history_title), Modifier.weight(1f),
            color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            maxLines = 2, lineHeight = 16.sp, overflow = TextOverflow.Ellipsis,
        )
        Text(
            paintingPlural(Res.plurals.selection_count_label, count, count), Modifier.widthIn(max = 84.dp),
            color = colors.subText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Button(Res.drawable.ic_plus, Res.string.selection_save_current, save = true, click = onSave)
        Spacer(Modifier.width(6.dp))
        Button(Res.drawable.ic_x, Res.string.common_close, save = false, click = dismiss)
    }
}

@Composable
private fun EmptySelectionHistory() {
    val colors = RevoTheme.colors
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painterResource(Res.drawable.ic_bookmark_plus), null, Modifier.size(32.dp),
            tint = colors.subText.copy(alpha = .35f),
        )
        Text(
            stringResource(Res.string.selection_empty_history),
            fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.subText,
        )
        Text(
            stringResource(Res.string.selection_empty_history_hint),
            fontSize = 11.sp, color = colors.subText.copy(alpha = .7f), textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SavedSelectionRow(
    item: PaintingSavedSelection,
    onLoad: (String, Int) -> Unit,
    onUpdate: (String) -> Unit,
    onDelete: (String) -> Unit,
    rename: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().pressScale(source, pressedScale = .98f)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(colors.panelHi)
            .clickable(source, indication = null, role = Role.Button) { onLoad(item.id, 0) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(shape).border(.5.dp, colors.hairline, shape).background(colors.panel),
            contentAlignment = Alignment.Center,
        ) {
            if (item.thumbnail != null) {
                Image(item.thumbnail, null, Modifier.fillMaxSize())
            } else {
                Icon(
                    painterResource(Res.drawable.ic_bookmark_plus), null, Modifier.size(18.dp),
                    tint = colors.subText.copy(alpha = .4f),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (item.hostId == null) item.name
                else stringResource(Res.string.layer_tag_selection_mask_prefix) + item.name,
                color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(Res.string.selection_op_replace), color = colors.subText, fontSize = 10.sp)
        }
        Box {
            var open by remember { mutableStateOf(false) }
            if (open) TrackToolPopup()
            val menuSource = remember { MutableInteractionSource() }
            Box(
                Modifier.size(30.dp).pressScale(menuSource).clip(CircleShape)
                    .clickable(menuSource, indication = null, role = Role.Button) { open = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(Res.drawable.ic_dots_vertical),
                    stringResource(Res.string.selection_item_actions, item.name),
                    Modifier.size(15.dp), tint = colors.subText,
                )
            }
            RevoDropdownMenu(open, onDismissRequest = { open = false }) {
                @Composable
                fun Action(label: StringResource, danger: Boolean = false, click: () -> Unit) {
                    RevoDropdownMenuItem(
                        text = stringResource(label), fontSize = 12.sp,
                        isDestructive = danger, onClick = { open = false; click() },
                    )
                }
                Action(Res.string.selection_op_replace) { onLoad(item.id, 0) }
                Action(Res.string.selection_op_add) { onLoad(item.id, 1) }
                Action(Res.string.selection_op_subtract) { onLoad(item.id, 2) }
                Action(Res.string.selection_op_intersect) { onLoad(item.id, 3) }
                if (!item.readOnly) {
                    Action(Res.string.selection_op_overwrite) { onUpdate(item.id) }
                    Action(Res.string.selection_op_rename, click = rename)
                    Action(Res.string.common_delete, danger = true) { onDelete(item.id) }
                }
            }
        }
    }
}

@Composable
private fun SelectionRenameDialog(target: PaintingSavedSelection, dismiss: () -> Unit, confirm: (String) -> Unit) {
    val colors = RevoTheme.colors
    var text by remember(target.id) { mutableStateOf(target.name) }
    val focus = remember { FocusRequester() }
    val name = text.trim()
    val canRename = isSavedSelectionName(name)
    fun submit() {
        if (canRename) confirm(name)
    }
    Dialog(onDismissRequest = dismiss) {
        val shape = RevoSmoothCornerShape(RevoTheme.corners.lg)
        Column(
            Modifier.width(280.dp).imePadding().clip(shape).background(colors.panel).glassBorder(shape)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(Res.string.selection_rename_title), color = colors.text,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
            RevoTextInput(
                value = text, onValueChange = { text = it },
                placeholder = stringResource(Res.string.selection_rename_hint),
                modifier = Modifier.focusRequester(focus),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RevoTextButton(onClick = dismiss, modifier = Modifier.weight(1f), contentColor = colors.subText) {
                    Text(stringResource(Res.string.common_cancel), fontSize = 13.sp)
                }
                RevoTextButton(
                    onClick = ::submit, modifier = Modifier.weight(1f), primary = true, enabled = canRename,
                ) {
                    Text(stringResource(Res.string.common_confirm), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
