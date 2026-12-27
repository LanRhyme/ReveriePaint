// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun brushGroupLabel(group: String) = stringResource(
    when (group) {
        BrushGroupIds.ALL -> Res.string.brush_tab_all
        BrushGroupIds.FAVORITE -> Res.string.brush_tab_fav
        BrushGroupIds.RECENT -> Res.string.brush_tab_recent
        BrushGroupIds.ERASER -> Res.string.brush_cat_eraser
        BrushGroupIds.MARKER -> Res.string.brush_cat_marker
        BrushGroupIds.SHAPE -> Res.string.brush_cat_shapes
        BrushGroupIds.PIXEL -> Res.string.brush_cat_pixel
        BrushGroupIds.FX -> Res.string.brush_cat_fx
        BrushGroupIds.INK -> Res.string.brush_cat_inking
        BrushGroupIds.PENCIL -> Res.string.brush_cat_pencil
        BrushGroupIds.WATERCOLOR -> Res.string.brush_cat_watercolor
        BrushGroupIds.BLEND -> Res.string.brush_cat_blender
        BrushGroupIds.SKETCH -> Res.string.brush_cat_sketch
        BrushGroupIds.PAINT -> Res.string.brush_cat_paint
        BrushGroupIds.TEXTURE -> Res.string.brush_cat_texture
        BrushGroupIds.STAMP -> Res.string.brush_cat_stamp
        else -> Res.string.brush_cat_basic
    },
)

@Composable
fun PaintingBrushCategory(
    group: String,
    title: String,
    selected: Boolean,
    gesture: Modifier,
    modifier: Modifier = Modifier,
    dragging: Boolean = false,
    menu: @Composable BoxScope.() -> Unit = {},
) {
    val colors = RevoTheme.colors
    val tint = if (selected) colors.accent else colors.subText
    val icon = when (group) {
        BrushGroupIds.FAVORITE -> Res.drawable.ic_star
        BrushGroupIds.RECENT -> Res.drawable.ic_clock
        else -> null
    }
    Box(
        modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 2.dp).height(38.dp)
            .graphicsLayer { alpha = if (dragging) .25f else 1f }
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(if (selected) colors.accent.copy(alpha = .16f) else Color.Transparent)
            .then(gesture),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(painterResource(icon), null, Modifier.size(14.dp), tint)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                title, Modifier.weight(1f, fill = false), color = tint, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        menu()
    }
}
