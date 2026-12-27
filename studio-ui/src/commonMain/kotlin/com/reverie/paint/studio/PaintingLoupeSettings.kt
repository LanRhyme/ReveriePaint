// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingLoupeSettings(
    style: EyedropperLoupeStyle,
    onStyle: (EyedropperLoupeStyle) -> Unit,
    offset: EyedropperOffsetDirection,
    onOffset: (EyedropperOffsetDirection) -> Unit,
) {
    LoupeStyleSetting(style, onStyle)
    SettingsInnerDivider()
    LoupeOffsetSetting(offset, onOffset)
}

@Composable
internal fun LoupeStyleSetting(style: EyedropperLoupeStyle, onStyle: (EyedropperLoupeStyle) -> Unit) {
    val description = when (style) {
        EyedropperLoupeStyle.CENTERED -> Res.string.settings_eyedropper_style_centered_desc
        EyedropperLoupeStyle.CLASSIC -> Res.string.settings_eyedropper_style_classic_desc
    }
    LoupeChoice(
        Res.string.settings_eyedropper_style_title, description, style, onStyle,
        listOf(
            EyedropperLoupeStyle.CENTERED to Res.string.settings_eyedropper_style_centered,
            EyedropperLoupeStyle.CLASSIC to Res.string.settings_eyedropper_style_classic,
        ),
    )
}

@Composable
internal fun LoupeOffsetSetting(offset: EyedropperOffsetDirection, onOffset: (EyedropperOffsetDirection) -> Unit) {
    LoupeChoice(
        Res.string.settings_eyedropper_offset_title, Res.string.settings_eyedropper_offset_desc, offset, onOffset,
        listOf(
            EyedropperOffsetDirection.NONE to Res.string.settings_eyedropper_offset_none,
            EyedropperOffsetDirection.TOP to Res.string.settings_eyedropper_offset_top,
            EyedropperOffsetDirection.TOP_LEFT to Res.string.settings_eyedropper_offset_top_left,
            EyedropperOffsetDirection.TOP_RIGHT to Res.string.settings_eyedropper_offset_top_right,
        ),
    )
}

@Composable
private fun <T> LoupeChoice(
    title: StringResource,
    description: StringResource,
    selected: T,
    onSelect: (T) -> Unit,
    options: List<Pair<T, StringResource>>,
) {
    val colors = RevoTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(title), color = colors.text, fontSize = 13.sp)
        Text(stringResource(description), color = colors.subText, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        RevoSegmentedBar(
            count = options.size,
            selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0),
            onSelect = { index -> options.getOrNull(index)?.let { onSelect(it.first) } },
            modifier = Modifier.fillMaxWidth().height(34.dp),
            trackColor = colors.panel,
            pillColor = colors.accent,
            trackCornerRadius = RevoTheme.corners.md,
            pillCornerRadius = RevoTheme.corners.sm,
        ) { index, active ->
            Text(
                stringResource(options[index].second),
                color = if (active) colors.onAccent else colors.subText,
                fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
            )
        }
    }
}
