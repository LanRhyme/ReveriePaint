/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassBorder
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.delay

/**
 * 统一锚点弹出菜单（FlClash 风格锚点膨胀弹簧 + 延迟动态圆角变形 + 莫兰迪高阶质感）。
 */
@Composable
fun ReDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    transformOrigin: TransformOrigin = TransformOrigin(0.5f, 0f),
    minWidth: Dp = 160.dp,
    maxWidth: Dp = 280.dp,
    useHaze: Boolean = false,
    hazeState: HazeState? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visibleState = remember { MutableTransitionState(false) }
    LaunchedEffect(expanded) {
        visibleState.targetState = expanded
    }

    if (!visibleState.currentState && !visibleState.targetState) {
        return
    }

    val colors = Theme.current
    val density = LocalDensity.current
    val isDark = colors.panel.luminance() < 0.5f
    val marginPx = with(density) { 8.dp.roundToPx() }
    val gapPx = with(density) { 4.dp.roundToPx() }

    val defaultOriginSentinel = TransformOrigin(0.5f, 0f)
    var resolvedOrigin by remember(transformOrigin) { mutableStateOf(transformOrigin) }

    val positionProvider = remember(marginPx, gapPx, transformOrigin) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val preferredX = if (layoutDirection == LayoutDirection.Rtl) {
                    anchorBounds.right - popupContentSize.width
                } else {
                    anchorBounds.left
                }
                val x = if (preferredX + popupContentSize.width <= windowSize.width - marginPx) {
                    preferredX.coerceAtLeast(marginPx)
                } else {
                    (anchorBounds.right - popupContentSize.width).coerceIn(marginPx, maxX)
                }

                val spaceBelow = windowSize.height - anchorBounds.bottom - marginPx
                val spaceAbove = anchorBounds.top - marginPx
                val openBelow = spaceBelow >= popupContentSize.height + gapPx || spaceBelow >= spaceAbove

                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val y = if (openBelow) {
                    (anchorBounds.bottom + gapPx).coerceIn(marginPx, maxY)
                } else {
                    (anchorBounds.top - popupContentSize.height - gapPx).coerceIn(marginPx, maxY)
                }

                if (transformOrigin == defaultOriginSentinel) {
                    val w = popupContentSize.width.coerceAtLeast(1).toFloat()
                    val anchorCenterX = (anchorBounds.left + anchorBounds.right) * 0.5f
                    val pivotX = ((anchorCenterX - x) / w).coerceIn(0.08f, 0.92f)
                    val pivotY = if (openBelow) 0f else 1f
                    resolvedOrigin = TransformOrigin(pivotX, pivotY)
                } else {
                    resolvedOrigin = transformOrigin
                }

                return IntOffset(x, y)
            }
        }
    }

    var cornerExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(expanded, Motion.currentSpeed) {
        if (expanded) {
            if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                cornerExpanded = true
            } else {
                cornerExpanded = false
                delay(Motion.popupCornerDelayMillis)
                cornerExpanded = true
            }
        } else {
            cornerExpanded = false
        }
    }

    val morphCorner by animateDpAsState(
        targetValue = if (cornerExpanded) 16.dp else 10.dp,
        animationSpec = Motion.popupCornerSpec(),
        label = "reDropdownCorner",
    )

    val useMorphShape = shape == RoundedCornerShape(16.dp)
    val effectiveShape: Shape = if (useMorphShape) RoundedCornerShape(morphCorner) else shape
    val applyHaze = useHaze && hazeState != null
    val spotShadowColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f)

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = Motion.popupEnterTransition(resolvedOrigin),
            exit = Motion.popupExitTransition(resolvedOrigin),
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 14.dp)
                    .shadow(
                        elevation = 12.dp,
                        shape = effectiveShape,
                        spotColor = spotShadowColor,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.16f else 0.06f),
                        clip = false,
                    )
                    .clip(effectiveShape)
                    .then(
                        if (applyHaze) {
                            Modifier
                                .background(colors.panelHi.copy(alpha = 0.88f))
                                .hazeEffect(state = hazeState!!, style = Glass.popupStyle(0.88f))
                                .glassBorder(effectiveShape)
                        } else {
                            Modifier
                                .background(colors.panelHi)
                                .border(0.75.dp, colors.hairline, effectiveShape)
                        },
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .width(IntrinsicSize.Max)
                        .widthIn(min = minWidth, max = maxWidth)
                        .then(modifier)
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                ) {
                    if (header != null) {
                        header()
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = colors.hairline,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    content()
                }
            }
        }
    }
}

/**
 * 统一弹出菜单项：修正圆角裁剪与点击波纹次序、最小 42dp 触控高度、语义错误色与单选对勾。
 */
@Composable
fun ReDropdownMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Any? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    isDestructive: Boolean = false,
    selected: Boolean = false,
    textColor: Color? = null,
    iconColor: Color? = null,
    fontSize: TextUnit = 13.5.sp,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val effectiveTextColor = when {
        textColor != null -> textColor
        isDestructive -> colors.error
        selected -> colors.accent
        else -> colors.text
    }
    val effectiveIconColor = when {
        iconColor != null -> iconColor
        isDestructive -> colors.error
        selected -> colors.accent
        else -> colors.icon
    }

    val computedLeadingIcon: (@Composable () -> Unit)? = when {
        leadingIcon != null -> leadingIcon
        icon is Int -> {
            {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = effectiveIconColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        icon is ImageVector -> {
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = effectiveIconColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        else -> null
    }

    val effectiveTrailingIcon: (@Composable () -> Unit)? = when {
        trailingIcon != null -> trailingIcon
        selected -> {
            {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        else -> null
    }

    val itemShape = RoundedCornerShape(10.dp)
    val itemBg = if (selected) colors.accent.copy(alpha = 0.12f) else Color.Transparent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .pressScale(interaction, pressedScale = 0.97f)
            .clip(itemShape)
            .background(itemBg)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .heightIn(min = 42.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (computedLeadingIcon != null) {
            Box(contentAlignment = Alignment.Center) {
                computedLeadingIcon()
            }
        }
        Text(
            text = text,
            color = effectiveTextColor,
            fontSize = fontSize,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (effectiveTrailingIcon != null) {
            Spacer(Modifier.width(4.dp))
            Box(contentAlignment = Alignment.Center) {
                effectiveTrailingIcon()
            }
        }
    }
}

/**
 * 统一下拉指示箭头：基于 `ic_chevron_down`，随 [expanded] 平滑旋转 0° <-> 180°。
 */
@Composable
fun ReChevronIcon(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Theme.current.icon,
    size: Dp = 14.dp,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = Motion.chevronSpec(),
        label = "reChevronRotation",
    )
    Icon(
        painter = painterResource(R.drawable.ic_chevron_down),
        contentDescription = null,
        tint = tint,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation },
    )
}
