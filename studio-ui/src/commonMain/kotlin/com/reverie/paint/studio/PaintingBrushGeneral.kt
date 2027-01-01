// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** The independent eraser never replaces the brush's own blend mode. */
@Composable
fun PaintingBrushBlendSettings(
    composite: String,
    eraser: Boolean?,
    eraserTool: Boolean,
    changeComposite: (String) -> Unit,
    changeEraser: (Boolean) -> Unit,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    availableIds: Set<String>? = null,
    inputGuard: @Composable () -> Unit = {},
    paintingMode: (@Composable () -> Unit)? = null,
) {
    var choosing by remember { mutableStateOf(false) }
    StudioGroupCard(stringResource(Res.string.brush_studio_blend_and_mode)) {
        BrushBlendModeSelectorRow(
            label = stringResource(Res.string.brush_studio_composite_op),
            currentId = composite,
            eraserModeActive = eraser == true || eraserTool,
            onClick = { choosing = true },
            textMain = textMain,
            textSub = textSub,
        )
        if (eraser != null) {
            StudioInnerDivider()
            StudioSwitchItem(
                label = stringResource(Res.string.brush_studio_eraser_mode),
                checked = eraser,
                textMain = textMain,
                subtitle = stringResource(
                    if (eraserTool) Res.string.brush_studio_eraser_tool_active_hint
                    else Res.string.brush_studio_eraser_mode_desc,
                ),
                onCheckedChange = changeEraser,
            )
        }
        if (paintingMode != null) {
            StudioInnerDivider()
            paintingMode()
        }
    }
    if (choosing) {
        BrushBlendModePickerDialog(composite, changeComposite, { choosing = false }, availableIds, inputGuard)
    }
}

/** Hosts supply numeric entry and any per-brush filter controls. */
@Composable
fun PaintingBrushStrokeAssistance(
    streamline: Double?,
    taper: Double,
    changeStreamline: (Double) -> Unit,
    changeTaper: (Double) -> Unit,
    smoothing: @Composable () -> Unit = {},
    parameter: @Composable (String, Double, (Double) -> Unit) -> Unit,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_stroke_assist)) {
        smoothing()
        if (streamline != null) {
            parameter(stringResource(Res.string.brush_studio_dynamics_streamline), streamline, changeStreamline)
        }
        parameter(stringResource(Res.string.brush_studio_dynamics_taper), taper, changeTaper)
    }
}
