// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.PressureCurveMath
import top.reverienook.revo.ui.RevoTheme

/** Store immutable point lists so changes never alter a stroke already in progress. */
class PressureCurveSettings {
    var preset by mutableIntStateOf(0)
        private set
    var points by mutableStateOf(PressureCurveMath.preset(0) { x, y -> Offset(x, y) })
        private set
    val mapping: List<Offset>? get() = points.takeIf { preset != 0 }

    fun select(index: Int) {
        if (index !in 0..PressureCurveMath.CUSTOM) return
        preset = index
        if (index != PressureCurveMath.CUSTOM) points = PressureCurveMath.preset(index) { x, y -> Offset(x, y) }
    }

    fun edit(next: List<Offset>) {
        if (next.size !in 2..6 || next.first().x != 0f || next.last().x != 1f) return
        if (next.any { it.x !in 0f..1f || it.y !in 0f..1f }) return
        if ((1 until next.size).any { next[it].x <= next[it - 1].x }) return
        points = next.toList()
        preset = PressureCurveMath.CUSTOM
    }

    fun encode(): String {
        if (preset != PressureCurveMath.CUSTOM) return preset.toString()
        return points.joinToString(";") { "${it.x},${it.y}" }
    }

    fun restore(encoded: String?) {
        select(0)
        if (encoded == null || encoded.length > 256) return
        encoded.toIntOrNull()?.let {
            if (it in 0 until PressureCurveMath.CUSTOM) select(it)
            return
        }
        edit(encoded.split(';').map {
            val pair = it.split(',')
            if (pair.size != 2) return
            Offset(pair[0].toFloatOrNull() ?: return, pair[1].toFloatOrNull() ?: return)
        })
    }
}

@Composable
fun GlobalPressureCurveSettings(
    points: List<Offset>,
    presetIndex: Int,
    onSelectPreset: (Int) -> Unit,
    onPointsChanged: (List<Offset>) -> Unit,
    gridColor: Color = RevoTheme.colors.hairline,
    test: PressureTestSettings? = null,
    onEditorVisibilityChange: (Boolean) -> Unit = {},
) {
    var showHelp by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    fun toggleEditor(visible: Boolean) {
        showEditor = visible
        onEditorVisibilityChange(visible)
    }
    CompactPressureCurveCard(
        points, presetIndex, onSelectPreset,
        onOpenEditDialog = { toggleEditor(true) },
        onOpenHelpDialog = { showHelp = true },
        gridColor = gridColor,
    )
    if (showHelp) PressureCurveHelpDialog { showHelp = false }
    if (showEditor) {
        PressureCurveDetailDialog(
            points = points, presetIndex = presetIndex, onPointsChanged = onPointsChanged,
            onSelectPreset = onSelectPreset, onDismiss = { toggleEditor(false) }, gridColor = gridColor,
            test = test,
        )
    }
}
