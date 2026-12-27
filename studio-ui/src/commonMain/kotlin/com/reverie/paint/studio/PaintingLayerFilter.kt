// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingFilterIcon(thumbnail: Boolean, accent: Color = RevoTheme.colors.accent) {
    val modifier = if (thumbnail) Modifier.fillMaxSize().background(accent.copy(alpha = .15f)) else Modifier
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(
            painterResource(Res.drawable.ic_image_adjust), stringResource(Res.string.layer_filter_layer),
            modifier = Modifier.size(if (thumbnail) 20.dp else 12.dp), tint = accent,
        )
    }
}

@Composable
fun PaintingAdjustFilterLayer(enabled: Boolean = true, configure: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(colors.accent.copy(alpha = .15f))
            .clickable(enabled = enabled, onClick = configure).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(Res.drawable.ic_image_adjust), null, Modifier.size(20.dp), tint = colors.icon)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(Res.string.layer_filter_adjust_title), color = colors.text,
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(stringResource(Res.string.layer_filter_adjust_desc), color = colors.subText, fontSize = 11.sp)
        }
        Icon(painterResource(Res.drawable.ic_chevron), null, Modifier.size(14.dp), tint = colors.icon)
    }
}

@Composable
fun PaintingFilterParameter(
    label: String, value: String, selected: Boolean, onSelect: () -> Unit, onEditValue: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.xs)
    Row(
        modifier = Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .background(if (selected) colors.accent.copy(alpha = .14f) else Color.Transparent)
            .clickable(onClick = onSelect).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(8.dp).clip(CircleShape)
                .background(if (selected) colors.accent else colors.subText.copy(alpha = .4f)),
        )
        Text(
            label, Modifier.weight(1f), color = if (selected) colors.accentHi else colors.text,
            fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        Text(
            value,
            modifier = Modifier.clip(shape).background(if (selected) colors.panelHi else colors.panel)
                .border(.8.dp, if (selected) colors.accent.copy(alpha = .6f) else colors.border, shape)
                .clickable(onClick = onEditValue).padding(horizontal = 10.dp, vertical = 3.dp),
            color = if (selected) colors.accentHi else colors.subText,
            fontSize = 12.sp, fontWeight = FontWeight.Medium,
        )
    }
}

/** Android filter 7 extracts ink, filter 20 maps luminance into the alpha channel. */
@Composable
fun PaintingFilterAlphaOption(filterId: Int, checked: Boolean, update: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    val label = if (filterId == 7) {
        Res.string.filter_invert_lineart_label
    } else Res.string.filter_lum_opacity_invert_label
    val value = if (filterId == 7) {
        if (checked) Res.string.color_white else Res.string.color_black
    } else {
        if (checked) Res.string.filter_lum_opacity_inverted else Res.string.filter_lum_opacity_default
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f), color = colors.text, fontSize = 12.sp)
        Text(
            stringResource(value), color = if (checked) colors.onAccent else colors.subText, fontSize = 11.sp,
            modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .background(if (checked) colors.accent else colors.panelHi)
                .clickable { update(!checked) }.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun PaintingFilterMode(filterId: Int, selected: Int, update: (Int) -> Unit) {
    val (label, choices) = when (filterId) {
        8 -> Res.string.filter_edge_extract_mode to listOf(
            Res.string.sobel_mode_white_bg_black_line, Res.string.sobel_mode_black_bg_color,
            Res.string.sobel_mode_transparent_lineart,
        )
        9 -> Res.string.filter_emboss_preserve_color_label to listOf(
            Res.string.filter_emboss_classic_gray, Res.string.filter_emboss_preserve_color,
        )
        25 -> Res.string.filter_neon_color_mode to listOf(
            Res.string.neon_mode_enhanced, Res.string.neon_mode_cyber,
            Res.string.neon_mode_purple, Res.string.neon_mode_gold,
        )
        else -> return
    }
    val colors = RevoTheme.colors
    val highlighted = filterId == 9 && selected == 1
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f), color = colors.text, fontSize = 12.sp)
        Text(
            stringResource(choices.getOrElse(selected) { choices.first() }), fontSize = 11.sp,
            color = if (highlighted) colors.onAccent else if (filterId == 9) colors.subText else colors.accent,
            modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .background(if (highlighted) colors.accent else colors.panelHi)
                .clickable { update((selected + 1) % choices.size) }.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

// Persisted in ORA by index. Keep the order in sync with DesktopSpatialFilters.cpp.
internal val keyingColors = listOf(0xffffff, 0x000000, 0x00ff00, 0x0000ff)

@Composable
fun PaintingKeyColor(selected: Int, update: (Int) -> Unit) {
    val palette = RevoTheme.colors
    val names = listOf(
        Res.string.color_white_short, Res.string.color_black_short,
        Res.string.color_green_short, Res.string.color_blue_short,
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.filter_target_keying_color), Modifier.weight(1f),
            color = palette.text, fontSize = 12.sp,
        )
        keyingColors.forEachIndexed { index, color ->
            Text(
                stringResource(names[index]), fontSize = 11.sp,
                color = if (selected == color) palette.onAccent else palette.text,
                modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(if (selected == color) palette.accent else palette.panelHi)
                    .clickable { update(color) }.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}
