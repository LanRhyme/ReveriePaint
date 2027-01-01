// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun StudioSmoothing(state: StudioState) {
    @Composable
    fun slider(
        title: String, value: Double, range: ClosedFloatingPointRange<Float> = 0f..1f, update: (Double) -> Unit,
    ) {
        BrushParameter(
            state, title, value.toFloat(), range, if (range.endInclusive == 1f) "%" else "",
        ) { update(it.toDouble()) }
    }

    val preset = state.activePreset
    val stamp = state.stamps.current?.takeIf { preset == null && state.brushEditorTool == StudioTool.Brush }
    val custom = preset?.smoothing ?: stamp?.preset?.input?.smoothing
    PaintingGlobalSmoothing(state.smoothing, custom, { state.smoothing = it }) {
        val current = state.activePreset
        if (stamp != null) {
            state.editStampInput(stamp.id) { it.copy(smoothing = null) }
        } else if (current != null && current.filename == preset?.filename) {
            state.activePreset = current.copy(smoothing = null)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RevoCheckbox(state.speedPressure, { state.speedPressure = it })
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.simulate_pressure), color = RevoTheme.colors.text, fontSize = 12.sp)
    }
    if (state.speedPressure) {
        slider(
            stringResource(Res.string.simulate_strength), state.speedPressureInfluence.toDouble(), .05f..1f,
        ) { state.speedPressureInfluence = it.toFloat() }
    }
    slider(stringResource(Res.string.pressure_smoothing), state.pressureSmoothing.toDouble()) {
        state.pressureSmoothing = it.toFloat()
    }
    RevoTextButton({
        state.smoothing = BrushSmoothing()
        state.pressureSmoothing = 0f
        state.speedPressure = false
        state.speedPressureInfluence = .7f
    }) { Text(stringResource(Res.string.smoothing_reset), fontSize = 12.sp) }
}
