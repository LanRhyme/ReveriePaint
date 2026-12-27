// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

private val pressureCurves = listOf(
    Res.string.brush_studio_press_linear, Res.string.brush_studio_press_soft,
    Res.string.brush_studio_press_hard, Res.string.brush_studio_press_scurve,
)

@Composable
fun PaintingBrushPressure(
    enabled: BrushValue<Boolean>,
    curve: BrushValue<Int>,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
) {
    val colors = RevoTheme.colors
    StudioGroupCard(stringResource(Res.string.brush_studio_pressure_calibration)) {
        StudioSwitchItem(
            stringResource(Res.string.brush_studio_press_enable), enabled.value, textMain,
            onCheckedChange = enabled.change,
        )
        Text(
            stringResource(Res.string.brush_studio_pressure_calibration_desc),
            color = textSub, fontSize = 11.sp, lineHeight = 14.sp,
        )
        if (enabled.value) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in 0..1) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (column in 0..1) {
                            val index = row * 2 + column
                            val selected = curve.value == index
                            val interaction = remember { MutableInteractionSource() }
                            Box(
                                Modifier.weight(1f)
                                    .pressScale(interaction)
                                    .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                    .background(if (selected) colors.accent.copy(alpha = .16f) else colors.panelHi)
                                    .selectable(
                                        selected, interactionSource = interaction, indication = null,
                                        role = Role.RadioButton,
                                    ) { curve.change(index) }
                                    .padding(vertical = 9.dp, horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(pressureCurves[index]),
                                    color = if (selected) colors.accent else textSub,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
