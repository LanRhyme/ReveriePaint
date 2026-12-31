// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

internal val brushColorSources = listOf(
    "plain" to Res.string.brush_studio_color_src_plain,
    "gradient" to Res.string.brush_studio_color_src_gradient,
    "uniform_random" to Res.string.brush_studio_color_src_uniform,
    "total_random" to Res.string.brush_studio_color_src_total,
    "pattern" to Res.string.brush_studio_color_src_pattern,
    "pattern_locked" to Res.string.brush_studio_color_src_locked,
)

@Composable
fun PaintingBrushColorSource(
    source: BrushValue<String>,
    primary: Color,
    secondary: Color,
    mix: BrushValue<Double>,
    pressure: BrushValue<Boolean>,
    slider: BrushValueSlider,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    showMix: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val current = brushColorSources.firstOrNull { it.first.equals(source.value, ignoreCase = true) }
    StudioSelectorRow(
        label = stringResource(Res.string.brush_studio_color_source),
        valueText = stringResource(current?.second ?: Res.string.brush_studio_color_src_plain),
        textMain = textMain,
        textSub = textSub,
        onClick = { open = true },
    )
    StudioInnerDivider()

    if (showMix) {
        PaintingBrushColorMix(primary, secondary, mix, pressure, slider, textMain)
        StudioInnerDivider()
    }

    if (open) {
        val options = brushColorSources.map { (id, res) ->
            StudioPickerOption(id = id, label = stringResource(res), subtitle = id)
        }
        StudioOptionPickerDialog(
            title = stringResource(Res.string.brush_studio_color_source),
            options = options,
            selectedId = source.value,
            onSelect = source.change,
            onDismiss = { open = false },
        )
    }
}

/** Portable presets share these controls with the full editor but have no color source picker. */
@Composable
internal fun PaintingBrushColorMix(
    primary: Color,
    secondary: Color,
    mix: BrushValue<Double>,
    pressure: BrushValue<Boolean>,
    slider: BrushValueSlider,
    textMain: Color = RevoTheme.colors.text,
) {
    val label = stringResource(Res.string.brush_studio_color_secondary_mix)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, Modifier.weight(1f, fill = false), color = textMain, fontSize = 13.sp)
        Row(
            modifier = Modifier
                .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                .background(RevoTheme.colors.panelHi)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((-6).dp),
        ) {
            Box(Modifier.size(18.dp).clip(CircleShape).background(primary))
            Box(Modifier.size(18.dp).clip(CircleShape).background(secondary))
        }
    }
    slider(label, mix, 0.0, 1.0, "%")
    StudioSwitchItem(
        stringResource(Res.string.brush_studio_color_pressure_mix), pressure.value, textMain,
    ) { pressure.change(it) }
}

@Composable
fun PaintingBrushColorStrength(key: String, value: BrushValue<Double>, slider: BrushValueSlider) {
    val label = when (key) {
        "Darken" -> Res.string.brush_studio_color_darken
        "h" -> Res.string.brush_studio_color_hue_jitter
        "s" -> Res.string.brush_studio_color_sat_jitter
        "v" -> Res.string.brush_studio_color_val_jitter
        else -> return
    }
    slider(stringResource(label), value, 0.0, 1.0, "%")
}
