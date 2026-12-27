/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.StrokeFilters
import com.reverie.paint.studio.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

private val modes = listOf(
    BrushSmoothing.OFF to Res.string.settings_smoothing_mode_off,
    BrushSmoothing.BASIC to Res.string.settings_smoothing_mode_basic,
    BrushSmoothing.WEIGHTED to Res.string.settings_smoothing_mode_weighted,
    BrushSmoothing.DYNAMIC to Res.string.settings_smoothing_mode_dynamic,
    BrushSmoothing.STABILIZER to Res.string.settings_smoothing_mode_stabilizer,
    BrushSmoothing.PIXEL to Res.string.settings_smoothing_mode_pixel,
)

@Composable
fun PaintingGlobalSmoothing(
    value: BrushSmoothing,
    custom: BrushSmoothing?,
    update: (BrushSmoothing) -> Unit,
    clearCustom: () -> Unit,
) {
    val colors = RevoTheme.colors
    if (custom != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val mode = stringResource(modes.first { it.first == custom.mode }.second)
            Text(
                stringResource(Res.string.smoothing_using_brush, mode), Modifier.weight(1f),
                color = colors.accent, fontSize = 12.sp,
            )
            RevoTextButton(onClick = clearCustom) {
                Text(stringResource(Res.string.smoothing_follow_global), fontSize = 12.sp)
            }
        }
    }
    SmoothingControls(value, update, global = custom != null)
}

@Composable
fun PaintingBrushSmoothing(
    global: BrushSmoothing,
    custom: BrushSmoothing?,
    update: (BrushSmoothing?) -> Unit,
) {
    FilterSwitch(Res.string.smoothing_custom_brush, custom != null) {
        update(if (it) global else null)
    }
    if (custom == null) {
        FilterHint(Res.string.smoothing_follow_global)
    } else {
        SmoothingControls(custom, update)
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
                stringResource(if (global) Res.string.smoothing_global else Res.string.settings_stroke_stabilizer),
                Modifier.weight(1f).padding(end = 8.dp),
                color = colors.text,
                fontSize = 13.sp,
            )
            Box {
                RevoTextButton(onClick = { open = true }, modifier = Modifier.widthIn(max = 176.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(Res.drawable.ic_chevron_down), null, Modifier.size(16.dp))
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
            BrushSmoothing.BASIC -> {
                FilterSlider(Res.string.settings_smoothing_strength, value.strength) {
                    update(value.copy(strength = it))
                }
            }
            BrushSmoothing.WEIGHTED -> WeightedSettings(value, update)
            BrushSmoothing.DYNAMIC -> {
                FilterSlider(Res.string.settings_smoothing_mass, options.mass) {
                    update(value.copy(options = value.options.copy(mass = it)))
                }
                FilterSlider(Res.string.settings_smoothing_drag, options.drag) {
                    update(value.copy(options = value.options.copy(drag = it)))
                }
                FilterHint(Res.string.settings_smoothing_dynamic_hint)
            }
            BrushSmoothing.STABILIZER -> {
                FilterSlider(
                    Res.string.settings_smoothing_samples, options.samples.toDouble(),
                    1f..StrokeFilters.MAX_SAMPLES.toFloat(), options.samples.toString(),
                ) { update(value.copy(options = value.options.copy(samples = it.roundToInt()))) }
                FilterSlider(Res.string.settings_smoothing_delay, options.delay, 0f..100f, px(options.delay)) {
                    update(value.copy(options = value.options.copy(delay = it.roundToInt().toDouble())))
                }
                FilterHint(Res.string.settings_smoothing_delay_hint)
                FilterSwitch(Res.string.settings_smoothing_finish, options.finishCurve) {
                    update(value.copy(options = value.options.copy(finishCurve = it)))
                }
                FilterSwitch(Res.string.settings_smoothing_sensors, options.stabilizeSensors) {
                    update(value.copy(options = value.options.copy(stabilizeSensors = it)))
                }
            }
            BrushSmoothing.PIXEL -> FilterHint(Res.string.settings_smoothing_pixel_hint)
        }
    }
}

@Composable
private fun WeightedSettings(value: BrushSmoothing, update: (BrushSmoothing) -> Unit) {
    val linked = value.linked
    val range = BrushSmoothing.MIN_DISTANCE.toFloat()..BrushSmoothing.MAX_DISTANCE.toFloat()
    var expanded by remember { mutableStateOf(false) }
    FilterSlider(
        if (linked) Res.string.settings_smoothing_distance else Res.string.settings_smoothing_distance_min,
        value.minDistance, range, px(value.minDistance),
    ) { update(value.copy(minDistance = it, maxDistance = if (linked) it else value.maxDistance)) }
    if (!linked) {
        FilterSlider(
            Res.string.settings_smoothing_distance_max, value.maxDistance,
            range, px(value.maxDistance),
        ) { update(value.copy(maxDistance = it)) }
    }
    RevoTextButton(onClick = { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = if (expanded) Res.drawable.ic_arrow_up else Res.drawable.ic_arrow_down
            Icon(painterResource(icon), null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(Res.string.settings_stroke_smoothing_advanced), fontSize = 12.sp)
        }
    }
    AnimatedVisibility(expanded, enter = RevoTheme.motion.expandEnter(), exit = RevoTheme.motion.collapseExit()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterSwitch(Res.string.settings_smoothing_lock_distance, linked) {
                update(value.copy(linked = it, maxDistance = if (it) value.minDistance else value.maxDistance))
            }
            if (!linked) {
                val speed = value.options.weightedSpeed
                val speedText = ((speed * 10).roundToInt() / 10.0).toString()
                FilterSlider(
                    Res.string.settings_smoothing_speed, speed, 0.1f..10f,
                    stringResource(Res.string.settings_smoothing_speed_value, speedText),
                ) {
                    update(value.copy(options = value.options.copy(weightedSpeed = (it * 10).roundToInt() / 10.0)))
                }
                FilterHint(Res.string.settings_smoothing_speed_hint)
            }
            FilterSwitch(Res.string.settings_smoothing_scalable, value.scalable) {
                update(value.copy(scalable = it))
            }
            FilterHint(Res.string.settings_smoothing_scalable_desc)
            FilterSwitch(Res.string.settings_smoothing_pressure, value.pressure) {
                update(value.copy(pressure = it))
            }
            FilterHint(Res.string.settings_smoothing_pressure_desc)
            FilterSlider(Res.string.settings_smoothing_tail_aggressiveness, value.tail) {
                update(value.copy(tail = it))
            }
            FilterHint(Res.string.settings_smoothing_tail_aggressiveness_desc)
        }
    }
}

private fun px(value: Double) = "${value.roundToInt()} px"

@Composable
private fun FilterSlider(
    label: StringResource,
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
            val scale = if (unit == "%") 100.0 else 1.0
            val lower = range.start.toString().toDouble() * scale
            val upper = range.endInclusive.toString().toDouble() * scale
            val text = ((value * scale * 100.0).roundToInt() / 100.0).toString().removeSuffix(".0")
            PaintNumberField(
                NumberInputSpec(text, lower..upper, 2, unit), Modifier.heightIn(min = 22.dp), display, 12.sp,
            ) { number ->
                if (number in lower..upper) onValue(number / scale)
            }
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
private fun FilterSwitch(label: StringResource, checked: Boolean, onChange: (Boolean) -> Unit) {
    StudioSwitchItem(stringResource(label), checked, labelFontSize = 12.sp, onCheckedChange = onChange)
}

@Composable
private fun FilterHint(label: StringResource) {
    Text(stringResource(label), color = RevoTheme.colors.subText, fontSize = 11.sp, lineHeight = 15.sp)
}
