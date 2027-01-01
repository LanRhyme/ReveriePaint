// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun StampChoice(label: String, options: List<String>, selected: Int, change: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    StudioSelectorRow(label, options[selected]) { choosing = true }
    if (choosing) {
        StudioOptionPickerDialog(
            title = label,
            options = options.mapIndexed { index, name -> StudioPickerOption(index.toString(), name) },
            selectedId = selected.toString(),
            onSelect = { change(it.toInt()) },
            onDismiss = { choosing = false },
        )
    }
}

internal fun StudioState.changeStampComposite(id: String, operation: String) {
    val mode = LayerMode.fromId(operation) ?: return
    if (brushEditorTool != StudioTool.Brush || mode == LayerMode.Erase || mode !in layerBlendModes) return
    stamps.editPreset(id) { it.copy(composite = mode) }
}

internal fun StudioState.changeStampEraser(id: String, enabled: Boolean) {
    if (brushEditorTool != StudioTool.Brush) return
    if (stamps.editPreset(id) { it.copy(eraser = enabled) }) brushEraseOverride = null
}

@Composable
internal fun StampBlendSettings(state: StudioState, stamp: StudioStamp) {
    val preset = stamp.preset ?: return
    val modes = state.layerBlendModes
    val ids = remember(modes) { modes.mapTo(mutableSetOf()) { it.id } - LayerMode.Erase.id }
    PaintingBrushBlendSettings(
        composite = preset.composite.id,
        eraser = preset.eraser,
        eraserTool = false,
        changeComposite = { state.changeStampComposite(stamp.id, it) },
        changeEraser = { state.changeStampEraser(stamp.id, it) },
        availableIds = ids,
    )
}

/** Edit the local brush response while keeping the diameter, opacity and flow loaded on selection. */
@Composable
internal fun StampDynamics(state: StudioState, stamp: StudioStamp) {
    val preset = stamp.preset ?: return
    val variation = preset.variation

    fun edit(change: (StampPreset) -> StampPreset) {
        state.stamps.editPreset(stamp.id, change)
    }

    fun vary(change: (StampVariation) -> StampVariation) {
        edit { it.copy(variation = change(it.variation)) }
    }

    @Composable
    fun amount(label: StringResource, current: Float, change: (Float) -> Unit) {
        BrushParameter(state, stringResource(label), current, 0f..1f, "%", change = change)
    }

    val input = preset.input
    PaintingBrushPressure(
        BrushValue(input.pressureEnabled) { enabled ->
            state.editStampInput(stamp.id) { it.copy(pressureEnabled = enabled) }
        },
        BrushValue(input.pressureCurve) { curve ->
            state.editStampInput(stamp.id) { it.copy(pressureCurve = curve) }
        },
    )
    if (input.pressureEnabled) StampPressureSettings(state, stamp, preset)
    StampTiltSettings(state, stamp, preset)
    StampMotionSettings(state, stamp, preset)
    StudioGroupCard(stringResource(Res.string.stamps_dab_variation)) {
        if (preset.curveBrush == null) {
            StudioSwitchItem(
                stringResource(Res.string.brush_studio_geo_auto_rotate), variation.followDirection,
            ) { value ->
                vary { it.copy(followDirection = value) }
            }
            StudioSwitchItem(stringResource(Res.string.brush_studio_tip_flip_x), variation.flipXJitter) { value ->
                vary { it.copy(flipXJitter = value) }
            }
            StudioSwitchItem(stringResource(Res.string.brush_studio_tip_flip_y), variation.flipYJitter) { value ->
                vary { it.copy(flipYJitter = value) }
            }
            amount(Res.string.brush_studio_geo_angle_jitter, variation.angleJitter) { value ->
                vary { it.copy(angleJitter = value) }
            }
            amount(Res.string.stamps_roundness_jitter, variation.roundnessJitter) { value ->
                vary { it.copy(roundnessJitter = value) }
            }
        }
        amount(Res.string.brush_studio_jitter_size, variation.sizeJitter) { value ->
            vary { it.copy(sizeJitter = value) }
        }
        amount(Res.string.stamps_opacity_jitter, variation.opacityJitter) { value ->
            vary { it.copy(opacityJitter = value) }
        }
        amount(Res.string.stamps_flow_jitter, variation.flowJitter) { value -> vary { it.copy(flowJitter = value) } }
    }
}

internal val StampAxisChannel.label get() = when (this) {
    StampAxisChannel.Size -> Res.string.brush_param_size
    StampAxisChannel.Opacity -> Res.string.brush_param_opacity
    StampAxisChannel.Flow -> Res.string.brush_param_flow
    StampAxisChannel.Ratio -> Res.string.stamps_roundness
    StampAxisChannel.Rotation -> Res.string.brush_param_rotation
}

@Composable
private fun StampTiltSettings(state: StudioState, stamp: StudioStamp, preset: StampPreset) {
    var expanded by remember(stamp.id) { mutableStateOf(preset.tilt.values.any { it.enabled }) }
    StudioGroupCard(
        stringResource(Res.string.stamps_pen_tilt),
        trailing = {
            RevoTextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) Res.string.layer_collapse else Res.string.layer_expand))
            }
        },
    ) {
        if (!expanded) return@StudioGroupCard
        Text(stringResource(Res.string.stamps_pen_tilt_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
        for (channel in StampAxisChannel.entries) {
            if (!preset.usesAxis(channel)) continue
            PaintingDynamicCurveEditor(
                config = preset.tiltOption(channel),
                onConfigChange = { option ->
                    state.stamps.editPreset(stamp.id) { it.withTiltCurve(channel, option) }
                },
                title = stringResource(channel.label),
                sensors = channel.tiltSensors,
                showStrength = channel == StampAxisChannel.Rotation,
            )
        }
    }
}

@Composable
private fun StampPressureSettings(state: StudioState, stamp: StudioStamp, preset: StampPreset) {
    var curves by remember(stamp.id) { mutableStateOf(false) }
    val sensors = remember { listOf(BrushSensor.PRESSURE) }

    @Composable
    fun channel(key: StampChannel, label: StringResource) {
        val title = stringResource(label)
        if (curves) {
            PaintingDynamicCurveEditor(
                config = preset.pressureOption(key),
                onConfigChange = { option ->
                    state.stamps.editPreset(stamp.id) { it.withPressureCurve(key, option) }
                },
                title = title,
                sensors = sensors,
                showStrength = false,
            )
        } else {
            BrushParameter(state, title, preset.pressureMinimum(key), 0f..1f, "%") { value ->
                state.stamps.editPreset(stamp.id) { it.withPressureMinimum(key, value) }
            }
        }
    }

    StudioGroupCard(
        stringResource(if (curves) Res.string.brush_sensor_pressure else Res.string.stamps_pressure_minimum),
        trailing = {
            RevoTextButton(onClick = { curves = !curves }) {
                Text(stringResource(if (curves) Res.string.stamps_show_sliders else Res.string.stamps_show_curves))
            }
        },
    ) {
        if (!curves) {
            Text(stringResource(Res.string.stamps_pressure_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
        }
        channel(StampChannel.Size, Res.string.brush_param_size)
        if (preset.curveBrush == null) channel(StampChannel.Ratio, Res.string.stamps_roundness)
        channel(StampChannel.Opacity, Res.string.brush_param_opacity)
        channel(StampChannel.Flow, Res.string.brush_param_flow)
        if (preset.curveBrush != null) {
            channel(StampChannel.LineWidth, Res.string.stamps_sketch_width)
            channel(StampChannel.CurvesOpacity, Res.string.stamps_curve_opacity)
        } else if (preset.sketch != null) {
            channel(StampChannel.LineWidth, Res.string.stamps_sketch_width)
            channel(StampChannel.Density, Res.string.stamps_sketch_probability)
            channel(StampChannel.OffsetScale, Res.string.stamps_sketch_offset)
        } else if (preset.hatching != null) {
            channel(StampChannel.Thickness, Res.string.stamps_hatch_thickness)
            channel(StampChannel.Separation, Res.string.stamps_hatch_pitch)
            channel(StampChannel.HatchAngle, Res.string.stamps_hatch_angle)
            if (preset.hatching.style != HatchStyle.Parallel) {
                channel(StampChannel.Crosshatching, Res.string.stamps_hatch_cross)
            }
        } else if (curves) channel(StampChannel.Scatter, Res.string.brush_param_scatter)
    }
}

/** A pending number editor must still target the same brush, even if an eraser shortcut kept its tip selected. */
internal fun StudioState.editStampColor(id: String, change: StampColor.() -> StampColor): Boolean {
    val current = stamps.current?.preset ?: return false
    if (brushEditorTool != StudioTool.Brush || activePreset != null ||
        current.tangent != null || current.sketch != null || current.hatching != null || current.curveBrush != null
    ) {
        return false
    }
    return stamps.editPreset(id) { preset ->
        val variation = preset.variation
        preset.copy(variation = variation.copy(color = variation.color.change()))
    }
}

@Composable
internal fun StampColorDynamics(state: StudioState, stamp: StudioStamp) {
    val preset = stamp.preset ?: return
    if (preset.hatching != null) {
        StampHatchColor(state, stamp.id, preset.hatching)
        return
    }
    if (preset.sketch != null) {
        StampSketchSettings(state, stamp, StudioTab.COLOR)
        return
    }
    if (preset.tangent != null) {
        StampTangentSettings(state, stamp.id, preset.tangent)
        return
    }
    val color = preset.variation.color
    if (preset.smudge != null) StampSmudgeSettings(state, stamp.id, preset)
    fun edit(change: StampColor.() -> StampColor) {
        state.editStampColor(stamp.id, change)
    }
    fun number(value: Float, change: StampColor.(Float) -> StampColor) =
        BrushValue(value.toDouble()) { edit { change(it.toFloat()) } }

    val slider = state.surfaceSlider()
    PaintingColorDynamics(
        supported = { it == "h" || it == "s" || it == "v" },
        header = {
            PaintingBrushColorMix(
                state.color, state.secondaryColor,
                number(color.secondaryMix) { copy(secondaryMix = it) },
                BrushValue(color.pressureMix) { edit { copy(pressureMix = it) } },
                slider,
            )
            val hint = if (color.pressureMix) Res.string.stamp_mix_pressure_hint else Res.string.stamp_mix_random_hint
            Text(stringResource(hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
            StudioInnerDivider()
        },
    ) { key, _ ->
        val value = when (key) {
            "h" -> number(color.hueJitter) { copy(hueJitter = it) }
            "s" -> number(color.satJitter) { copy(satJitter = it) }
            "v" -> number(color.valJitter) { copy(valJitter = it) }
            else -> return@PaintingColorDynamics
        }
        PaintingBrushColorStrength(key, value, slider)
    }
    if (color != StampColor.None) {
        RevoTextButton({ edit { StampColor.None } }, Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.common_reset))
        }
    }
}
