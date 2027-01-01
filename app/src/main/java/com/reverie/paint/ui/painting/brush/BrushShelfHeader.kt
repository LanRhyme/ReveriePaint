// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTheme

private val BrushPanelViewMode.icon: Int
    get() = when (this) {
        BrushPanelViewMode.STROKE_ICON_NAME -> R.drawable.ic_brush_quick
        BrushPanelViewMode.STROKE_NAME -> R.drawable.ic_shape_stroke
        BrushPanelViewMode.TWO_COLUMN -> R.drawable.ic_columns_2
        BrushPanelViewMode.LIST -> R.drawable.ic_menu
        BrushPanelViewMode.GRID -> R.drawable.ic_grid
    }

private val BrushPanelViewMode.title: Int
    get() = when (this) {
        BrushPanelViewMode.STROKE_ICON_NAME -> R.string.brush_view_mode_stroke_icon
        BrushPanelViewMode.STROKE_NAME -> R.string.brush_view_mode_stroke_only
        BrushPanelViewMode.TWO_COLUMN -> R.string.brush_view_mode_two_col
        BrushPanelViewMode.LIST -> R.string.brush_view_mode_list
        BrushPanelViewMode.GRID -> R.string.brush_view_mode_grid
    }

@Composable
internal fun BrushHeaderActionButton(
    iconRes: Int,
    contentDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val surface by animateColorAsState(
        if (highlighted) colors.accent.copy(alpha = .16f) else colors.panelHi.copy(alpha = .5f),
        RevoTheme.motion.effects(), label = "brushActionSurface",
    )
    RevoIconButton(
        description = contentDescription,
        onClick = onClick,
        modifier = Modifier.background(surface, PaintCornerShape(RevoTheme.corners.sm)),
        size = 28.dp, iconSize = 15.dp,
        tint = if (highlighted) colors.accent else colors.icon,
    ) { tint, size ->
        RevoSwap(iconRes, distance = 4.dp, contentAlignment = Alignment.Center) {
            Icon(painterResource(it), null, Modifier.size(size), tint = tint)
        }
    }
}

@Composable
internal fun BrushLayoutButton(mode: BrushPanelViewMode, onSelect: (BrushPanelViewMode) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        BrushHeaderActionButton(mode.icon, stringResource(R.string.brush_view_mode_desc), expanded) {
            expanded = true
        }
        RevoDropdownMenu(expanded, { expanded = false }, modifier = Modifier.width(196.dp)) {
            for (option in BrushPanelViewMode.entries) {
                RevoDropdownMenuItem(
                    text = stringResource(option.title),
                    leadingIcon = { PaintingMenuIcon(option.icon) },
                    selected = mode == option,
                    onClick = {
                        expanded = false
                        if (mode != option) onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun RowScope.BrushSearch(
    query: String,
    active: Boolean,
    autoFocus: Boolean,
    onChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    RevoSearchBar(
        query = query, enabled = active,
        onQueryChange = onChange,
        placeholder = stringResource(R.string.brush_search_placeholder),
        clearDescription = stringResource(R.string.brush_search_clear),
        modifier = Modifier.weight(1f).height(40.dp).focusRequester(focus),
    )
    // 仅主动打开搜索时弹出键盘。从属性页回来保留查询和列表位置。
    LaunchedEffect(active, autoFocus) { if (active && autoFocus) focus.requestFocus() }
    Spacer(Modifier.width(6.dp))
    Text(
        stringResource(R.string.common_cancel), color = RevoTheme.colors.accent,
        fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        modifier = Modifier.clickable(enabled = active, onClick = onClose).padding(horizontal = 4.dp, vertical = 6.dp),
    )
}

@Composable
private fun RowScope.BrushBatchActions(
    count: Int,
    allSelected: Boolean,
    toggleAll: () -> Unit,
    done: () -> Unit,
) {
    val colors = RevoTheme.colors
    RevoSwap(count, Modifier.weight(1f), distance = 5.dp) {
        Text(
            stringResource(R.string.brush_batch_selected_count, it), color = colors.text,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    RevoSwap(allSelected, Modifier.clickable(onClick = toggleAll).padding(8.dp, 4.dp), distance = 4.dp) {
        Text(
            stringResource(if (it) R.string.brush_batch_deselect_all else R.string.brush_batch_select_all),
            color = colors.subText, fontSize = 12.sp, maxLines = 1,
        )
    }
    Spacer(Modifier.width(4.dp))
    Text(
        stringResource(R.string.brush_batch_done), color = colors.accent, maxLines = 1,
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable(onClick = done).padding(8.dp, 4.dp),
    )
}

internal enum class BrushShelfMode { Browse, Search, Batch }

@Composable
internal fun BrushShelfHeader(
    mode: BrushShelfMode,
    autoFocus: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    count: Int,
    allSelected: Boolean,
    toggleAll: () -> Unit,
    done: () -> Unit,
    browse: @Composable RowScope.() -> Unit,
) {
    RevoSwap(mode, Modifier.fillMaxWidth().height(52.dp), distance = 6.dp) { page ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (page) {
                BrushShelfMode.Search -> BrushSearch(query, page == mode, autoFocus, onQueryChange, done)
                BrushShelfMode.Batch -> BrushBatchActions(count, allSelected, toggleAll, done)
                BrushShelfMode.Browse -> browse()
            }
        }
    }
}

@Composable
internal fun RowScope.BrushShelfTitle(
    category: String,
    view: BrushPanelViewMode,
    onSearch: () -> Unit,
    onLayout: (BrushPanelViewMode) -> Unit,
    menu: @Composable (Boolean, () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    RevoSwap(category, Modifier.weight(1f), distance = 5.dp) {
        Text(
            brushCategoryDisplayName(it), color = RevoTheme.colors.text,
            fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Spacer(Modifier.width(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        BrushHeaderActionButton(R.drawable.ic_search, stringResource(R.string.brush_search_hint), false, onSearch)
        BrushLayoutButton(view, onLayout)
        Box {
            BrushHeaderActionButton(
                R.drawable.ic_dots_vertical, stringResource(R.string.brush_group_more_options), expanded,
            ) { expanded = true }
            menu(expanded) { expanded = false }
        }
    }
}
