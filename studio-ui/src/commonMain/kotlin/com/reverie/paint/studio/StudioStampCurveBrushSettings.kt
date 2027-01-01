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

internal fun StudioState.editStampCurveBrush(id: String, change: StampCurveBrush.() -> StampCurveBrush): Boolean {
    if (brushEditorTool != StudioTool.Brush || activePreset != null || stamps.current?.preset?.curveBrush == null) {
        return false
    }
    return stamps.editPreset(id) { it.copy(curveBrush = it.curveBrush?.change()) }
}

@Composable
internal fun StampCurveBrushSettings(state: StudioState, id: String, brush: StampCurveBrush) {
    fun edit(change: StampCurveBrush.() -> StampCurveBrush) {
        state.editStampCurveBrush(id, change)
    }

    val defaults = StampCurveBrush(widthScale = brush.widthScale, opacityScale = brush.opacityScale)
    val history = StampCurveBrush.HISTORY
    StudioGroupCard(
        stringResource(Res.string.brush_studio_engine_curve),
        trailing = {
            if (brush != defaults) {
                RevoTextButton({ edit { defaults } }) { Text(stringResource(Res.string.common_reset)) }
            }
        },
    ) {
        Text(stringResource(Res.string.stamps_curve_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
        BrushParameter(
            state, stringResource(Res.string.stamps_curve_history), brush.history.toFloat(),
            history.first.toFloat()..history.last.toFloat(), "",
        ) { edit { copy(history = it.roundToInt()) } }
        BrushParameter(
            state, stringResource(Res.string.stamps_curve_opacity), brush.curvesOpacity, 0f..1f, "%",
        ) { edit { copy(curvesOpacity = it) } }
        StudioSwitchItem(stringResource(Res.string.stamps_sketch_base), brush.makeConnection) {
            edit { copy(makeConnection = it) }
        }
        StudioSwitchItem(stringResource(Res.string.stamps_curve_smoothing), brush.smoothing) {
            edit { copy(smoothing = it) }
        }
    }
}
