// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import com.reverie.paint.ui.components.transition.reorderableGridMotion
import com.reverie.paint.ui.components.transition.reorderableRowMotion
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTheme

/** Docked shortcuts flow into the available space instead of inheriting the legacy strip's length. */
@Composable
internal fun StudioQuickGrid(
    count: Int,
    cell: Dp,
    editLabel: String,
    onEdit: () -> Unit,
    feedback: String?,
    itemKey: ((Int) -> Any)? = null,
    state: LazyGridState = rememberLazyGridState(),
    content: @Composable (Int) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RevoSwap(feedback ?: editLabel, Modifier.weight(1f).padding(horizontal = 5.dp), distance = 4.dp) {
                Text(
                    it, color = RevoTheme.colors.subText, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            RevoIconButton(description = editLabel, onClick = onEdit, size = 28.dp, iconSize = 16.dp) { tint, size ->
                Icon(Icons.Rounded.Settings, null, Modifier.size(size), tint)
            }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(cell), Modifier.weight(1f), state = state,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(count, key = itemKey) { index ->
                val motion = if (itemKey == null) Modifier else Modifier.reorderableGridMotion(this)
                Box(motion, contentAlignment = Alignment.Center) { content(index) }
            }
        }
    }
}

@Composable
internal fun StudioBrushStrip(
    vertical: Boolean,
    count: Int,
    itemKey: (Int) -> Any,
    state: LazyListState,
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
    val spacing = Arrangement.spacedBy(3.dp)
    if (vertical) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            library()
            LazyColumn(
                Modifier.weight(1f), state = state, verticalArrangement = spacing,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(count, key = itemKey) { index ->
                    Box(Modifier.reorderableRowMotion(this)) { content(index) }
                }
            }
            edit()
        }
    } else {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            library()
            LazyRow(
                Modifier.weight(1f), state = state, horizontalArrangement = spacing,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(count, key = itemKey) { index ->
                    Box(Modifier.reorderableRowMotion(this)) { content(index) }
                }
            }
            edit()
        }
    }
}
