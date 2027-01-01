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

internal fun StudioState.editStampSketch(id: String, change: StampSketch.() -> StampSketch): Boolean {
    if (brushEditorTool != StudioTool.Brush || activePreset != null || stamps.current?.preset?.sketch == null) {
        return false
    }
    return stamps.editPreset(id) { preset -> preset.copy(sketch = preset.sketch?.change()) }
}

// Use the current values at click time. A pending numeric editor can change another section
// between composition and reset. Preserve the other sections and sensor strengths from the KPP.
internal fun StampSketch.resetSection(tab: StudioTab): StampSketch {
    val base = StampSketch()
    return when (tab) {
        StudioTab.TIP -> copy(
            lineWidth = base.lineWidth, probability = base.probability, offset = base.offset,
            simpleMode = base.simpleMode, antiAliasing = base.antiAliasing,
        )
        StudioTab.STROKE -> copy(
            makeConnection = base.makeConnection, magnetify = base.magnetify, distanceDensity = base.distanceDensity,
        )
        StudioTab.COLOR -> copy(
            randomRGB = base.randomRGB, randomOpacity = base.randomOpacity, distanceOpacity = base.distanceOpacity,
        )
        else -> this
    }
}

@Composable
internal fun StampSketchSettings(state: StudioState, stamp: StudioStamp, tab: StudioTab) {
    val sketch = stamp.preset?.sketch ?: return
    fun edit(change: StampSketch.() -> StampSketch) {
        state.editStampSketch(stamp.id, change)
    }
    StudioGroupCard(
        stringResource(Res.string.brush_studio_engine_sketch),
        trailing = {
            if (sketch != sketch.resetSection(tab)) {
                RevoTextButton({ edit { resetSection(tab) } }) {
                    Text(stringResource(Res.string.common_reset))
                }
            }
        },
    ) {
        when (tab) {
            StudioTab.TIP -> {
                Text(
                    stringResource(Res.string.stamps_sketch_hint),
                    color = RevoTheme.colors.subText, fontSize = 12.sp,
                )
                BrushParameter(
                    state, stringResource(Res.string.stamps_sketch_width), sketch.lineWidth.toFloat(), 1f..100f, " px",
                ) { edit { copy(lineWidth = it.roundToInt()) } }
                BrushParameter(
                    state, stringResource(Res.string.stamps_sketch_probability), sketch.probability, 0f..1f, "%",
                ) { edit { copy(probability = it) } }
                BrushParameter(state, stringResource(Res.string.stamps_sketch_offset), sketch.offset, 0f..2f, "%") {
                    edit { copy(offset = it) }
                }
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_circle), sketch.simpleMode) {
                    edit { copy(simpleMode = it) }
                }
                if (!sketch.simpleMode) {
                    BrushParameter(
                        state, stringResource(Res.string.tip_angle_editor), stamp.angle, StudioStamps.ANGLE, "°",
                    ) {
                        if (state.brushEditorTool == StudioTool.Brush && state.activePreset == null &&
                            state.stamps.selectedId == stamp.id
                        ) state.stamps.setAngle(it)
                    }
                }
                StudioSwitchItem(stringResource(Res.string.brush_studio_tip_antialias_enable), sketch.antiAliasing) {
                    edit { copy(antiAliasing = it) }
                }
            }
            StudioTab.STROKE -> {
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_base), sketch.makeConnection) {
                    edit { copy(makeConnection = it) }
                }
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_magnet), sketch.magnetify) {
                    edit { copy(magnetify = it) }
                }
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_distance_density), sketch.distanceDensity) {
                    edit { copy(distanceDensity = it) }
                }
            }
            StudioTab.COLOR -> {
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_random_color), sketch.randomRGB) {
                    edit { copy(randomRGB = it) }
                }
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_random_opacity), sketch.randomOpacity) {
                    edit { copy(randomOpacity = it) }
                }
                StudioSwitchItem(stringResource(Res.string.stamps_sketch_distance_opacity), sketch.distanceOpacity) {
                    edit { copy(distanceOpacity = it) }
                }
            }
            else -> Unit
        }
    }
}
