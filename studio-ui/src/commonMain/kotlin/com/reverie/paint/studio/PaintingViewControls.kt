// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingSubPageHeader(title: String, onBack: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 38.dp)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .clickable(onClick = onBack)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(Res.drawable.ic_arrow_left), stringResource(Res.string.common_back),
            Modifier.size(18.dp), tint = colors.text,
        )
        Spacer(Modifier.width(6.dp))
        Text(title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun PaintingQuickSliderMode(mode: Int, onSelect: (Int) -> Unit) {
    val colors = RevoTheme.colors
    @Composable
    fun option(value: Int, title: String) {
        val selected = mode == value
        Row(
            Modifier.selectable(selected, role = Role.RadioButton) { onSelect(value) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoRadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(6.dp))
            Text(title, color = if (selected) colors.text else colors.subText, fontSize = 12.sp)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(Res.string.settings_quick_slider), Modifier.weight(1f).padding(end = 8.dp),
            color = colors.text, fontSize = 13.sp,
        )
        Row(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            option(1, stringResource(Res.string.settings_quick_slider_flow))
            option(0, stringResource(Res.string.settings_quick_slider_opacity))
        }
    }
}

@Composable
fun PaintingPanelPinningSwitch(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    val title = stringResource(Res.string.settings_panel_pinning_title)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = colors.text, fontSize = 13.sp)
            Text(stringResource(Res.string.settings_panel_pinning_desc), color = colors.subText, fontSize = 11.sp)
        }
        RevoSwitch(enabled, onChange, Modifier.semantics { contentDescription = title })
    }
}

@Composable
fun PaintingViewSampling(
    interpolation: Boolean, onInterpolation: (Boolean) -> Unit,
    grid: Boolean, onGrid: (Boolean) -> Unit,
) {
    StudioSwitchItem(
        stringResource(Res.string.settings_magnification_interpolation), interpolation,
        onCheckedChange = onInterpolation,
    )
    SettingsInnerDivider()
    StudioSwitchItem(stringResource(Res.string.settings_pixel_grid), grid, onCheckedChange = onGrid)
}

@Composable
fun PaintingPanelEvasionSwitch(enabled: Boolean, change: (Boolean) -> Unit) {
    StudioSwitchItem(
        stringResource(Res.string.auto_hide_panels_on_stroke_title), enabled,
        subtitle = stringResource(Res.string.auto_hide_panels_on_stroke_desc), onCheckedChange = change,
    )
}

@Composable
fun PaintingLayerHeaderSwitch(enabled: Boolean, change: (Boolean) -> Unit) {
    StudioSwitchItem(
        stringResource(Res.string.settings_layer_header_inherit_alpha_title), enabled,
        subtitle = stringResource(Res.string.settings_layer_header_inherit_alpha_desc), onCheckedChange = change,
    )
}

@Composable
fun PaintingBrushCanvasLimitSwitch(enabled: Boolean, ceiling: Int? = null, change: (Boolean) -> Unit) {
    val hint = if (ceiling == null) {
        stringResource(Res.string.settings_brush_size_scales_with_canvas_desc)
    } else {
        stringResource(Res.string.settings_brush_size_scales_with_canvas_ceiling, ceiling)
    }
    StudioSwitchItem(
        stringResource(Res.string.settings_brush_size_scales_with_canvas_title), enabled,
        subtitle = hint, onCheckedChange = change,
    )
}

@Composable
fun PaintingUndoBarSwitch(enabled: Boolean, change: (Boolean) -> Unit) {
    StudioSwitchItem(
        stringResource(Res.string.settings_undo_scrub_bar_title), enabled,
        subtitle = stringResource(Res.string.settings_undo_scrub_bar_desc), onCheckedChange = change,
    )
}

@Composable
fun PaintingViewSliderStyle(selected: QuickSliderStyle, onSelect: (QuickSliderStyle) -> Unit) {
    val colors = RevoTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(Res.string.layout_quick_slider_style_title), color = colors.text, fontSize = 13.sp)
        Text(stringResource(Res.string.layout_quick_slider_style_desc), color = colors.subText, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        PaintingQuickSliderStyleSelector(selected, onSelect)
    }
}

@Composable
fun PaintingQuickSliderStyleSelector(
    selected: QuickSliderStyle,
    onSelect: (QuickSliderStyle) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
    fontSize: TextUnit = 11.sp,
    trackColor: Color = RevoTheme.colors.panel,
) {
    val options = listOf(
        QuickSliderStyle.CLASSIC to Res.string.layout_quick_slider_style_classic,
        QuickSliderStyle.PILL_KNOB to Res.string.layout_quick_slider_style_pill,
        QuickSliderStyle.PILL_FILL to Res.string.layout_quick_slider_style_pill_fill,
        QuickSliderStyle.CAPY to Res.string.layout_quick_slider_style_capy,
    )
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = options.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        trackColor = trackColor,
        pillColor = RevoTheme.colors.accent,
        trackCornerRadius = RevoTheme.corners.md,
        pillCornerRadius = RevoTheme.corners.sm,
    ) { idx, isActive ->
        Text(
            text = stringResource(options[idx].second),
            color = if (isActive) RevoTheme.colors.onAccent else RevoTheme.colors.subText,
            fontSize = fontSize,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}
