// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

internal fun StudioState.editStampSmudge(id: String, change: StampSmudge.() -> StampSmudge): Boolean {
    if (brushEditorTool != StudioTool.Brush || activePreset != null || stamps.current?.preset?.smudge == null) {
        return false
    }
    return stamps.editPreset(id) { it.copy(smudge = it.smudge?.change()) }
}

@Composable
internal fun StampSmudgeSettings(state: StudioState, id: String, preset: StampPreset) {
    val wet = preset.smudge ?: return
    fun edit(change: StampSmudge.() -> StampSmudge) {
        state.editStampSmudge(id, change)
    }
    fun number(value: Float, change: StampSmudge.(Float) -> StampSmudge) =
        BrushValue(value.toDouble()) { edit { change(it.toFloat()) } }

    val sensors = remember { listOf(BrushSensor.PRESSURE) }
    StudioGroupCard(stringResource(Res.string.brush_studio_color_smudge_title)) {
        PaintingSmudgeControls(
            smudgeMode = BrushValue(wet.mode) { edit { copy(mode = it) } },
            smudgeSmearAlpha = BrushValue(wet.smearAlpha) { edit { copy(smearAlpha = it) } },
            smudgeOverlayMode = BrushValue(wet.overlayMode) { edit { copy(overlayMode = it) } },
            smudgeUseNewEngine = BrushValue(wet.useNewEngine) { edit { copy(useNewEngine = it) } },
            smudgeLength = number(wet.length) { copy(length = it) },
            colorRate = number(wet.colorRate) { copy(colorRate = it) },
            smudgeRadius = number(wet.radius) { copy(radius = it) },
            slider = state.surfaceSlider(),
        ) { key, label ->
            val channel = StampChannel.valueOf(key)
            PaintingDynamicCurveEditor(
                config = preset.pressureOption(channel),
                onConfigChange = { option ->
                    state.stamps.editPreset(id) { it.withPressureCurve(channel, option) }
                },
                title = label, sensors = sensors, showStrength = false,
            )
        }
    }
}
