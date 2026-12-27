// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingBrushMode(
    mode: Int, masking: Boolean, gateReason: String?,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    change: (Int) -> Unit,
) {
    PaintingBrushGate(gateReason, textSub) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedRow(
                label = stringResource(Res.string.brush_studio_painting_mode),
                options = listOf(
                    2 to stringResource(Res.string.brush_studio_painting_wash),
                    1 to stringResource(Res.string.brush_studio_painting_buildup),
                ),
                selected = if (masking) 2 else mode,
                enabled = !masking,
                textMain = textMain,
                textSub = textSub,
                onSelect = { if (gateReason == null) change(it) },
            )
            Text(
                text = stringResource(
                    if (masking) Res.string.brush_studio_painting_masking_locked
                    else Res.string.brush_studio_painting_mode_desc,
                ),
                color = textSub,
                fontSize = 11.sp,
                lineHeight = 14.sp,
            )
        }
    }
}

@Composable
fun PaintingMaskSmudgeHint(textSub: Color = RevoTheme.colors.subText) {
    Text(
        text = stringResource(Res.string.brush_studio_masking_smudge_hint),
        color = textSub,
        fontSize = 11.sp,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
fun PaintingBrushEngine(
    current: String,
    supported: Set<String>? = null,
    gateReason: String? = null,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    change: (String) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val engines = listOf(
        PaintOpIds.PAINTBRUSH to Res.string.brush_studio_engine_pixel,
        PaintOpIds.COLOR_SMUDGE to Res.string.brush_studio_engine_smudge,
        PaintOpIds.SPRAY to Res.string.brush_studio_engine_spray,
        PaintOpIds.SKETCH to Res.string.brush_studio_engine_sketch,
        PaintOpIds.HAIRY to Res.string.brush_studio_engine_hairy,
        PaintOpIds.ROUND_MARKER to Res.string.brush_studio_engine_marker,
        PaintOpIds.HATCHING to Res.string.brush_studio_engine_hatching,
        PaintOpIds.CURVE to Res.string.brush_studio_engine_curve,
        PaintOpIds.PARTICLE to Res.string.brush_studio_engine_particle,
        PaintOpIds.GRID to Res.string.brush_studio_engine_grid,
        PaintOpIds.EXPERIMENT to Res.string.brush_studio_engine_experiment,
        PaintOpIds.TANGENT_NORMAL to Res.string.brush_studio_engine_tangent,
        PaintOpIds.DEFORM to Res.string.brush_studio_engine_deform,
        PaintOpIds.DUPLICATE to Res.string.brush_studio_engine_duplicate,
        PaintOpIds.FILTER to Res.string.brush_studio_engine_filter,
    )
    val title = stringResource(Res.string.brush_studio_engine_picker_title)
    val label = engines.firstOrNull { it.first == current }?.second ?: Res.string.brush_studio_engine_pixel
    PaintingBrushGate(gateReason, textSub) {
        StudioSelectorRow(
            label = title,
            valueText = stringResource(label),
            textMain = textMain,
            textSub = textSub,
            onClick = { if (gateReason == null) choosing = true },
        )
    }
    if (choosing && gateReason == null) {
        val choices = engines.filter { supported == null || it.first in supported }
        StudioOptionPickerDialog(
            title = title,
            options = choices.map { (id, res) -> StudioPickerOption(id, stringResource(res), subtitle = id) },
            selectedId = current,
            onSelect = change,
            onDismiss = { choosing = false },
        )
    }
}
