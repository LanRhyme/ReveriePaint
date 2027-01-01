// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.brush_gate_direct_paint_engine
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StudioPresetGeneral(state: StudioState, preset: StudioPreset) {
    fun update(edit: (StudioPreset) -> StudioPreset) {
        val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
        state.activePreset = edit(current)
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
    StudioStrokeAssistance(
        state, preset.streamline, preset.taper, preset.smoothing,
        changeSmoothing = { value -> update { it.copy(smoothing = value) } },
        changeStreamline = { value -> update { it.copy(streamline = value) } },
        changeTaper = { value -> update { it.copy(taper = value) } },
    )
}

@Composable
internal fun StudioStampGeneral(state: StudioState, stamp: StudioStamp) {
    val input = stamp.preset?.input ?: return
    val id = stamp.id
    StampBlendSettings(state, stamp)
    StudioStrokeAssistance(
        state, input.streamline, input.taper, input.smoothing,
        changeSmoothing = { value -> state.editStampInput(id) { it.copy(smoothing = value) } },
        changeStreamline = { value -> state.editStampInput(id) { it.copy(streamline = value) } },
        changeTaper = { value -> state.editStampInput(id) { it.copy(taper = value) } },
    )
    if (state.stamps.customId == id) StudioBrushLimits(state, id)
}

@Composable
private fun StudioStrokeAssistance(
    state: StudioState, streamline: Float, taper: Float, smoothing: BrushSmoothing?,
    changeSmoothing: (BrushSmoothing?) -> Unit, changeStreamline: (Float) -> Unit, changeTaper: (Float) -> Unit,
) {
    PaintingBrushStrokeAssistance(
        streamline = if (smoothing == null) streamline.toDouble() else null,
        taper = taper.toDouble(),
        smoothing = { PaintingBrushSmoothing(state.smoothing, smoothing, changeSmoothing) },
        changeStreamline = { changeStreamline(it.toFloat()) },
        changeTaper = { changeTaper(it.toFloat()) },
    ) { label, value, change ->
        BrushParameter(state, label, value.toFloat(), 0f..1f, "%") { change(it.toDouble()) }
    }
}
