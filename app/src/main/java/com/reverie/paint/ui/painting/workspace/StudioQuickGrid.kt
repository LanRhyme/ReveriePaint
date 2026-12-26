// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.studio.DockBrushStrip
import com.reverie.paint.studio.DockQuickGrid
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTheme

/** Docked shortcuts flow into the available space instead of inheriting the legacy strip's length. */
@Composable
internal fun StudioQuickGrid(
    count: Int,
    cell: Dp,
    editLabel: String,
    onEdit: () -> Unit,
    feedback: String?,
    content: @Composable (Int) -> Unit,
) {
    DockQuickGrid(count, cell, header = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                feedback ?: editLabel, Modifier.weight(1f).padding(horizontal = 5.dp),
                color = RevoTheme.colors.subText, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            RevoIconButton(description = editLabel, onClick = onEdit, size = 28.dp, iconSize = 16.dp) { tint, size ->
                Icon(Icons.Rounded.Settings, null, Modifier.size(size), tint)
            }
        }
    }, content = content)
}

@Composable
internal fun StudioBrushStrip(
    vertical: Boolean,
    count: Int,
    openBrush: () -> Unit,
    onEdit: () -> Unit,
    content: @Composable (Int) -> Unit,
) {
    val library = @Composable {
        RevoIconButton(
            description = stringResource(R.string.quick_brush_open_brush_panel),
            onClick = openBrush, size = 38.dp, iconSize = 20.dp,
        ) { tint, size -> Icon(painterResource(R.drawable.ic_brush), null, Modifier.size(size), tint) }
    }
    val edit = @Composable {
        RevoIconButton(
            description = stringResource(R.string.quick_brush_manage_title),
            onClick = onEdit, size = 34.dp, iconSize = 17.dp,
        ) { tint, size -> Icon(Icons.Rounded.Settings, null, Modifier.size(size), tint) }
    }
    DockBrushStrip(vertical, count, library, edit, content)
}
