// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.moveTopBarAction
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Hosts supply available actions, their icons and the full browser (including plugins on Android). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaintingTopBarActionEditor(
    draft: SnapshotStateList<String>,
    common: List<String>,
    modifier: Modifier,
    title: @Composable (String) -> String,
    glyph: @Composable (String, String, Color, Dp) -> Unit,
    chip: @Composable (String) -> Unit,
    browser: @Composable (List<String>, Modifier) -> Unit,
) {
    var browsing by remember { mutableStateOf(false) }
    // Render a stable snapshot, but let retained lazy rows always edit the live draft.
    val actionIds = draft.toList()
    val available = common.filterNot { it in actionIds }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(onClick = { browsing = true }, primary = true) {
                Icon(painterResource(Res.drawable.ic_search), null, Modifier.size(16.dp))
                Text(stringResource(Res.string.floating_topbar_browse_actions), fontSize = 12.sp)
            }
            if (actionIds.isNotEmpty()) {
                RevoTextButton(onClick = { draft.clear() }) {
                    Text(stringResource(Res.string.floating_topbar_shortcuts_clear_all), fontSize = 12.sp)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (actionIds.isNotEmpty()) {
                item { RevoSectionTitle(stringResource(Res.string.floating_topbar_shortcuts_added_title)) }
                itemsIndexed(actionIds, key = { _, id -> id }) { index, id ->
                    TopBarActionRow(id, title(id), index, draft, glyph)
                }
            }
            if (available.isNotEmpty()) {
                item {
                    RevoSectionTitle(stringResource(Res.string.floating_topbar_shortcuts_add_title))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        available.forEach { id -> chip(id) }
                    }
                }
            }
        }
    }

    if (browsing) {
        RevoDialogSurface(
            onDismissRequest = { browsing = false },
            modifier = Modifier.heightIn(max = 560.dp),
            maxWidth = 520.dp,
            containerColor = RevoTheme.colors.panel,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(Res.string.floating_topbar_shortcuts_count, actionIds.size),
                    color = RevoTheme.colors.text,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                RevoTextButton(onClick = { browsing = false }) {
                    Text(stringResource(Res.string.common_done))
                }
            }
            browser(actionIds, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun TopBarActionRow(
    id: String,
    title: String,
    index: Int,
    draft: SnapshotStateList<String>,
    glyph: @Composable (String, String, Color, Dp) -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().background(colors.panelHi, RevoSmoothCornerShape(RevoTheme.corners.sm))
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        glyph(id, title, colors.accent, 16.dp)
        Text(
            title, Modifier.weight(1f).padding(horizontal = 8.dp),
            color = colors.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        PaintingRailIcon(
            painterResource(Res.drawable.ic_arrow_up), stringResource(Res.string.canvas_edit_move_up, title),
            onClick = { moveTopBarAction(draft, id, -1) }, enabled = index > 0, size = 28.dp, iconSize = 14.dp,
        )
        PaintingRailIcon(
            painterResource(Res.drawable.ic_arrow_down), stringResource(Res.string.canvas_edit_move_down, title),
            onClick = { moveTopBarAction(draft, id, 1) }, enabled = index < draft.lastIndex,
            size = 28.dp, iconSize = 14.dp,
        )
        PaintingRailIcon(
            painterResource(Res.drawable.ic_trash), stringResource(Res.string.canvas_edit_remove, title),
            onClick = { draft.remove(id) }, size = 28.dp, iconSize = 14.dp,
        )
    }
}

@Composable
fun PaintingAvailableActionChip(label: String, icon: Painter, modifier: Modifier = Modifier, onAdd: () -> Unit) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Row(
        modifier.clip(shape).background(colors.panelHi).glassBorder(shape)
            .revoHover().clickable(onClick = onAdd).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(14.dp), colors.subText)
        Text(label, color = colors.text, fontSize = 11.sp)
        Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(12.dp), colors.accent)
    }
}
