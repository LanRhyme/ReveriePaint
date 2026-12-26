// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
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
import kotlin.math.roundToInt

private val modes = mapOf(
    BrushSmoothing.OFF to Res.string.smoothing_none,
    BrushSmoothing.BASIC to Res.string.smoothing_basic,
    BrushSmoothing.WEIGHTED to Res.string.smoothing_weighted,
    BrushSmoothing.DYNAMIC to Res.string.smoothing_dynamic,
    BrushSmoothing.STABILIZER to Res.string.smoothing_stabilizer,
    BrushSmoothing.PIXEL to Res.string.smoothing_pixel,
)

@Composable
internal fun StudioSmoothing(state: StudioState) {
    var choosing by remember { mutableStateOf(false) }
    val smoothing = state.smoothing
    val options = smoothing.options

    @Composable
    fun slider(
        title: String, value: Double, range: ClosedFloatingPointRange<Float> = 0f..1f, update: (Double) -> Unit,
    ) {
        val display = if (range.endInclusive == 1f) "${(value * 100).roundToInt()}%" else value.roundToInt().toString()
        Text("$title   $display", color = RevoTheme.colors.text, fontSize = 12.sp)
        RevoSlider(value.toFloat(), { update(it.toDouble()) }, valueRange = range)
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.smoothing), Modifier.weight(1f), fontSize = 12.sp)
        Box {
            RevoTextButton({ choosing = true }) {
                Text(stringResource(modes.getValue(smoothing.mode)), fontSize = 12.sp)
                Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp))
            }
            RevoDropdownMenu(choosing, { choosing = false }) {
                for ((mode, label) in modes) {
                    RevoDropdownMenuItem(
                        stringResource(label), selected = smoothing.mode == mode,
                        onClick = {
                            state.smoothing = smoothing.copy(mode = mode)
                            choosing = false
                        },
                    )
                }
            }
        }
    }
    when (smoothing.mode) {
        BrushSmoothing.BASIC -> slider(stringResource(Res.string.smoothing_strength), smoothing.strength) {
            state.smoothing = smoothing.copy(strength = it)
        }
        BrushSmoothing.WEIGHTED -> {
            slider(stringResource(Res.string.smoothing_distance), smoothing.minDistance, 1f..300f) {
                state.smoothing = smoothing.copy(minDistance = it, maxDistance = it)
            }
        }
        BrushSmoothing.DYNAMIC -> {
            slider(stringResource(Res.string.smoothing_mass), options.mass) {
                state.smoothing = smoothing.copy(options = options.copy(mass = it))
            }
            slider(stringResource(Res.string.smoothing_drag), options.drag) {
                state.smoothing = smoothing.copy(options = options.copy(drag = it))
            }
        }
        BrushSmoothing.STABILIZER -> {
            slider(stringResource(Res.string.smoothing_samples), options.samples.toDouble(), 1f..300f) {
                state.smoothing = smoothing.copy(options = options.copy(samples = it.roundToInt()))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RevoCheckbox(options.finishCurve, {
                    state.smoothing = smoothing.copy(options = options.copy(finishCurve = it))
                })
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.smoothing_finish), fontSize = 12.sp)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RevoCheckbox(state.speedPressure, { state.speedPressure = it })
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.simulate_pressure), fontSize = 12.sp)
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
        state.smoothing = BrushSmoothing(mode = BrushSmoothing.OFF, strength = .5)
        state.pressureSmoothing = 0f
        state.speedPressure = false
        state.speedPressureInfluence = .7f
    }) { Text(stringResource(Res.string.smoothing_reset), fontSize = 12.sp) }
}
