// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun BrushChoices(state: StudioState, showKrita: Boolean = true) {
    val colors = RevoTheme.colors
    StudioGroupCard(stringResource(Res.string.tip_choices)) {
        StudioStampButton(state)
        state.brushTips.forEach { brush ->
            if (!showKrita && brush == BrushTip.Krita) return@forEach
            val selected = state.brushEditorTool == StudioTool.Brush && state.stamps.selectedId == null &&
                state.activePreset == null && state.tip == brush
            Row(
                Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(if (selected) colors.accent.copy(.22f) else colors.panelHi)
                    .clickable {
                        state.chooseQuickBrush(brush)
                    }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(brush.title), color = if (selected) colors.accentHi else colors.text,
                    modifier = Modifier.weight(1f), fontSize = 13.sp,
                )
                Canvas(Modifier.weight(1f).height(30.dp)) {
                    val line = if (selected) colors.accentHi else colors.subText
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(8.dp.toPx(), size.height * .65f)
                        cubicTo(
                            size.width * .45f, -size.height * .25f, size.width * .55f,
                            size.height * 1.25f, size.width - 8.dp.toPx(), size.height * .35f,
                        )
                    }
                    when (brush) {
                        BrushTip.Soft -> for (i in 1..8) {
                            drawPath(path, line.copy(.13f), style = Stroke((i * 2).dp.toPx(), cap = StrokeCap.Round))
                        }
                        BrushTip.Pencil -> drawPath(path, line, style = Stroke(1.4.dp.toPx()))
                        BrushTip.Spray -> for (i in 1..65) {
                            val x = i / 66f
                            val y = .5f + kotlin.math.sin(x * 6.28f) * .16f + ((i * 137 % 29) - 14) * .016f
                            drawCircle(line.copy(.7f), 1.dp.toPx(), Offset(x * size.width, y * size.height))
                        }
                        BrushTip.Calligraphy -> drawPath(path, line, style = Stroke(7.dp.toPx()))
                        BrushTip.Pigment -> drawPath(
                            path, Brush.horizontalGradient(listOf(state.color, colors.accentHi)),
                            style = Stroke(9.dp.toPx(), cap = StrokeCap.Round),
                        )
                        BrushTip.Round, BrushTip.Krita -> drawPath(path, line, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
        }
    }
}

/** A picker can open a hex or channel dialog inside a tone editor. Dispose only this dialog's claim. */
@Composable
internal fun StudioInputDialogEffect(state: StudioState) {
    DisposableEffect(state) {
        state.inputDialogCount++
        onDispose { state.inputDialogCount-- }
    }
}

@Composable
internal fun NameDialog(
    state: StudioState,
    title: String,
    initial: String,
    dismiss: () -> Unit,
    valid: (String) -> Boolean,
    apply: (String) -> Unit,
) {
    StudioInputDialogEffect(state)
    var value by remember { mutableStateOf(initial) }
    RevoDialogSurface(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, color = RevoTheme.colors.text, fontWeight = FontWeight.Bold)
            RevoTextInput(value, { value = it }, title)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton({ apply(value.trim()) }, enabled = valid(value.trim())) {
                    Text(stringResource(Res.string.confirm))
                }
            }
        }
    }
}
