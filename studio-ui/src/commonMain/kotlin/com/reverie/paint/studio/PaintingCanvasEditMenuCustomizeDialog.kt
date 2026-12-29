/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaintingCanvasEditMenuCustomizeDialog(
    actions: List<CanvasEditAction>,
    onSave: (List<CanvasEditAction>) -> Unit,
    onDismiss: () -> Unit,
    available: List<CanvasEditAction> = CanvasEditAction.available,
) {
    val palette = RevoTheme.colors
    // Edits are a draft until Save, including restoring defaults. Rotation preserves the draft.
    var draft by rememberSaveable { mutableStateOf(CanvasEditAction.encode(actions)) }
    val selected = CanvasEditAction.decode(draft)
    val candidates = available.filterNot { it in selected }
    var adding by rememberSaveable { mutableStateOf(false) }
    val selectedScroll = rememberLazyListState()
    val availableScroll = rememberLazyListState()
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val iconColors = IconButtonDefaults.iconButtonColors(
        contentColor = palette.text,
        disabledContentColor = palette.subText.copy(alpha = 0.35f),
    )

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 560.dp,
        modifier = Modifier.heightIn(max = minOf(windowHeight * 0.9f, 640.dp)),
    ) {
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.canvas_edit_customize),
                color = palette.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            PrimaryTabRow(
                selectedTabIndex = if (adding) 1 else 0,
                containerColor = Color.Transparent,
                contentColor = palette.text,
                indicator = {
                    TabRowDefaults.PrimaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(if (adding) 1 else 0),
                        color = palette.accent,
                    )
                },
                divider = {},
            ) {
                for (showAvailable in listOf(false, true)) {
                    Tab(
                        selected = adding == showAvailable,
                        onClick = { adding = showAvailable },
                        selectedContentColor = palette.text,
                        unselectedContentColor = palette.text.copy(alpha = 0.65f),
                        text = {
                            Text(
                                stringResource(
                                    if (showAvailable) Res.string.canvas_edit_available_tab
                                    else Res.string.canvas_edit_selected_tab,
                                    if (showAvailable) candidates.size else selected.size,
                                ),
                                fontSize = 13.sp,
                            )
                        },
                    )
                }
            }
            LazyColumn(
                Modifier.weight(1f), state = if (adding) availableScroll else selectedScroll,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (windowHeight >= 480.dp) item {
                    Text(
                        stringResource(Res.string.canvas_edit_customize_hint), Modifier.padding(vertical = 8.dp),
                        color = palette.text.copy(alpha = 0.75f), fontSize = 12.sp,
                    )
                }
                if (!adding) items(selected, key = { "selected:${it.id}" }) { action ->
                    val index = selected.indexOf(action)
                    val title = stringResource(action.titleRes)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val compact = maxWidth < 400.dp * LocalDensity.current.fontScale
                        val label: @Composable (Modifier) -> Unit = { modifier ->
                            Row(
                                modifier, verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    painterResource(action.iconRes), null,
                                    Modifier.size(20.dp), tint = palette.text,
                                )
                                Text(title, Modifier.weight(1f), color = palette.text, fontSize = 14.sp)
                            }
                        }
                        val controls: @Composable () -> Unit = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (direction in listOf(-1, 1)) {
                                    IconButton(
                                        modifier = Modifier.size(48.dp),
                                        colors = iconColors,
                                        enabled = index + direction in selected.indices,
                                        onClick = {
                                            val reordered = selected.toMutableList()
                                            reordered.add(index + direction, reordered.removeAt(index))
                                            draft = CanvasEditAction.encode(reordered)
                                        },
                                    ) {
                                        Icon(
                                            painterResource(
                                                if (direction < 0) Res.drawable.ic_arrow_up
                                                else Res.drawable.ic_arrow_down,
                                            ),
                                            stringResource(
                                                if (direction < 0) Res.string.canvas_edit_move_up
                                                else Res.string.canvas_edit_move_down,
                                                title,
                                            ),
                                            Modifier.size(18.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { draft = CanvasEditAction.encode(selected - action) },
                                    modifier = Modifier.size(48.dp), colors = iconColors,
                                    enabled = selected.size > 1,
                                ) {
                                    Icon(
                                        painterResource(Res.drawable.ic_minus),
                                        stringResource(Res.string.canvas_edit_remove, title), Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (compact) {
                            Column(Modifier.padding(top = 8.dp)) {
                                label(Modifier.fillMaxWidth())
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { controls() }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                label(Modifier.weight(1f))
                                controls()
                            }
                        }
                    }
                }
                if (adding) items(candidates, key = { "available:${it.id}" }) { action ->
                    val title = stringResource(action.titleRes)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RevoTheme.corners.smoothShape(10.dp))
                            .clickable { draft = CanvasEditAction.encode(selected + action) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(action.iconRes), null, Modifier.size(20.dp), tint = palette.text)
                        Text(
                            title, Modifier.weight(1f).padding(horizontal = 12.dp),
                            color = palette.text, fontSize = 14.sp,
                        )
                        Icon(
                            painterResource(Res.drawable.ic_plus),
                            null, Modifier.size(18.dp), tint = palette.accent,
                        )
                    }
                }
                if (adding && candidates.isEmpty()) {
                    item { Text(stringResource(Res.string.quick_action_all_added), color = palette.subText) }
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RevoTextButton(
                    onClick = { draft = CanvasEditAction.encode(CanvasEditAction.defaults) },
                    contentColor = palette.subText,
                ) {
                    Text(stringResource(Res.string.quick_action_reset_default))
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RevoTextButton(onClick = onDismiss, contentColor = palette.subText) {
                        Text(stringResource(Res.string.cancel))
                    }
                    RevoTextButton(
                        onClick = {
                            onSave(selected)
                            onDismiss()
                        },
                        primary = true,
                    ) {
                        Text(stringResource(Res.string.canvas_edit_save), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
