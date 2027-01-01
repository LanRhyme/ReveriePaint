// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

internal fun StudioState.editStampHatching(id: String, change: StampHatching.() -> StampHatching): Boolean {
    if (brushEditorTool != StudioTool.Brush || activePreset != null || stamps.current?.preset?.hatching == null) {
        return false
    }
    return stamps.editPreset(id) { preset -> preset.copy(hatching = preset.hatching?.change()) }
}

// Restore stroke controls only. Imported strengths, pressure curves and the color tab are independent.
internal fun StampHatching.resetPattern() = StampHatching(
    background = background, angleScale = angleScale, thicknessScale = thicknessScale,
    crossScale = crossScale, separationScale = separationScale,
)

private val HatchStyle.title get() = when (this) {
    HatchStyle.Parallel -> Res.string.stamps_hatch_parallel
    HatchStyle.Perpendicular -> Res.string.stamps_hatch_perpendicular
    HatchStyle.MinusFirst -> Res.string.stamps_hatch_minus
    HatchStyle.PlusFirst -> Res.string.stamps_hatch_plus
    HatchStyle.Moire -> Res.string.stamps_hatch_moire
}

@Composable
internal fun StampHatchSettings(state: StudioState, id: String, hatch: StampHatching) {
    fun edit(change: StampHatching.() -> StampHatching) {
        state.editStampHatching(id, change)
    }
    StudioGroupCard(
        stringResource(Res.string.brush_studio_engine_hatching),
        trailing = {
            if (hatch != hatch.resetPattern()) {
                RevoTextButton({ edit { resetPattern() } }) { Text(stringResource(Res.string.common_reset)) }
            }
        },
    ) {
        Text(stringResource(Res.string.stamps_hatch_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
        StampChoice(
            stringResource(Res.string.stamps_hatch_style),
            HatchStyle.entries.map { stringResource(it.title) }, hatch.style.ordinal,
        ) { edit { copy(style = HatchStyle.entries[it]) } }
        BrushParameter(state, stringResource(Res.string.stamps_hatch_angle), hatch.angle, StampHatching.ANGLES, "°") {
            edit { copy(angle = it) }
        }
        BrushParameter(
            state, stringResource(Res.string.stamps_hatch_pitch), hatch.separation, StampHatching.PIXELS, " px",
            decimal = true,
        ) { edit { copy(separation = it) } }
        BrushParameter(
            state, stringResource(Res.string.stamps_hatch_thickness), hatch.thickness, StampHatching.PIXELS, " px",
            decimal = true,
        ) { edit { copy(thickness = it) } }
        if (hatch.style != HatchStyle.Parallel) {
            StudioSwitchItem(stringResource(Res.string.stamps_hatch_random), hatch.randomCross) { random ->
                edit { copy(randomCross = random) }
            }
        }
        StudioSwitchItem(stringResource(Res.string.brush_studio_tip_antialias_enable), hatch.antialias) {
            edit { copy(antialias = it) }
        }
        StudioSwitchItem(stringResource(Res.string.stamps_hatch_subpixel), hatch.subpixel) {
            edit { copy(subpixel = it) }
        }
        StudioInnerDivider()
        BrushParameter(
            state, stringResource(Res.string.stamps_hatch_origin_x), hatch.originX, StampHatching.ORIGINS, " px",
        ) { edit { copy(originX = it.roundToInt().toFloat()) } }
        BrushParameter(
            state, stringResource(Res.string.stamps_hatch_origin_y), hatch.originY, StampHatching.ORIGINS, " px",
        ) { edit { copy(originY = it.roundToInt().toFloat()) } }
        BrushParameter(
            state, stringResource(Res.string.stamps_hatch_intervals), hatch.intervals.toFloat(), 2f..7f, "",
        ) { edit { copy(intervals = it.roundToInt()) } }
    }
}

@Composable
internal fun StampHatchColor(state: StudioState, id: String, hatch: StampHatching) {
    StudioGroupCard(stringResource(Res.string.brush_studio_engine_hatching)) {
        StudioSwitchItem(stringResource(Res.string.stamps_hatch_background), hatch.background) {
            state.editStampHatching(id) { copy(background = it) }
        }
    }
}
