// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

/** Master, red, green and blue in 0..255 coordinates. Channel changes never modify the LUT. */
@Composable
fun PaintingLayerCurves(channels: List<List<Offset>>, update: (List<List<Offset>>) -> Unit) {
    var active by remember { mutableIntStateOf(0) }
    PaintingLayerCurves(channels, active, { active = it }, update)
}

/** A host can keep the channel selection when switching between compact and expanded controls. */
@Composable
fun PaintingLayerCurves(
    channels: List<List<Offset>>,
    activeChannel: Int,
    onChannelChange: (Int) -> Unit,
    update: (List<List<Offset>>) -> Unit,
) {
    val active = activeChannel.takeIf { it in 0..3 } ?: 0
    val curves = remember(channels) {
        List(4) { index ->
            channels.getOrNull(index)?.takeIf { points ->
                points.size >= 2 && points.indices.all { i ->
                    val p = points[i]
                    p.x in 0f..255f && p.y in 0f..255f && (i == 0 || points[i - 1].x <= p.x)
                }
            } ?: identityCurve
        }
    }
    val points = curves[active]
    var selected by remember(active) { mutableIntStateOf(-1) }
    val colors = RevoTheme.colors
    val tabShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val labels = listOf(
        stringResource(Res.string.tones_rgb), stringResource(Res.string.curves_ch_red),
        stringResource(Res.string.curves_ch_green), stringResource(Res.string.curves_ch_blue),
    )
    val inks = listOf(colors.accent, Color(0xFFFF5252), Color(0xFF4CAF50), Color(0xFF448AFF))
    fun replace(next: List<Offset>) {
        if (next != points) update(curves.toMutableList().apply { this[active] = next })
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            labels.forEachIndexed { channel, label ->
                val current = channel == active
                val ink = inks[channel]
                Box(
                    Modifier.weight(1f).clip(tabShape)
                        .background(if (current) ink.copy(alpha = .22f) else colors.panelHi)
                        .border(1.dp, if (current) ink else Color.Transparent, tabShape)
                        .selectable(
                            selected = current, interactionSource = null, indication = null, role = Role.Tab,
                            onClick = {
                                selected = -1
                                onChannelChange(channel)
                            },
                        ).padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, color = if (current) ink else colors.subText, fontSize = 11.sp,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        key(active) {
            val spline = remember(points) { SteffenSpline(points) }
            val references = curves.mapIndexedNotNull { channel, other ->
                if (channel == active) return@mapIndexedNotNull null
                val curve = remember(other) { SteffenSpline(other) }
                val tint = inks[channel].copy(alpha = if (channel == 0) .25f else .35f)
                RevoCurveReference(tint) { curve.evaluate(it * 255f) / 255f }
            }
            // Keep the normalized editor boundary separate from the original floating point LUT coordinates.
            RevoCurveEditor(
                points = remember(points) { points.map { it / 255f } },
                onPointsChange = { changed -> replace(changed.map { it * 255f }) },
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(colors.panelHi)
                    .semantics { contentDescription = labels[active] },
                style = RevoCurveStyle.Tone,
                color = inks[active],
                selectedIndex = selected,
                onSelectionChange = { selected = it },
                evaluate = { spline.evaluate(it * 255f) / 255f },
                references = references,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp, start = 2.dp, end = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val point = points.getOrNull(selected)
                if (point == null) {
                    Text(stringResource(Res.string.curves_hint), color = colors.subText, fontSize = 10.sp)
                } else {
                    Text(
                        stringResource(Res.string.curves_in_out, point.x.roundToInt(), point.y.roundToInt()),
                        Modifier.weight(1f, fill = false), color = colors.text, fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (selected in 1 until points.lastIndex) {
                        CurveAction(stringResource(Res.string.curves_delete_point), colors.error) {
                            if (selected in 1 until points.lastIndex) {
                                replace(points.filterIndexed { i, _ -> i != selected })
                            }
                            selected = -1
                        }
                    }
                }
            }
            CurveAction(stringResource(Res.string.curves_reset_channel), colors.accent) {
                selected = -1
                replace(identityCurve)
            }
        }
    }
}

@Composable
private fun CurveAction(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clickable(
            interactionSource = null, indication = null, role = Role.Button, onClick = onClick,
        ),
    )
}
