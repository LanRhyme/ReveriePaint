// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.RevoTheme

/** The slot counts displayed rows, including the branch still being dragged. */
@Composable
fun PaintingLayerInsertion(
    listState: LazyListState, slot: Int, targetDepth: Int, accent: Color = RevoTheme.colors.accent,
) {
    val showIndicator = slot >= 0
    val targetInfo = if (showIndicator) {
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == slot }
    } else null
    val rawLineY = when {
        targetInfo != null -> targetInfo.offset.toFloat()
        showIndicator -> {
            val firstVisible = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            when {
                firstVisible != null && slot <= firstVisible.index -> 0f
                lastVisible != null && slot > lastVisible.index -> (lastVisible.offset + lastVisible.size).toFloat()
                else -> {
                    val lastInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == slot - 1 }
                    lastInfo?.let { (it.offset + it.size).toFloat() }
                }
            }
        }
        else -> null
    }

    val motion = RevoTheme.motion

    val animatedLineY = remember { Animatable(0f) }
    val animatedDepth = remember { Animatable(0f) }
    var indicatorWasActive by remember { mutableStateOf(false) }

    LaunchedEffect(showIndicator, rawLineY, targetDepth) {
        if (showIndicator && rawLineY != null) {
            if (!indicatorWasActive) {
                indicatorWasActive = true
                animatedLineY.snapTo(rawLineY)
                animatedDepth.snapTo(targetDepth.toFloat())
            } else {
                launch {
                    animatedLineY.animateTo(
                        rawLineY,
                        animationSpec = motion.springSpec(
                            dampingRatio = 0.85f,
                            stiffness = 650f,
                        ),
                    )
                }
                launch {
                    animatedDepth.animateTo(
                        targetDepth.toFloat(),
                        animationSpec = motion.springSpec(
                            dampingRatio = 0.85f,
                            stiffness = 550f,
                        ),
                    )
                }
            }
        } else {
            indicatorWasActive = false
        }
    }

    val lineAlpha by animateFloatAsState(
        targetValue = if (showIndicator && rawLineY != null) 1f else 0f,
        animationSpec = motion.exitTween(120),
        label = "lineAlpha",
    )

    if (lineAlpha > 0.01f) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(5f)
        ) {
            val y = animatedLineY.value.coerceIn(0f, size.height)
            val lineStroke = 2.dp.toPx()
            val startX = (32 + animatedDepth.value * LAYER_TREE_INDENT_DP).dp.toPx()
            val endX = size.width - 10.dp.toPx()

            if (endX <= startX) return@Canvas
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        accent.copy(alpha = lineAlpha * 0.18f),
                        accent.copy(alpha = lineAlpha * 0.28f),
                        accent.copy(alpha = lineAlpha * 0.18f),
                        Color.Transparent,
                    ),
                    startX = startX,
                    endX = endX,
                ),
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = lineStroke * 2.5f,
                cap = StrokeCap.Round,
            )

            // 2. Crisp foreground beam (no left dot)
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        accent.copy(alpha = lineAlpha * 0.95f),
                        accent.copy(alpha = lineAlpha),
                        accent.copy(alpha = lineAlpha * 0.75f),
                        accent.copy(alpha = lineAlpha * 0.20f),
                    ),
                    startX = startX,
                    endX = endX,
                ),
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = lineStroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
