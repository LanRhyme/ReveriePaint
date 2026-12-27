// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.brush_gate_direct_paint_engine
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StudioPresetGeneral(state: StudioState, preset: StudioPreset) {
    fun update(edit: (StudioPreset) -> StudioPreset) {
        val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
        state.presets.active = edit(current)
    }
    val config = preset.dynamics
    config.composite?.let { composite ->
        PaintingBrushBlendSettings(
            composite = composite,
            eraser = config.eraser,
            eraserTool = state.tool == StudioTool.Eraser,
            changeComposite = { id -> update { it.copy(dynamics = it.dynamics.withComposite(id)) } },
            changeEraser = { value -> update { it.copy(dynamics = it.dynamics.withEraser(value)) } },
            paintingMode = config.paintingMode?.let { mode ->
                {
                    val reason = if (config.smudgeActive) stringResource(Res.string.brush_gate_direct_paint_engine)
                    else null
                    PaintingBrushMode(mode, config.masking == true, reason) { value ->
                        update { it.copy(dynamics = it.dynamics.withPaintingMode(value)) }
                    }
                }
            },
        )
    }
    PaintingBrushStrokeAssistance(
        streamline = if (preset.smoothing == null) preset.streamline.toDouble() else null,
        taper = preset.taper.toDouble(),
        smoothing = {
            PaintingBrushSmoothing(state.smoothing, preset.smoothing) { profile ->
                update { it.copy(smoothing = profile) }
            }
        },
        changeStreamline = { value -> update { it.copy(streamline = value.toFloat()) } },
        changeTaper = { value -> update { it.copy(taper = value.toFloat()) } },
    ) { label, value, change ->
        BrushParameter(state, label, value.toFloat(), 0f..1f, "%") { change(it.toDouble()) }
    }
}
