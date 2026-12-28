// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*

@Composable
internal fun StudioGradientPanel(state: StudioState) {
    val draft = state.gradientDraft
    var offset by remember(state) { mutableStateOf(Offset.Zero) }
    StudioToolPanel(state, { offset }, { offset = it }) {
        val gradient = state.gradient
        val source = if (gradient.stops.isNotEmpty()) 2 else if (state.fadeToTransparent) 0 else 1
        PaintingGradientPanel(
            stops = gradient.effectiveStops(state),
            source = source,
            onSource = { mode ->
                if (mode == 2) {
                    // Opening the stop editor turns a dynamic ramp into a snapshot of the two inks.
                    if (source != 2) state.gradient = gradient.copy(stops = gradient.effectiveStops(state))
                    state.editingGradient = true
                } else {
                    state.fadeToTransparent = mode == 0
                    state.gradient = gradient.copy(stops = emptyList())
                }
            },
            type = gradient.kind, onType = { state.gradient = gradient.copy(kind = it) },
            reverse = gradient.reverse, onReverse = { state.gradient = gradient.copy(reverse = it) },
            repeat = gradient.repeat,
            onRepeat = if (gradient.kind == 2) null else { value -> state.gradient = gradient.copy(repeat = value) },
            blendMode = gradient.blendMode, onBlendMode = { state.gradient = gradient.copy(blendMode = it) },
            dither = gradient.dither, onDither = { state.gradient = gradient.copy(dither = it) },
            active = draft.active, canFinish = !state.busy && !draft.dragging, pinActions = true,
            onConfirm = { state.commitGradient() }, onCancel = { state.cancelGradient() },
        ) {
            PaintingToolAmount(
                title = Res.string.gradient_opacity, value = gradient.opacity * 100f, range = 1..100,
                onValue = { state.gradient = gradient.copy(opacity = it / 100f) },
                modifier = Modifier.fillMaxWidth(), labelWidth = 56.dp, unit = "%",
            )
        }
    }
}
