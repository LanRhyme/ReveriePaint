// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import kotlin.math.exp
import kotlin.math.ln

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
