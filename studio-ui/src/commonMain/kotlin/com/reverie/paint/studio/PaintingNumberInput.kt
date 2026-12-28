// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class NumberInputSpec(
    val text: String,
    val range: ClosedFloatingPointRange<Double>,
    val decimals: Int = 0,
    val unit: String = "",
    val brushPreview: Boolean = false,
)

@Composable
fun PaintingQuickSliderValue(
    input: QuickSliderInput,
    parameter: Double,
    onCommitValue: (Double) -> Unit,
) {
    val text = input.text(parameter)
    val unit = if (input.percent) "%" else stringResource(Res.string.create_pixel_unit)
    PaintNumberField(
        NumberInputSpec(text, input.range, input.decimals, unit, brushPreview = !input.percent),
        display = if (input.percent) "$text%" else text,
        filled = true,
    ) { input.toParameter(it)?.let(onCommitValue) }
}

@Composable
fun PaintNumberField(
    spec: NumberInputSpec,
    modifier: Modifier = Modifier,
    display: String = spec.text,
    fontSize: TextUnit = 13.sp,
    filled: Boolean = false,
    onConfirm: (Double) -> Unit,
) {
    val colors = RevoTheme.colors
    var open by remember { mutableStateOf(false) }
    if (open) DismissBeforeLeaving { open = false }
    val surface = if (filled) {
        Modifier.clip(RoundedCornerShape(RevoTheme.corners.md)).background(colors.panelHi)
    } else Modifier
    Box(
        modifier.then(surface)
            .clickable(role = Role.Button, onClickLabel = stringResource(Res.string.common_edit)) { open = true }
            .then(if (filled) Modifier.padding(horizontal = 8.dp, vertical = 5.dp) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(display, color = colors.accent, fontWeight = FontWeight.SemiBold, fontSize = fontSize, maxLines = 1)
        PaintNumberPad(spec, open, { open = false }) {
            open = false
            onConfirm(it)
        }
    }
}

// expanded 为 null 时在已有对话框内嵌键盘，布尔值控制锚点浮窗的开关。
@Composable
fun PaintNumberPad(
    spec: NumberInputSpec,
    expanded: Boolean?,
    dismiss: () -> Unit,
    commit: (Double) -> Unit,
) {
    val labels = RevoNumberInputLabels(
        backspace = stringResource(Res.string.number_backspace),
        clear = stringResource(Res.string.clear),
        cancel = stringResource(Res.string.cancel),
        confirm = stringResource(Res.string.confirm),
        moveLeft = stringResource(Res.string.number_cursor_left),
        moveRight = stringResource(Res.string.number_cursor_right),
    )
    val ink = RevoTheme.colors.text
    val preview: (@Composable (Double) -> Unit)? = if (!spec.brushPreview) null else { diameter ->
        Canvas(Modifier.size(28.dp)) {
            drawCircle(ink, radius = (diameter.toFloat() / 2f).coerceIn(0.5f, size.minDimension / 2f))
        }
    }
    if (expanded == null) {
        RevoNumberInput(
            spec.text, commit, dismiss, labels,
            range = spec.range, decimals = spec.decimals, unit = spec.unit, preview = preview,
        )
    } else {
        RevoNumberInputPopup(
            expanded, dismiss, spec.text, commit, labels,
            range = spec.range, decimals = spec.decimals, unit = spec.unit, preview = preview,
        )
    }
}
