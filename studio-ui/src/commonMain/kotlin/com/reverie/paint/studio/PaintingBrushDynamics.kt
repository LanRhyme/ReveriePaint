// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

enum class StudioTab(val titleRes: StringResource, val iconRes: DrawableResource) {
    GENERAL(Res.string.brush_studio_tab_general, Res.drawable.ic_sliders),
    TIP(Res.string.brush_studio_tab_tip, Res.drawable.ic_pencil),
    STROKE(Res.string.brush_studio_tab_stroke, Res.drawable.ic_brush_quick),
    DYNAMICS(Res.string.brush_studio_tab_dynamics, Res.drawable.ic_line),
    COLOR(Res.string.brush_studio_tab_color, Res.drawable.ic_palette),
    TEXTURE(Res.string.brush_studio_tab_texture, Res.drawable.ic_grid),
    MASKING(Res.string.brush_studio_tab_masking, Res.drawable.ic_layers),
    PRESET(Res.string.brush_studio_tab_engine, Res.drawable.ic_settings),
}

@Composable
fun PaintingBrushNavigation(
    tabs: List<StudioTab>, current: StudioTab, select: (StudioTab) -> Unit, vertical: Boolean,
) {
    PaintingBrushTabs(
        tabs, current, select, vertical,
        title = { stringResource(it.titleRes) }, icon = { painterResource(it.iconRes) },
    )
}

@Composable
fun StudioSwitchItem(
    label: String,
    checked: Boolean,
    textMain: Color = RevoTheme.colors.text,
    subtitle: String? = null,
    labelFontSize: TextUnit = 13.sp,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                checked, interactionSource = null, indication = null, role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, color = textMain, fontSize = labelFontSize)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        RevoSwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun PaintingMaskSwitch(
    enabled: Boolean, change: (Boolean) -> Unit,
    textMain: Color = RevoTheme.colors.text,
    hint: @Composable () -> Unit = {},
) {
    StudioCard {
        StudioSwitchItem(
            stringResource(Res.string.brush_studio_masking_enable), enabled, textMain, onCheckedChange = change,
        )
        hint()
    }
}

private val coreOptions = listOf(
    "Size" to Res.string.brush_studio_dyn_size,
    "Opacity" to Res.string.brush_studio_dyn_opacity,
    "Flow" to Res.string.brush_studio_dyn_flow,
    "Rotation" to Res.string.brush_studio_dyn_rotation,
)
private val shapeOptions = listOf(
    "Spacing" to Res.string.brush_studio_dyn_spacing,
    "Scatter" to Res.string.brush_studio_dyn_scatter,
    "Ratio" to Res.string.brush_studio_dyn_ratio,
    "Softness" to Res.string.brush_studio_dyn_softness,
    "Sharpness" to Res.string.brush_studio_dyn_sharpness,
)
private val colorOptions = listOf(
    "Darken" to Res.string.brush_studio_dyn_darken,
    "h" to Res.string.brush_studio_dyn_hue,
    "s" to Res.string.brush_studio_dyn_sat,
    "v" to Res.string.brush_studio_dyn_val,
)

internal val dynamicsKeys = (coreOptions + shapeOptions).map { it.first }
internal val colorDynamicsKeys = colorOptions.map { it.first }

@Composable
private fun CurveGroup(
    title: StringResource,
    options: List<Pair<String, StringResource>>,
    supported: (String) -> Boolean,
    render: @Composable (String, String) -> Unit,
    footer: @Composable () -> Unit = {},
    header: @Composable () -> Unit = {},
) {
    if (options.none { supported(it.first) }) return
    StudioGroupCard(stringResource(title)) {
        header()
        var first = true
        for ((key, label) in options) {
            if (!supported(key)) continue
            if (!first) StudioInnerDivider()
            first = false
            render(key, stringResource(label))
        }
        footer()
    }
}

@Composable
fun PaintingBrushDynamics(
    supported: (String) -> Boolean = { true },
    followDirection: @Composable () -> Unit = {},
    render: @Composable (key: String, label: String) -> Unit,
) {
    CurveGroup(Res.string.brush_studio_core_dynamics, coreOptions, supported, render, followDirection)
    CurveGroup(Res.string.brush_studio_shape_dynamics, shapeOptions, supported, render)
}

@Composable
fun PaintingColorDynamics(
    supported: (String) -> Boolean = { true },
    header: @Composable () -> Unit = {},
    render: @Composable (String, String) -> Unit,
) {
    CurveGroup(Res.string.brush_studio_color_jitter_title, colorOptions, supported, render, header = header)
}
