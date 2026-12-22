// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.PaintRevoTheme
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

@Composable
internal fun curveChannelColor(channel: Int): Color = when (channel) {
    1 -> Color(0xFFFF5252)
    2 -> Color(0xFF4CAF50)
    3 -> Color(0xFF448AFF)
    else -> RevoTheme.colors.accent
}

@Composable
internal fun RealCurvesGraph(
    channelPoints: SnapshotStateMap<Int, MutableList<Offset>>,
    activeChannel: Int,
    onChannelChange: (Int) -> Unit = {},
    onCurveChanged: () -> Unit
) = PaintRevoTheme {
    val points = remember(channelPoints, activeChannel) {
        channelPoints.getOrPut(activeChannel) {
            mutableStateListOf(Offset(0f, 0f), Offset(255f, 255f))
        }
    }
    var selectedIndex by remember(activeChannel) { mutableIntStateOf(-1) }
    val colors = RevoTheme.colors
    val tabShape = RoundedCornerShape(RevoTheme.corners.sm)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 顶部集成通道切换器
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "RGB" to 0,
                stringResource(R.string.curves_ch_red) to 1,
                stringResource(R.string.curves_ch_green) to 2,
                stringResource(R.string.curves_ch_blue) to 3,
            ).forEach { (name, ch) ->
                val isSel = (activeChannel == ch)
                val chCol = curveChannelColor(ch)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(tabShape)
                        .background(if (isSel) chCol.copy(alpha = 0.22f) else colors.panelHi)
                        .border(
                            1.dp,
                            if (isSel) chCol else Color.Transparent,
                            tabShape
                        )
                        .noRippleClickable {
                            selectedIndex = -1
                            onChannelChange(ch)
                        }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        name,
                        color = if (isSel) chCol else colors.subText,
                        fontSize = 11.sp,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }

        LayerCurveCanvas(
            channelPoints = channelPoints,
            activeChannel = activeChannel,
            points = points,
            selectedIndex = selectedIndex,
            onSelect = { selectedIndex = it },
            onCurveChanged = onCurveChanged,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(RevoTheme.corners.md))
                .background(colors.panelHi),
        )

        // 底部紧凑读数与快捷操作
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, start = 2.dp, end = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val selPt = if (selectedIndex in points.indices) points[selectedIndex] else null
            if (selPt != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(R.string.curves_in_out, selPt.x.roundToInt(), selPt.y.roundToInt()),
                        color = colors.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (selectedIndex > 0 && selectedIndex < points.size - 1) {
                        Text(
                            stringResource(R.string.curves_delete_point),
                            color = colors.error,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.noRippleClickable {
                                points.removeAt(selectedIndex)
                                selectedIndex = -1
                                onCurveChanged()
                            }
                        )
                    }
                }
            } else {
                Text(stringResource(R.string.curves_hint), color = colors.subText, fontSize = 10.sp)
            }

            Text(
                stringResource(R.string.curves_reset_channel),
                color = colors.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.noRippleClickable {
                    points.clear()
                    points.addAll(listOf(Offset(0f, 0f), Offset(255f, 255f)))
                    selectedIndex = -1
                    onCurveChanged()
                }
            )
        }
    }
}
