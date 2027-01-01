// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

@Composable
private fun swapButton(label: String, enabled: Boolean, onSwap: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    return Modifier.size(32.dp, 22.dp).pressScale(source).semantics { contentDescription = label }
        .clickable(interactionSource = source, indication = null, enabled = enabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSwap()
        }
}

@Composable
fun PaintingQuickColorSwap(
    current: Color,
    secondary: Color,
    label: String,
    hairline: Color = RevoTheme.colors.hairline,
    onSwap: () -> Unit,
) {
    BrushColorPair(
        current, secondary, 16.dp, RevoTheme.corners.smoothShape(3.5.dp),
        modifier = swapButton(label, enabled = true, onSwap = onSwap),
        frontBorder = BorderStroke(.5.dp, hairline),
    )
}

@Composable
fun PaintingOklchSwap(
    current: Color,
    secondary: Color,
    label: String,
    hairline: Color = RevoTheme.colors.hairline,
    enabled: Boolean = true,
    onSwap: () -> Unit,
) {
    BrushColorPair(
        current, secondary, 17.dp, CircleShape,
        modifier = swapButton(label, enabled, onSwap),
        frontBorder = BorderStroke(1.2.dp, Color.White.copy(alpha = .7f)),
        backBorder = BorderStroke(1.dp, hairline),
    )
}
