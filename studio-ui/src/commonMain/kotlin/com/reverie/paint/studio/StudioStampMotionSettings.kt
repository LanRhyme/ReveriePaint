// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** Selecting another input only changes the visible controls. Several inputs can affect one property. */
@Composable
internal fun StampMotionSettings(state: StudioState, stamp: StudioStamp, preset: StampPreset) {
    val active = preset.motion.firstOrNull { it.option.enabled }
    var expanded by remember(stamp.id) { mutableStateOf(active != null) }
    var sensor by remember(stamp.id) {
        mutableStateOf(active?.let { BrushSensor.fromIdOrNull(it.option.sensorId) } ?: BrushSensor.SPEED)
    }
    var choosing by remember(stamp.id) { mutableStateOf(false) }
    val title = stringResource(Res.string.stamps_motion_source)
    StudioGroupCard(
        stringResource(Res.string.stamps_motion),
        trailing = {
            RevoTextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) Res.string.layer_collapse else Res.string.stamps_motion_open))
            }
        },
    ) {
        if (!expanded) {
            Text(stringResource(Res.string.stamps_motion_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
            return@StudioGroupCard
        }
        StudioSelectorRow(title, stringResource(sensor.titleRes)) { choosing = true }
        val selected = sensor
        key(stamp.id, selected) {
            val choices = remember { listOf(selected) }
            for (channel in StampAxisChannel.entries) {
                if (!preset.usesAxis(channel)) continue
                val curve = remember(preset, channel) { preset.motionCurve(channel, selected) }
                fun edit(change: (StampMotionCurve) -> StampMotionCurve) {
                    if (sensor != selected || state.brushEditorTool != StudioTool.Brush || state.activePreset != null) {
                        return
                    }
                    state.stamps.editPreset(stamp.id) { current ->
                        current.withMotionCurve(change(current.motionCurve(channel, selected)))
                    }
                }

                PaintingDynamicCurveEditor(
                    config = curve.option,
                    onConfigChange = { option -> edit { it.copy(option = option) } },
                    title = stringResource(channel.label),
                    sensors = choices,
                    showStrength = channel == StampAxisChannel.Rotation,
                )
                if (curve.option.enabled && curve.hasSpan) {
                    key(channel) { MotionSpan(state, selected, curve) { value -> edit { it.copy(span = value) } } }
                    StudioSwitchItem(stringResource(Res.string.stamps_motion_repeat), curve.periodic) { on ->
                        edit { it.copy(periodic = on) }
                    }
                    StudioInnerDivider()
                }
            }
        }
    }
    if (choosing) {
        val options = StampMotionCurve.sensors.map { input ->
            val targets = preset.motion.filter { it.option.enabled && it.option.sensorId == input.id }
            val labels = targets.map { stringResource(it.channel.label) }
            StudioPickerOption(input.id, stringResource(input.titleRes), labels.joinToString(" · "))
        }
        StudioOptionPickerDialog(
            title = title, options = options, selectedId = sensor.id,
            onSelect = { id -> sensor = StampMotionCurve.sensors.first { it.id == id } },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun MotionSpan(
    state: StudioState, sensor: BrushSensor, curve: StampMotionCurve, change: (Int) -> Unit,
) {
    val title = stringResource(
        when (sensor) {
            BrushSensor.TIME -> Res.string.stamps_motion_duration
            BrushSensor.DISTANCE -> Res.string.stamps_motion_distance
            else -> Res.string.stamps_motion_dabs
        },
    )
    val suffix = when (sensor) {
        BrushSensor.TIME -> " ms"
        BrushSensor.DISTANCE -> " px"
        else -> ""
    }
    // Keep the slider useful for short fades. A typed or imported value can still use the full range.
    var upper by remember { mutableIntStateOf(maxOf(curve.span, if (sensor == BrushSensor.TIME) 5000 else 1000)) }
    var input by remember { mutableStateOf(false) }
    PaintingBrushParameter(
        title, curve.span.toDouble(), 1.0, maxOf(upper, curve.span).toDouble(), curve.span.toString() + suffix,
        onInput = { input = true }, onChange = { change(it.roundToInt()) },
    )
    if (input) {
        val limit = StampMotionCurve.MAX_SPAN
        NameDialog(
            state, "$title (1–$limit$suffix)", curve.span.toString(), { input = false },
            { it.toIntOrNull()?.let { value -> value in 1..limit } == true },
        ) {
            val span = it.toInt()
            upper = maxOf(upper, span)
            change(span)
            input = false
        }
    }
}
