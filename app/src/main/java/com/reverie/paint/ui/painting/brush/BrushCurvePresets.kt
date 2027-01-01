// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.CurvePreset
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoSelectionTrack
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/** 高亮由实际控制点决定。拖为自定义曲线后不会继续标记上一个预设。 */
@Composable
internal fun BrushCurvePresets(
    points: List<CurvePoint>,
    textMain: Color,
    textSub: Color,
    onChange: (List<CurvePoint>) -> Unit,
) {
    val presets = remember { CurvePreset.entries.associateWith { it.createPoints() } }
    val selected = presets.entries.firstOrNull { it.value == points }?.key
    val colors = RevoTheme.colors
    val chip = PaintCornerShape(RevoTheme.corners.sm)
    val gap = Arrangement.spacedBy(6.dp)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoSelectionTrack(
            selectedKey = selected,
            color = colors.accent.copy(alpha = .18f),
            itemColor = colors.panelHi.copy(alpha = .8f),
            cornerRadius = RevoTheme.corners.sm,
            durationMillis = 220,
        ) {
            Row(Modifier.selectableGroup(), horizontalArrangement = gap) {
                for ((preset, template) in presets) {
                    val source = remember(preset) { MutableInteractionSource() }
                    val active = preset == selected
                    val ink by animateColorAsState(
                        if (active) colors.accent else textMain, RevoTheme.motion.effects(), label = "curvePreset",
                    )
                    Text(
                        stringResource(preset.titleRes), color = ink, fontSize = 11.sp,
                        modifier = Modifier.selectionTarget(preset).pressScale(source).clip(chip)
                            .selectable(active, source, indication = null) { onChange(template) }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        }
        for (horizontal in listOf(true, false)) {
            val source = remember(horizontal) { MutableInteractionSource() }
            val title = if (horizontal) R.string.brush_dynamics_invert_h else R.string.brush_dynamics_invert_v
            Text(
                stringResource(title), color = textSub, fontSize = 11.sp,
                modifier = Modifier.pressScale(source).clip(chip).background(colors.panelHi.copy(alpha = .8f))
                    .clickable(source, indication = null) {
                        val next = if (horizontal) {
                            points.map { CurvePoint.of(1f - it.x, it.y) }.sortedBy { it.x }
                        } else {
                            points.map { CurvePoint.of(it.x, 1f - it.y) }
                        }
                        onChange(next)
                    }.padding(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }
}
