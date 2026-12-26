/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.QuickSliderInput
import top.reverienook.revo.ui.RevoTheme

internal data class NumberInputSpec(
    val text: String,
    val range: ClosedFloatingPointRange<Double>,
    val decimals: Int = 0,
    val unit: String = "",
    val brushPreview: Boolean = false,
)

// null 表示在已有对话框内嵌键盘，布尔值控制锚点浮窗的开关。
internal typealias PaintNumberPad = @Composable (
    spec: NumberInputSpec,
    expanded: Boolean?,
    dismiss: () -> Unit,
    commit: (Double) -> Unit,
) -> Unit

@Composable
internal fun PaintNumberField(
    spec: NumberInputSpec,
    modifier: Modifier = Modifier,
    display: String = spec.text,
    fontSize: TextUnit = 13.sp,
    filled: Boolean = false,
    onConfirm: (Double) -> Unit,
) {
    val pad = checkNotNull(paintNumberPad)
    val colors = RevoTheme.colors
    var open by remember { mutableStateOf(false) }
    val surface = if (filled) {
        Modifier.clip(RoundedCornerShape(RevoTheme.corners.md)).background(colors.panelHi)
    } else Modifier
    Box(
        modifier.then(surface)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.common_edit)) { open = true }
            .then(if (filled) Modifier.padding(horizontal = 8.dp, vertical = 5.dp) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(display, color = colors.accent, fontWeight = FontWeight.SemiBold, fontSize = fontSize, maxLines = 1)
        pad(spec, open, { open = false }) {
            open = false
            onConfirm(it)
        }
    }
}

@Composable
internal fun PaintNumberDialog(
    title: String,
    spec: NumberInputSpec,
    onDismiss: () -> Unit,
    hint: String? = null,
    onConfirm: (Double) -> Unit,
) {
    val pad = checkNotNull(paintNumberPad)
    PaintInputDialog(onDismiss, maxWidth = 240.dp, scrollable = true) {
        Text(title, color = RevoTheme.colors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        if (hint != null) Text(hint, color = RevoTheme.colors.subText, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        pad(spec, null, onDismiss, onConfirm)
    }
}

@Composable
internal fun QuickSliderValue(
    input: QuickSliderInput,
    value: Double,
    valueText: String,
    onCommit: (Double) -> Unit,
) {
    if (paintNumberPad == null) {
        Text(
            valueText,
            Modifier.clip(RoundedCornerShape(RevoTheme.corners.md))
                .background(RevoTheme.colors.panelHi).padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = RevoTheme.colors.text,
        )
        return
    }
    val text = input.text(value)
    val unit = if (input.percent) "%" else stringResource(R.string.create_pixel_unit)
    PaintNumberField(
        NumberInputSpec(text, input.range, input.decimals, unit, brushPreview = !input.percent),
        display = if (input.percent) "$text%" else text,
        filled = true,
    ) { input.toParameter(it)?.let(onCommit) }
}

/** A slider's existing readout remains a plain label on RevoUI 0.1.0. */
@Composable
internal fun SliderReadout(
    display: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    decimals: Int = 2,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 12.sp,
    enabled: Boolean = true,
    onConfirm: (Float) -> Unit,
) {
    if (paintNumberPad == null || !enabled) {
        Text(display, modifier, color = RevoTheme.colors.subText, fontSize = fontSize, maxLines = 1)
        return
    }
    val input = remember(range, unit, decimals) {
        QuickSliderInput.slider(range.start, range.endInclusive, unit, decimals)
    }
    PaintNumberField(
        NumberInputSpec(input.text(value.toDouble()), input.range, decimals, unit),
        modifier.heightIn(min = 22.dp), display, fontSize,
    ) { number ->
        input.toParameter(number)?.let { onConfirm(it.toFloat().coerceIn(range)) }
    }
}
