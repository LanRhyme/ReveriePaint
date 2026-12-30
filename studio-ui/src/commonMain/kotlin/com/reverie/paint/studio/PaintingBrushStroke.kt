// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

internal fun brushSpacingRange(automatic: Boolean) = if (automatic) .05..3.0 else .02..2.5

@Composable
fun PaintingBrushStroke(
    automatic: BrushValue<Boolean>,
    spacing: BrushValue<Double>,
    isotropic: BrushValue<Boolean>,
    scatter: BrushValue<Double>,
    bothAxes: BrushValue<Boolean>,
    sizeJitter: BrushValue<Double>,
    slider: BrushValueSlider,
    speedSize: BrushValue<Double>? = null,
    airbrush: BrushValue<Boolean>? = null,
    airbrushRate: BrushValue<Double>? = null,
    spacingGate: String? = null,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_spacing_section)) {
        PaintingBrushGate(spacingGate, textSub) {
            Column {
                StudioSwitchItem(
                    stringResource(Res.string.brush_studio_use_auto_spacing), automatic.value, textMain,
                ) { automatic.change(it) }
                val range = brushSpacingRange(automatic.value)
                val label = if (automatic.value) Res.string.brush_studio_auto_spacing_coeff
                    else Res.string.brush_studio_dynamics_spacing
                slider(stringResource(label), spacing, range.start, range.endInclusive, "%")
                StudioSwitchItem(
                    stringResource(Res.string.brush_studio_isotropic_spacing), isotropic.value, textMain,
                ) { isotropic.change(it) }
            }
        }
    }

    StudioGroupCard(stringResource(Res.string.brush_studio_dynamics_spacing_scatter)) {
        PaintingBrushScatter(scatter, bothAxes, slider, textMain, textSub)
        StudioInnerDivider()
        slider(stringResource(Res.string.brush_studio_jitter_size), sizeJitter, 0.0, 1.0, "%")
        if (speedSize != null) {
            slider(stringResource(Res.string.brush_studio_press_speed), speedSize, 0.0, 1.0, "%")
        }
    }

    if (airbrush != null && airbrushRate != null) {
        StudioGroupCard(stringResource(Res.string.brush_studio_dynamics_airbrush_mode)) {
            StudioSwitchItem(
                stringResource(Res.string.brush_studio_dynamics_airbrush_enable), airbrush.value, textMain,
            ) { airbrush.change(it) }
            if (airbrush.value) {
                slider(
                    stringResource(Res.string.brush_studio_dynamics_airbrush_rate), airbrushRate, 10.0, 120.0,
                    stringResource(Res.string.brush_studio_unit_dabs_per_sec),
                )
            }
        }
    }
}

@Composable
internal fun PaintingBrushScatter(
    scatter: BrushValue<Double>,
    bothAxes: BrushValue<Boolean>,
    slider: BrushValueSlider,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
) {
    slider(stringResource(Res.string.brush_studio_dynamics_scatter), scatter, 0.0, 1.0, "%")
    PaintingScatterAxes(bothAxes, textMain, textSub)
}

@Composable
internal fun PaintingScatterAxes(bothAxes: BrushValue<Boolean>, textMain: Color, textSub: Color) {
    StudioSegmentedRow(
        label = stringResource(Res.string.brush_studio_scatter_axes),
        options = listOf(
            1 to stringResource(Res.string.brush_studio_scatter_both),
            0 to stringResource(Res.string.brush_studio_scatter_normal),
        ),
        selected = if (bothAxes.value) 1 else 0,
        textMain = textMain,
        textSub = textSub,
        onSelect = { bothAxes.change(it == 1) },
    )
}
