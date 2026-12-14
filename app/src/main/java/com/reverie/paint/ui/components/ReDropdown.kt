/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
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

private val DROPDOWN_FEATHER = 28.dp

private val DefaultDropdownShapeSentinel: Shape = object : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ) = RoundedCornerShape(Theme.corners.lg).createOutline(size, layoutDirection, density)
}

/**
 * 统一锚点弹出菜单（FlClash prism_ui 风格锚点展开弹簧 + 动态圆角变形 + 分层内容显隐）。
 */
@Composable
fun ReDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = DefaultDropdownShapeSentinel,
    transformOrigin: TransformOrigin = TransformOrigin(0.5f, 0f),
    minWidth: Dp = 160.dp,
    maxWidth: Dp = 280.dp,
    useHaze: Boolean = false,
    hazeState: HazeState? = null,
    scrollState: ScrollState = rememberScrollState(),
    header: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val progress = remember { Animatable(0f) }
    var keepMounted by remember { mutableStateOf(expanded) }
    var positioned by remember { mutableStateOf(false) }
    var anchorSize by remember { mutableStateOf(IntSize.Zero) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    var openBelow by remember { mutableStateOf(true) }

    val defaultOriginSentinel = TransformOrigin(0.5f, 0f)
    var resolvedOrigin by remember(transformOrigin) { mutableStateOf(transformOrigin) }

    if (expanded && !keepMounted) {
        keepMounted = true
        positioned = false
    }

    LaunchedEffect(expanded, positioned, Motion.currentSpeed) {
        if (expanded) {
            if (!positioned) return@LaunchedEffect
            if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                progress.snapTo(1f)
            } else {
                progress.animateTo(1f, Motion.popupSpring())
            }
        } else if (keepMounted) {
            if (!positioned || Motion.currentSpeed == UiAnimationSpeed.OFF) {
                progress.snapTo(0f)
            } else {
                progress.animateTo(0f, Motion.popupExitSpec())
            }
            keepMounted = false
            positioned = false
        }
    }

    if (!keepMounted) {
        return
    }

    val colors = Theme.current
    val density = LocalDensity.current
    val isDark = colors.panel.luminance() < 0.5f
    val shadowPadH = 12.dp
    val shadowPadV = 14.dp
    val shadowPadHPx = with(density) { shadowPadH.roundToPx() }
    val shadowPadVPx = with(density) { shadowPadV.roundToPx() }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val gapPx = with(density) { 4.dp.roundToPx() }

    val positionProvider = remember(marginPx, gapPx, shadowPadHPx, shadowPadVPx, transformOrigin) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                // popupContentSize 包含外层阴影留白，定位与锚点计算基于可见卡片区域
                val visibleW = (popupContentSize.width - shadowPadHPx * 2).coerceAtLeast(1)
                val visibleH = (popupContentSize.height - shadowPadVPx * 2).coerceAtLeast(1)

                val maxVisX = (windowSize.width - visibleW - marginPx).coerceAtLeast(marginPx)
                val preferredVisX = if (layoutDirection == LayoutDirection.Rtl) {
                    anchorBounds.right - visibleW
                } else {
                    anchorBounds.left
                }
                val visX = if (preferredVisX + visibleW <= windowSize.width - marginPx) {
                    preferredVisX.coerceAtLeast(marginPx)
                } else {
                    (anchorBounds.right - visibleW).coerceIn(marginPx, maxVisX)
                }

                val spaceBelow = windowSize.height - anchorBounds.bottom - marginPx
                val spaceAbove = anchorBounds.top - marginPx
                val below = spaceBelow >= visibleH + gapPx || spaceBelow >= spaceAbove

                val maxVisY = (windowSize.height - visibleH - marginPx).coerceAtLeast(marginPx)
                val visY = if (below) {
                    (anchorBounds.bottom + gapPx).coerceIn(marginPx, maxVisY)
                } else {
                    (anchorBounds.top - visibleH - gapPx).coerceIn(marginPx, maxVisY)
                }

                anchorSize = IntSize(anchorBounds.width, anchorBounds.height)
                menuSize = IntSize(visibleW, visibleH)
                openBelow = below
                resolvedOrigin = if (transformOrigin == defaultOriginSentinel) {
                    val anchorCenterX = (anchorBounds.left + anchorBounds.right) * 0.5f
                    val pivotX = ((anchorCenterX - visX) / visibleW.toFloat()).coerceIn(0.08f, 0.92f)
                    TransformOrigin(pivotX, if (below) 0f else 1f)
                } else {
                    transformOrigin
                }
                positioned = true

                return IntOffset(visX - shadowPadHPx, visY - shadowPadVPx)
            }
        }
    }

    val useMorphShape = shape === DefaultDropdownShapeSentinel
    val startCorner = Theme.corner(8.dp)
    val endCorner = Theme.corners.lg
    val morphCorner by remember(startCorner, endCorner) {
        derivedStateOf { lerp(startCorner, endCorner, progress.value.coerceIn(0f, 1f)) }
    }
    val effectiveShape: Shape = if (useMorphShape) RoundedCornerShape(morphCorner) else shape
    val applyHaze = useHaze && hazeState != null
    val spotShadowColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f)

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = shadowPadH, vertical = shadowPadV),
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        val p = progress.value
                        val aw = anchorSize.width.toFloat()
                        val ah = anchorSize.height.toFloat()
                        val mw = menuSize.width.coerceAtLeast(1).toFloat()
                        val mh = menuSize.height.coerceAtLeast(1).toFloat()
                        val startScaleX = if (aw > 0f && menuSize.width > 0) {
                            (aw / mw).coerceIn(0.38f, 0.88f)
                        } else {
                            0.55f
                        }
                        val startScaleY = if (ah > 0f && menuSize.height > 0) {
                            (ah / mh).coerceIn(0.18f, 0.52f)
                        } else {
                            0.30f
                        }
                        scaleX = startScaleX + (1f - startScaleX) * p
                        scaleY = startScaleY + (1f - startScaleY) * p
                        this.transformOrigin = resolvedOrigin
                        alpha = if (!positioned) {
                            0f
                        } else if (expanded) {
                            (p / 0.30f).coerceIn(0f, 1f)
                        } else {
                            (p / 0.45f).coerceIn(0f, 1f)
                        }
                    }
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
                        // 内容超出最大高度时上下边缘羽化, 让人一眼看出"还能继续滑"
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val feather = DROPDOWN_FEATHER.toPx()
                            if (scrollState.value > 0) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black),
                                        startY = 0f,
                                        endY = feather,
                                    ),
                                    size = Size(size.width, feather),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            if (scrollState.value < scrollState.maxValue) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(Color.Black, Color.Transparent),
                                        startY = size.height - feather,
                                        endY = size.height,
                                    ),
                                    topLeft = Offset(0f, size.height - feather),
                                    size = Size(size.width, feather),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                        }
                        .verticalScroll(scrollState)
                        .padding(vertical = 4.dp)
                        .graphicsLayer {
                            val p = progress.value
                            alpha = if (!positioned) 0f else ((p - 0.14f) / 0.50f).coerceIn(0f, 1f)
                            val slidePx = (if (openBelow) -8.dp else 8.dp).toPx()
                            translationY = (1f - p.coerceIn(0f, 1.05f)) * slidePx
                        },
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
    enabled: Boolean = true,
    textColor: Color? = null,
    iconColor: Color? = null,
    fontSize: TextUnit = 13.5.sp,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val targetTextColor = when {
        textColor != null -> textColor
        isDestructive -> colors.error
        selected -> colors.accent
        else -> colors.text
    }
    val targetIconColor = when {
        iconColor != null -> iconColor
        isDestructive -> colors.error
        selected -> colors.accent
        else -> colors.icon
    }
    val targetItemBg = if (selected) colors.accent.copy(alpha = 0.12f) else Color.Transparent

    val animatedTextColor by animateColorAsState(
        targetValue = targetTextColor,
        animationSpec = Motion.colorSpec(),
        label = "reDropdownItemText",
    )
    val animatedIconColor by animateColorAsState(
        targetValue = targetIconColor,
        animationSpec = Motion.colorSpec(),
        label = "reDropdownItemIcon",
    )
    val animatedBg by animateColorAsState(
        targetValue = targetItemBg,
        animationSpec = Motion.colorSpec(),
        label = "reDropdownItemBg",
    )

    val computedLeadingIcon: (@Composable () -> Unit)? = when {
        leadingIcon != null -> leadingIcon
        icon is Int -> {
            {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = animatedIconColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        icon is ImageVector -> {
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = animatedIconColor,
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

    val itemShape = Theme.cornerShape(10.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .then(if (enabled) Modifier.pressScale(interaction, pressedScale = 0.97f) else Modifier)
            .graphicsLayer { if (!enabled) alpha = 0.4f }
            .clip(itemShape)
            .background(animatedBg)
            .clickable(
                enabled = enabled,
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
            color = animatedTextColor,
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
