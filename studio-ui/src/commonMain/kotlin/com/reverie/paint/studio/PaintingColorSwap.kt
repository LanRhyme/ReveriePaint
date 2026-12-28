// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.*

@Composable
private fun SwapButton(
    label: String,
    enabled: Boolean,
    onSwap: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.size(32.dp, 22.dp).pressScale(source).semantics { contentDescription = label }
            .clickable(interactionSource = source, indication = null, enabled = enabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSwap()
            },
        contentAlignment = Alignment.Center, content = content,
    )
}

@Composable
fun PaintingQuickColorSwap(
    current: Color,
    secondary: Color,
    label: String,
    hairline: Color = RevoTheme.colors.hairline,
    motion: RevoMotion = RevoTheme.motion,
    onSwap: () -> Unit,
) {
    var target by remember(motion) { mutableFloatStateOf(0f) }
    val angle by animateFloatAsState(
        target, motion.springSpec(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow),
        label = "swapColorRotation",
    )
    val pulse = remember(motion) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    SwapButton(label, enabled = true, onSwap = {
        if (motion != RevoMotion.Off) {
            target += 180f
            scope.launch {
                pulse.snapTo(1f)
                pulse.animateTo(0f, motion.exitTween(260))
            }
        }
        onSwap()
    }) {
        val p = pulse.value
        if (p > .001f) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    scaleX = 1f + .45f * (1f - p)
                    scaleY = scaleX
                    alpha = p * .7f
                }.background(current.copy(alpha = .45f * p), RevoTheme.corners.smoothShape(6.dp)),
            )
        }
        val shape = RevoTheme.corners.smoothShape(3.5.dp)
        val swatch = Modifier.size(16.dp).clip(shape).border(.5.dp, hairline, shape)
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }) {
            Box(swatch.align(Alignment.BottomEnd).background(secondary))
            Box(swatch.align(Alignment.TopStart).background(current))
        }
    }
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
    SwapButton(label, enabled, onSwap) {
        val swatch = Modifier.size(17.dp).clip(CircleShape)
        Box(swatch.align(Alignment.BottomEnd).background(secondary).border(1.dp, hairline, CircleShape))
        Box(
            swatch.align(Alignment.TopStart).background(current)
                .border(1.2.dp, Color.White.copy(alpha = .7f), CircleShape),
        )
    }
}
