// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable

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
