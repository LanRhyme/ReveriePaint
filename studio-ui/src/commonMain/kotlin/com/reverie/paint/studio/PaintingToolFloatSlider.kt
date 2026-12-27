// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** The readout opens a keypad. Some Android tools use normalized percentages or fractional units. */
@Composable
fun PaintingToolFloatSlider(
    label: String,
    valueText: String,
    range: ClosedFloatingPointRange<Float>,
    value: Float,
    onValue: (Float) -> Unit,
    modifier: Modifier = Modifier,
    labelWidth: Dp? = null,
    onRelease: (() -> Unit)? = null,
    logScale: Boolean = false,
    onEdit: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label, color = colors.subText, fontSize = 12.sp, fontWeight = FontWeight.Normal,
            maxLines = 1, softWrap = false,
            modifier = if (labelWidth != null) Modifier.widthIn(min = labelWidth) else Modifier,
        )
        val slider = Modifier.weight(1f).height(20.dp)
        if (logScale) {
            val lower = ln(range.start.coerceAtLeast(1e-3f))
            val span = (ln(range.endInclusive.coerceAtLeast(1e-3f)) - lower).coerceAtLeast(1e-6f)
            RevoSlider(
                value = ((ln(value.coerceAtLeast(1e-3f)) - lower) / span).coerceIn(0f, 1f),
                onValueChange = { onValue(exp(lower + it * span).coerceIn(range)) },
                onValueChangeFinished = onRelease, modifier = slider,
            )
        } else {
            RevoSlider(value, onValue, slider, valueRange = range, onValueChangeFinished = onRelease)
        }
        Box(
            Modifier.widthIn(min = 36.dp).pressScale(source)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                .background(colors.panelHi.copy(alpha = 0.7f))
                .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onEdit)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(valueText, color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** Numeric entry and slider gestures must both notify the host only after the new value is set. */
@Composable
internal fun PaintingToolAmount(
    title: StringResource,
    value: Float,
    range: IntRange,
    onValue: (Float) -> Unit,
    modifier: Modifier = Modifier,
    unit: String = "px",
    labelWidth: Dp? = null,
    onRelease: (() -> Unit)? = null,
    prefix: String = "",
    decimals: Int = 0,
) {
    val label = stringResource(title)
    val text = value.roundToInt().toString()
    var edit by remember { mutableStateOf(false) }
    PaintingToolFloatSlider(
        label = label, valueText = "$prefix$text$unit", value = value,
        range = range.first.toFloat()..range.last.toFloat(), onValue = onValue,
        modifier = modifier, labelWidth = labelWidth, onRelease = onRelease, onEdit = { edit = true },
    )
    if (edit) {
        val dismiss = { edit = false }
        RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 240.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.color_num_dialog_title, label),
                    color = RevoTheme.colors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                Text(
                    stringResource(
                        Res.string.color_num_dialog_range, range.first.toString(), range.last.toString(), unit,
                    ),
                    color = RevoTheme.colors.subText, fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                val spec = NumberInputSpec(
                    if (decimals == 0) text else value.toString().removeSuffix(".0"),
                    range.first.toDouble()..range.last.toDouble(), decimals = decimals, unit = unit,
                )
                PaintNumberPad(spec, null, dismiss) {
                    if (it.isFinite()) {
                        onValue(it.coerceIn(spec.range).toFloat())
                        onRelease?.invoke()
                        dismiss()
                    }
                }
            }
        }
    }
}
