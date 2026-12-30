// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Edit the local ABR response while keeping the diameter, opacity and flow loaded on selection. */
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

    StudioGroupCard(stringResource(Res.string.stamps_pressure_minimum)) {
        Text(stringResource(Res.string.stamps_pressure_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
        amount(Res.string.brush_param_size, preset.sizeMinimum) { value -> edit { it.copy(sizeMinimum = value) } }
        amount(Res.string.stamps_roundness, variation.roundnessMinimum) { value ->
            vary { it.copy(roundnessMinimum = value) }
        }
        amount(Res.string.brush_param_opacity, preset.opacityMinimum) { value ->
            edit { it.copy(opacityMinimum = value) }
        }
        amount(Res.string.brush_param_flow, preset.flowMinimum) { value -> edit { it.copy(flowMinimum = value) } }
    }
    StudioGroupCard(stringResource(Res.string.stamps_dab_variation)) {
        StudioSwitchItem(stringResource(Res.string.brush_studio_geo_auto_rotate), variation.followDirection) { value ->
            vary { it.copy(followDirection = value) }
        }
        StudioSwitchItem(stringResource(Res.string.brush_studio_tip_flip_x), variation.flipXJitter) { value ->
            vary { it.copy(flipXJitter = value) }
        }
        StudioSwitchItem(stringResource(Res.string.brush_studio_tip_flip_y), variation.flipYJitter) { value ->
            vary { it.copy(flipYJitter = value) }
        }
        amount(Res.string.brush_studio_jitter_size, variation.sizeJitter) { value ->
            vary { it.copy(sizeJitter = value) }
        }
        amount(Res.string.brush_studio_geo_angle_jitter, variation.angleJitter) { value ->
            vary { it.copy(angleJitter = value) }
        }
        amount(Res.string.stamps_roundness_jitter, variation.roundnessJitter) { value ->
            vary { it.copy(roundnessJitter = value) }
        }
        amount(Res.string.stamps_opacity_jitter, variation.opacityJitter) { value ->
            vary { it.copy(opacityJitter = value) }
        }
        amount(Res.string.stamps_flow_jitter, variation.flowJitter) { value -> vary { it.copy(flowJitter = value) } }
    }
}
