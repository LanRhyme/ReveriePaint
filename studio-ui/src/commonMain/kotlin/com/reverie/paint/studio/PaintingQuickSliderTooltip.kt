// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import top.reverienook.revo.ui.*

/** 纵向气泡从贴近工具栏的一边展开，水平读数从靠近滑块的下沿展开。 */
internal fun sliderPopupOrigin(alignment: Alignment, direction: LayoutDirection): TransformOrigin {
    if (alignment == Alignment.TopCenter) return TransformOrigin(.5f, 1f)
    val right = (alignment == Alignment.CenterEnd) == (direction == LayoutDirection.Ltr)
    return TransformOrigin(if (right) 1f else 0f, .5f)
}

/** 滑块拖拽时的悬浮数值与笔刷尺寸预览气泡（支持进入/退出动效及动效速度开关）。 */
@Composable
fun PaintingQuickSliderTooltip(
    visible: Boolean,
    isHorizontal: Boolean,
    leftHand: Boolean,
    valueText: String,
    popupAlpha: Float,
    previewCircleRadiusPx: Float? = null,
) {
    val colors = RevoTheme.colors
    val density = LocalDensity.current
    val motion = RevoTheme.motion
    val instant = motion == RevoMotion.Off
    val alignment = when {
        isHorizontal -> Alignment.TopCenter
        leftHand -> Alignment.CenterEnd
        else -> Alignment.CenterStart
    }
    val origin = sliderPopupOrigin(alignment, LocalLayoutDirection.current)
    val visibleState = remember(instant) { MutableTransitionState(instant && visible) }
    LaunchedEffect(visible, visibleState) {
        visibleState.targetState = visible
    }
    if (!visibleState.currentState && !visibleState.targetState) {
        return
    }

    Popup(
        alignment = alignment,
        offset = with(density) {
            when {
                isHorizontal -> IntOffset(0, -54.dp.roundToPx())
                leftHand -> IntOffset(-44.dp.roundToPx(), 0)
                else -> IntOffset(44.dp.roundToPx(), 0)
            }
        },
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = motion.popupEnterTransition(origin),
            exit = motion.popupExitTransition(origin),
        ) {
            val tooltipShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .shadow(8.dp, tooltipShape, spotColor = Color.Black.copy(alpha = 0.25f))
                        .clip(tooltipShape)
                        .background(colors.panel.copy(alpha = popupAlpha))
                        .glassBorder(tooltipShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        valueText,
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                if (previewCircleRadiusPx != null && previewCircleRadiusPx > 0f) {
                    val safeRadius = previewCircleRadiusPx.coerceIn(2.5f, 100f)
                    val canvasBoxSize = with(density) { ((safeRadius + 4f) * 2f).toDp() }
                    Box(
                        modifier = Modifier
                            .shadow(8.dp, CircleShape, spotColor = Color.Black.copy(alpha = 0.2f))
                            .clip(CircleShape)
                            .background(colors.panel.copy(alpha = (popupAlpha * 0.75f).coerceIn(0.2f, 0.95f)))
                            .glassBorder(CircleShape)
                            .size(canvasBoxSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val c = Offset(size.width / 2f, size.height / 2f)
                            drawCircle(colors.accent.copy(alpha = 0.12f), radius = safeRadius, center = c)
                            drawCircle(
                                Color.Black.copy(alpha = 0.6f),
                                radius = safeRadius + 0.8f,
                                center = c,
                                style = Stroke(width = 1.6f),
                            )
                            drawCircle(
                                Color.White,
                                radius = safeRadius,
                                center = c,
                                style = Stroke(width = 1.2f),
                            )
                            if (safeRadius >= 10f) {
                                drawCircle(Color.Black.copy(alpha = 0.6f), radius = 2.2f, center = c)
                                drawCircle(Color.White, radius = 1.2f, center = c)
                            }
                        }
                    }
                }
            }
        }
    }
}
