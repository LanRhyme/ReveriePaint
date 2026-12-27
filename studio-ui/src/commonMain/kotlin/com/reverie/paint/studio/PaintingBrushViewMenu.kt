// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

private val BrushPanelViewMode.icon get() = when (this) {
    BrushPanelViewMode.STROKE_ICON_NAME -> Res.drawable.ic_brush_quick
    BrushPanelViewMode.STROKE_NAME -> Res.drawable.ic_shape_stroke
    BrushPanelViewMode.TWO_COLUMN -> Res.drawable.ic_columns_2
    BrushPanelViewMode.LIST -> Res.drawable.ic_menu
    BrushPanelViewMode.GRID -> Res.drawable.ic_grid
}

private val BrushPanelViewMode.title get() = when (this) {
    BrushPanelViewMode.STROKE_ICON_NAME -> Res.string.brush_view_mode_stroke_icon
    BrushPanelViewMode.STROKE_NAME -> Res.string.brush_view_mode_stroke_only
    BrushPanelViewMode.TWO_COLUMN -> Res.string.brush_view_mode_two_col
    BrushPanelViewMode.LIST -> Res.string.brush_view_mode_list
    BrushPanelViewMode.GRID -> Res.string.brush_view_mode_grid
}

@Composable
fun PaintingBrushHeaderAction(
    icon: Painter,
    contentDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    Box(
        Modifier.size(28.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .background(if (highlighted) colors.accent.copy(alpha = .16f) else colors.panelHi.copy(alpha = .5f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, Modifier.size(15.dp), if (highlighted) colors.accent else colors.subText)
    }
}

@Composable
fun PaintingBrushViewMenu(current: BrushPanelViewMode, select: (BrushPanelViewMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PaintingBrushHeaderAction(
            painterResource(current.icon), stringResource(Res.string.brush_view_mode_desc), open,
        ) { open = true }
        RevoDropdownMenu(open, { open = false }, modifier = Modifier.width(196.dp)) {
            for (mode in BrushPanelViewMode.entries) {
                RevoDropdownMenuItem(
                    text = stringResource(mode.title),
                    leadingIcon = { Icon(painterResource(mode.icon), null, Modifier.size(18.dp)) },
                    selected = current == mode,
                    onClick = {
                        open = false
                        select(mode)
                    },
                )
            }
        }
    }
}

@Composable
fun PaintingEmptyBrushCategory(category: String) {
    val (icon, title, detail) = when (category) {
        BrushGroupIds.FAVORITE -> Triple(
            Res.drawable.ic_star, Res.string.brush_empty_fav_title, Res.string.brush_empty_fav_desc,
        )
        BrushGroupIds.RECENT -> Triple(
            Res.drawable.ic_clock, Res.string.brush_empty_recent_title, Res.string.brush_empty_recent_desc,
        )
        else -> Triple(
            Res.drawable.ic_brush, Res.string.brush_empty_category_title, Res.string.brush_empty_category_desc,
        )
    }
    val tint = RevoTheme.colors.subText
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(icon), null, Modifier.size(36.dp), tint.copy(alpha = .35f))
        Spacer(Modifier.height(8.dp))
        Text(stringResource(title), color = tint, fontSize = 13.sp)
        Spacer(Modifier.height(2.dp))
        Text(stringResource(detail), color = tint.copy(alpha = .6f), fontSize = 11.sp)
    }
}
