// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.studio.SteffenSpline
import top.reverienook.revo.ui.RevoCurveEditor
import top.reverienook.revo.ui.RevoCurveReference
import top.reverienook.revo.ui.RevoCurveStyle

/** 在边界转换坐标，预览和 LUT 继续使用应用内的 0..255 浮点坐标及 Steffen 插值。 */
@Composable
internal fun LayerCurveCanvas(
    channelPoints: SnapshotStateMap<Int, MutableList<Offset>>,
    activeChannel: Int,
    points: MutableList<Offset>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onCurveChanged: () -> Unit,
    modifier: Modifier,
) = key(activeChannel) {
    val active = remember(points.toList()) { SteffenSpline(points) }
    val references = (0..3).mapNotNull { channel ->
        if (channel == activeChannel) return@mapNotNull null
        val other = channelPoints[channel] ?: return@mapNotNull null
        val color = curveChannelColor(channel).copy(alpha = if (channel == 0) 0.25f else 0.35f)
        val curve = remember(other.toList()) { SteffenSpline(other) }
        RevoCurveReference(color) { x -> curve.evaluate(x * 255f) / 255f }
    }
    RevoCurveEditor(
        points = points.map { it / 255f },
        onPointsChange = { updated ->
            val next = updated.map { it * 255f }
            Snapshot.withMutableSnapshot {
                points.clear()
                points.addAll(next)
            }
            onCurveChanged()
        },
        modifier = modifier,
        style = RevoCurveStyle.Tone,
        color = curveChannelColor(activeChannel),
        selectedIndex = selectedIndex,
        onSelectionChange = onSelect,
        evaluate = { x -> active.evaluate(x * 255f) / 255f },
        references = references,
    )
}
