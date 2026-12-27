// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.studio.PaintingLayerCurves
import com.reverie.paint.ui.theme.PaintRevoTheme

/** Keep Android's observable lists and publish one complete update before generating the preview LUT. */
@Composable
internal fun RealCurvesGraph(
    channelPoints: SnapshotStateMap<Int, MutableList<Offset>>,
    activeChannel: Int,
    onChannelChange: (Int) -> Unit = {},
    onCurveChanged: () -> Unit,
) = PaintRevoTheme {
    val channels = List(4) { channelPoints[it]?.toList().orEmpty() }
    PaintingLayerCurves(channels, activeChannel, onChannelChange) { next ->
        Snapshot.withMutableSnapshot {
            next.forEachIndexed { index, points ->
                if (channels[index] != points) {
                    channelPoints.getOrPut(index) { mutableStateListOf() }.apply {
                        clear()
                        addAll(points)
                    }
                }
            }
        }
        onCurveChanged()
    }
}
