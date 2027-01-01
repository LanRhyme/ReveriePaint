// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.StampTangent.Source
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

internal fun StudioState.editStampTangent(id: String, change: StampTangent.() -> StampTangent): Boolean {
    if (brushEditorTool != StudioTool.Brush || activePreset != null || stamps.current?.preset?.tangent == null) {
        return false
    }
    return stamps.editPreset(id) { preset -> preset.copy(tangent = preset.tangent?.change()) }
}

@Composable
internal fun StampTangentSettings(state: StudioState, id: String, normal: StampTangent) {
    fun edit(change: StampTangent.() -> StampTangent) {
        state.editStampTangent(id, change)
    }
    StudioGroupCard(
        stringResource(Res.string.brush_studio_engine_tangent),
        trailing = {
            if (normal != StampTangent()) {
                RevoTextButton({ edit { StampTangent() } }) { Text(stringResource(Res.string.common_reset)) }
            }
        },
    ) {
        val sources = Source.entries.map {
            stringResource(
                when (it) {
                    Source.Tilt -> Res.string.brush_sensor_tilt_direction
                    Source.Drawing -> Res.string.brush_sensor_drawingangle
                    Source.Rotation -> Res.string.stamps_normal_rotation
                    Source.Mix -> Res.string.stamps_normal_mix
                },
            )
        }
        NormalSelector(stringResource(Res.string.stamps_normal_source), sources, normal.source.ordinal) { index ->
            edit { copy(source = Source.entries[index]) }
        }
        if (normal.source == Source.Rotation) {
            Text(
                stringResource(Res.string.stamps_normal_rotation_hint),
                color = RevoTheme.colors.subText, fontSize = 12.sp,
            )
        }
        BrushParameter(state, stringResource(Res.string.stamps_normal_sensitivity), normal.sensitivity, 0f..1f, "%") {
            edit { copy(sensitivity = it) }
        }
        if (normal.source == Source.Mix) {
            BrushParameter(state, stringResource(Res.string.stamps_normal_weight), normal.mix, 0f..1f, "%") {
                edit { copy(mix = it) }
            }
        }
        StudioInnerDivider()
        val axes = remember { listOf("+X", "−X", "+Y", "−Y", "+Z", "−Z") }
        NormalSelector(stringResource(Res.string.curves_ch_red), axes, normal.red) { edit { copy(red = it) } }
        NormalSelector(stringResource(Res.string.curves_ch_green), axes, normal.green) { edit { copy(green = it) } }
        NormalSelector(stringResource(Res.string.curves_ch_blue), axes, normal.blue) { edit { copy(blue = it) } }
    }
}

@Composable
private fun NormalSelector(label: String, options: List<String>, selected: Int, change: (Int) -> Unit) {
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
