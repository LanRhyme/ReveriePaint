/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import com.reverie.paint.ui.components.SliderReadout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.StrokeFilters
import com.reverie.paint.model.BrushSmoothing
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

private val modes = listOf(
    PaintViewModel.SMOOTHING_OFF to R.string.settings_smoothing_mode_off,
    PaintViewModel.SMOOTHING_BASIC to R.string.settings_smoothing_mode_basic,
    PaintViewModel.SMOOTHING_WEIGHTED to R.string.settings_smoothing_mode_weighted,
    PaintViewModel.SMOOTHING_DYNAMIC to R.string.settings_smoothing_mode_dynamic,
    PaintViewModel.SMOOTHING_STABILIZER to R.string.settings_smoothing_mode_stabilizer,
    PaintViewModel.SMOOTHING_PIXEL to R.string.settings_smoothing_mode_pixel,
)

@Composable
internal fun StrokeSmoothingSettings(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val id = vm.sliderBrushId
    val custom = id?.let { vm.brushInputProfiles[it]?.smoothing }
    if (id != null && custom != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val mode = stringResource(modes.first { it.first == custom.mode }.second)
            Text(
                stringResource(R.string.smoothing_using_brush, mode), Modifier.weight(1f),
                color = colors.accent, fontSize = 12.sp,
            )
            RevoTextButton(onClick = { vm.setBrushSmoothing(id, null) }) {
                Text(stringResource(R.string.smoothing_follow_global), fontSize = 12.sp)
            }
        }
    }
    SmoothingControls(vm.globalSmoothing, vm::updateGlobalSmoothing, global = custom != null)
}

@Composable
internal fun BrushSmoothingSettings(vm: PaintViewModel, id: String) {
    val custom = vm.brushInputProfiles[id]?.smoothing
    FilterSwitch(R.string.smoothing_custom_brush, custom != null) {
        vm.setBrushSmoothing(id, if (it) vm.globalSmoothing else null)
    }
    if (custom == null) {
        FilterHint(R.string.smoothing_follow_global)
    } else {
        SmoothingControls(custom, { vm.setBrushSmoothing(id, it) })
    }
}

@Composable
private fun SmoothingControls(value: BrushSmoothing, update: (BrushSmoothing) -> Unit, global: Boolean = false) {
    val colors = RevoTheme.colors
    val mode = value.mode
    val options = value.options
    var open by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (global) R.string.smoothing_global else R.string.settings_stroke_stabilizer),
                Modifier.weight(1f).padding(end = 8.dp),
                color = colors.text,
                fontSize = 13.sp,
            )
            Box {
                RevoTextButton(onClick = { open = true }, modifier = Modifier.widthIn(max = 176.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(modes.first { it.first == mode }.second), fontSize = 12.sp)
                    }
                }
                RevoDropdownMenu(open, onDismissRequest = { open = false }) {
                    modes.forEach { (id, label) ->
                        RevoDropdownMenuItem(
                            text = stringResource(label),
                            selected = mode == id,
                            onClick = {
                                open = false
                                update(value.copy(mode = id))
                            },
                        )
                    }
                }
            }
        }
        when (mode) {
            PaintViewModel.SMOOTHING_BASIC -> {
                FilterSlider(R.string.settings_smoothing_strength, value.strength) {
                    update(value.copy(strength = it))
                }
            }
            PaintViewModel.SMOOTHING_WEIGHTED -> WeightedSettings(value, update)
            PaintViewModel.SMOOTHING_DYNAMIC -> {
                FilterSlider(R.string.settings_smoothing_mass, options.mass) {
                    update(value.copy(options = value.options.copy(mass = it)))
                }
                FilterSlider(R.string.settings_smoothing_drag, options.drag) {
                    update(value.copy(options = value.options.copy(drag = it)))
                }
                FilterHint(R.string.settings_smoothing_dynamic_hint)
            }
            PaintViewModel.SMOOTHING_STABILIZER -> {
                FilterSlider(
                    R.string.settings_smoothing_samples, options.samples.toDouble(),
                    1f..StrokeFilters.MAX_SAMPLES.toFloat(), options.samples.toString(),
                ) { update(value.copy(options = value.options.copy(samples = it.roundToInt()))) }
                FilterSlider(R.string.settings_smoothing_delay, options.delay, 0f..100f, px(options.delay)) {
                    update(value.copy(options = value.options.copy(delay = it.roundToInt().toDouble())))
                }
                FilterHint(R.string.settings_smoothing_delay_hint)
                FilterSwitch(R.string.settings_smoothing_finish, options.finishCurve) {
                    update(value.copy(options = value.options.copy(finishCurve = it)))
                }
                FilterSwitch(R.string.settings_smoothing_sensors, options.stabilizeSensors) {
                    update(value.copy(options = value.options.copy(stabilizeSensors = it)))
                }
            }
            PaintViewModel.SMOOTHING_PIXEL -> FilterHint(R.string.settings_smoothing_pixel_hint)
        }
    }
}

@Composable
private fun WeightedSettings(value: BrushSmoothing, update: (BrushSmoothing) -> Unit) {
    val linked = value.linked
    val range = PaintViewModel.SMOOTHING_DISTANCE_MIN.toFloat()..PaintViewModel.SMOOTHING_DISTANCE_MAX.toFloat()
    var expanded by remember { mutableStateOf(false) }
    FilterSlider(
        if (linked) R.string.settings_smoothing_distance else R.string.settings_smoothing_distance_min,
        value.minDistance, range, px(value.minDistance),
    ) { update(value.copy(minDistance = it, maxDistance = if (linked) it else value.maxDistance)) }
    if (!linked) {
        FilterSlider(
            R.string.settings_smoothing_distance_max, value.maxDistance,
            range, px(value.maxDistance),
        ) { update(value.copy(maxDistance = it)) }
    }
    RevoTextButton(onClick = { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = if (expanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down
            Icon(painterResource(icon), null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.settings_stroke_smoothing_advanced), fontSize = 12.sp)
        }
    }
    AnimatedVisibility(expanded, enter = RevoTheme.motion.expandEnter(), exit = RevoTheme.motion.collapseExit()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterSwitch(R.string.settings_smoothing_lock_distance, linked) {
                update(value.copy(linked = it, maxDistance = if (it) value.minDistance else value.maxDistance))
            }
            if (!linked) {
                val speed = value.options.weightedSpeed
                val speedText = ((speed * 10).roundToInt() / 10.0).toString()
                FilterSlider(
                    R.string.settings_smoothing_speed, speed, 0.1f..10f,
                    stringResource(R.string.settings_smoothing_speed_value, speedText),
                ) {
                    update(value.copy(options = value.options.copy(weightedSpeed = (it * 10).roundToInt() / 10.0)))
                }
                FilterHint(R.string.settings_smoothing_speed_hint)
            }
            FilterSwitch(R.string.settings_smoothing_scalable, value.scalable) {
                update(value.copy(scalable = it))
            }
            FilterHint(R.string.settings_smoothing_scalable_desc)
            FilterSwitch(R.string.settings_smoothing_pressure, value.pressure) {
                update(value.copy(pressure = it))
            }
            FilterHint(R.string.settings_smoothing_pressure_desc)
            FilterSlider(R.string.settings_smoothing_tail_aggressiveness, value.tail) {
                update(value.copy(tail = it))
            }
            FilterHint(R.string.settings_smoothing_tail_aggressiveness_desc)
        }
    }
}

private fun px(value: Double) = "${value.roundToInt()} px"

@Composable
private fun FilterSlider(
    label: Int,
    value: Double,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    display: String = "${(value * 100).roundToInt()}%",
    onValue: (Double) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(label), Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 12.sp)
            val unit = when {
                display.endsWith("%") -> "%"
                display.endsWith("px") -> "px"
                else -> ""
            }
            SliderReadout(display, value.toFloat(), range, unit) { onValue(it.toDouble()) }
        }
        RevoSlider(
            value = value.toFloat(),
            valueRange = range,
            onValueChange = { onValue(it.toDouble()) },
            modifier = Modifier.height(20.dp),
        )
    }
}

@Composable
private fun FilterSwitch(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 12.sp)
        RevoSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun FilterHint(label: Int) {
    Text(stringResource(label), color = RevoTheme.colors.subText, fontSize = 11.sp, lineHeight = 15.sp)
}
