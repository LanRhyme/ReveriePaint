// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.ic_check
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import top.reverienook.revo.ui.pressScale
import kotlin.math.abs

internal enum class ArrowDirection {
    DOWN,
    UP,
}

/**
 * Speech-bubble shape with an arrow tip pointing up or down.
 */
private class BubbleShape(
    private val cornerRadius: Dp = 12.dp,
    private val arrowWidth: Dp = 12.dp,
    private val arrowHeight: Dp = 6.dp,
    private val arrowOffsetXPx: Float? = null,
    private val direction: ArrowDirection = ArrowDirection.DOWN,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val r = with(density) { cornerRadius.toPx() }
        val aw = with(density) { arrowWidth.toPx() }
        val ah = with(density) { arrowHeight.toPx() }
        val cx = arrowOffsetXPx ?: (size.width / 2f)

        val path = Path().apply {
            when (direction) {
                ArrowDirection.DOWN -> {
                    val bodyBottom = size.height - ah
                    val arrowLeft = (cx - aw / 2f).coerceIn(r, (size.width - r - aw).coerceAtLeast(r))
                    val arrowRight = arrowLeft + aw
                    val tipX = cx.coerceIn(arrowLeft, arrowRight)

                    moveTo(r, 0f)
                    lineTo(size.width - r, 0f)
                    quadraticTo(size.width, 0f, size.width, r)
                    lineTo(size.width, bodyBottom - r)
                    quadraticTo(size.width, bodyBottom, size.width - r, bodyBottom)
                    lineTo(arrowRight, bodyBottom)
                    lineTo(tipX, size.height)
                    lineTo(arrowLeft, bodyBottom)
                    lineTo(r, bodyBottom)
                    quadraticTo(0f, bodyBottom, 0f, bodyBottom - r)
                    lineTo(0f, r)
                    quadraticTo(0f, 0f, r, 0f)
                    close()
                }
                ArrowDirection.UP -> {
                    val bodyTop = ah
                    val arrowLeft = (cx - aw / 2f).coerceIn(r, (size.width - r - aw).coerceAtLeast(r))
                    val arrowRight = arrowLeft + aw
                    val tipX = cx.coerceIn(arrowLeft, arrowRight)

                    moveTo(r, bodyTop)
                    lineTo(arrowLeft, bodyTop)
                    lineTo(tipX, 0f)
                    lineTo(arrowRight, bodyTop)
                    lineTo(size.width - r, bodyTop)
                    quadraticTo(size.width, bodyTop, size.width, bodyTop + r)
                    lineTo(size.width, size.height - r)
                    quadraticTo(size.width, size.height, size.width - r, size.height)
                    lineTo(r, size.height)
                    quadraticTo(0f, size.height, 0f, size.height - r)
                    lineTo(0f, bodyTop + r)
                    quadraticTo(0f, bodyTop, r, bodyTop)
                    close()
                }
            }
        }
        return Outline.Generic(path)
    }
}

/**
 * Dropdown item definition.
 */
data class PaintingToolItem<T, I : Any>(
    val value: T,
    val iconRes: I,
    val label: String,
)

/**
 * Positions a bubble popup relative to the anchor with boundary clamping.
 */
internal class BubblePopupPositionProvider(
    private val verticalGapPx: Int = 8,
    private val marginPx: Int = 16,
    private val onCalculated: (Float, ArrowDirection, IntSize, IntSize) -> Unit = { _, _, _, _ -> },
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val anchorCenterX = anchorBounds.left + anchorBounds.width / 2
        val roomX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val roomY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val marginX = minOf(marginPx, roomX / 2)
        val marginY = minOf(marginPx, roomY / 2)
        val x = (anchorCenterX - popupContentSize.width / 2).coerceIn(marginX, roomX - marginX)

        val arrowX = (anchorCenterX - x).toFloat()

        val aboveY = anchorBounds.top - popupContentSize.height - verticalGapPx
        val belowY = anchorBounds.bottom + verticalGapPx
        val above = aboveY >= marginY ||
            (belowY > roomY - marginY && anchorBounds.center.y > windowSize.height / 2)
        val direction = if (above) ArrowDirection.DOWN else ArrowDirection.UP
        val y = (if (above) aboveY else belowY).coerceIn(marginY, roomY - marginY)

        onCalculated(arrowX, direction, anchorBounds.size, popupContentSize)
        return IntOffset(x, y)
    }
}

/** Dropdown triggers share the action button layout, with an extra triangle on the icon. */
@Composable
fun PaintingToolActionButton(
    icon: Painter,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    active: Boolean = false,
    compact: Boolean = false,
    showLabel: Boolean = true,
    enabled: Boolean = true,
    description: String = label,
    dropdown: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    val background = when {
        primary -> colors.accent
        danger -> colors.error.copy(alpha = 0.12f)
        active -> colors.accent.copy(alpha = 0.15f)
        else -> colors.panelHi
    }
    val foreground = when {
        primary -> colors.onAccent
        danger -> colors.error
        active -> colors.accent
        else -> null
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        modifier = modifier
            .pressScale(source, pressedScale = 0.90f)
            .alpha(if (enabled) 1f else 0.36f)
            .then(if (compact) Modifier.heightIn(min = 48.dp) else Modifier)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(background)
            .clickable(
                interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick,
            )
            .padding(horizontal = if (compact) 3.dp else 9.dp, vertical = 5.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(18.dp), tint = foreground ?: colors.icon)
            if (dropdown) {
                Canvas(Modifier.size(5.dp).align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp)) {
                    val path = Path().apply {
                        moveTo(size.width, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(path, color = foreground ?: colors.subText.copy(alpha = 0.7f))
                }
            }
        }
        if (showLabel) {
            Text(
                text = label,
                maxLines = if (compact) 1 else Int.MAX_VALUE,
                fontSize = 10.sp,
                fontWeight = if (active || primary) FontWeight.Bold else FontWeight.Normal,
                color = foreground ?: colors.subText,
            )
        }
    }
}

/** Allow a tool to suspend its own shortcuts while a child popup owns focus. */
internal val LocalToolPopupCount = staticCompositionLocalOf<MutableIntState?> { null }

@Composable
internal fun TrackToolPopup() {
    val count = LocalToolPopupCount.current ?: return
    // A row menu in a lazy list can be disposed after its replacement dialog is already mounted.
    DisposableEffect(count) {
        count.intValue++
        onDispose { count.intValue-- }
    }
}

/**
 * Bubble popup menu showing icon, label, and checkmark for selected item with spring entry/exit animation.
 */
@Composable
private fun <T, I : Any> PaintingToolBubbleMenu(
    iconPainter: @Composable (I) -> Painter,
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<PaintingToolItem<T, I>>,
    selected: T? = null,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    showCheckmark: Boolean = (selected != null),
) {
    if (expanded) TrackToolPopup()
    val popupState = rememberPaintingAnchorPopupState(expanded = expanded)
    if (!popupState.mounted) {
        return
    }

    var arrowOffsetPx by remember { mutableStateOf<Float?>(null) }
    var arrowDirection by remember { mutableStateOf(ArrowDirection.DOWN) }

    val density = LocalDensity.current
    val verticalGapPx = with(density) { 8.dp.roundToPx() }
    val marginPx = with(density) { 16.dp.roundToPx() }

    val positionProvider = remember(verticalGapPx, marginPx) {
        BubblePopupPositionProvider(
            verticalGapPx = verticalGapPx,
            marginPx = marginPx,
        ) { offset, dir, anchorSize, popupSize ->
            if (arrowOffsetPx == null || abs((arrowOffsetPx ?: 0f) - offset) > 1f) {
                arrowOffsetPx = offset
            }
            if (arrowDirection != dir) {
                arrowDirection = dir
            }
            val pivotX = (offset / popupSize.width.coerceAtLeast(1).toFloat()).coerceIn(0.08f, 0.92f)
            val openBelow = dir == ArrowDirection.UP
            val pivotY = if (openBelow) 0f else 1f
            val sx = (anchorSize.width.toFloat() / popupSize.width.coerceAtLeast(1).toFloat()).coerceIn(0.38f, 0.88f)
            val sy = (anchorSize.height.toFloat() / popupSize.height.coerceAtLeast(1).toFloat()).coerceIn(0.18f, 0.52f)
            popupState.markPositioned(TransformOrigin(pivotX, pivotY), openBelow, sx, sy)
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        val targetCorner = RevoTheme.corners.md
        val startCorner = RevoTheme.corners.xs.coerceAtMost(targetCorner)
        val morphedCorner = lerp(startCorner, targetCorner, popupState.progress.value.coerceIn(0f, 1f))
        val bubbleShape = remember(arrowOffsetPx, arrowDirection, morphedCorner) {
            BubbleShape(
                cornerRadius = morphedCorner,
                arrowWidth = 12.dp,
                arrowHeight = 6.dp,
                arrowOffsetXPx = arrowOffsetPx,
                direction = arrowDirection,
            )
        }

        Box(
            modifier = modifier
                .graphicsLayer {
                    alpha = popupState.surfaceAlpha(expanded)
                    scaleX = popupState.currentScaleX()
                    scaleY = popupState.currentScaleY()
                    transformOrigin = popupState.resolvedOrigin
                }
                .clip(bubbleShape)
                .background(RevoTheme.colors.panel.copy(alpha = 0.96f))
                .glassBorder(bubbleShape)
                .padding(
                    top = if (arrowDirection == ArrowDirection.UP) 6.dp + 6.dp else 6.dp,
                    bottom = if (arrowDirection == ArrowDirection.DOWN) 6.dp + 6.dp else 6.dp,
                    start = 6.dp,
                    end = 6.dp,
                )
                .widthIn(min = 128.dp, max = 180.dp),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).graphicsLayer {
                    alpha = popupState.contentAlpha(expanded)
                    translationY = popupState.contentSlideYPx(density)
                },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val itemShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
                items.forEach { item ->
                    val isSel = showCheckmark && item.value == selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(itemShape)
                            .clickable(enabled = expanded, role = Role.Button) { onSelect(item.value) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val tint = if (isSel) RevoTheme.colors.accent else RevoTheme.colors.text
                        Icon(iconPainter(item.iconRes), item.label, Modifier.size(20.dp), tint = tint)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = item.label,
                            modifier = Modifier.weight(1f),
                            color = tint,
                            fontSize = 13.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (showCheckmark) {
                            Spacer(Modifier.width(12.dp))
                            if (isSel) {
                                Icon(painterResource(Res.drawable.ic_check), null, Modifier.size(16.dp), tint = tint)
                            } else {
                                Spacer(Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dropdown trigger button + bubble popup menu combination.
 */
@Composable
fun <T, I : Any> PaintingToolBubbleDropdown(
    iconPainter: @Composable (I) -> Painter,
    items: List<PaintingToolItem<T, I>>,
    selected: T? = null,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    labelOverride: String? = null,
    iconOverride: I? = null,
    showCheckmark: Boolean = (selected != null),
    compact: Boolean = false,
    showLabel: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentItem = if (selected != null) {
        items.firstOrNull { it.value == selected } ?: items.firstOrNull()
    } else {
        items.firstOrNull()
    }

    Box(modifier = modifier, propagateMinConstraints = compact) {
        val icon = iconOverride ?: currentItem?.iconRes
        PaintingToolActionButton(
            compact = compact,
            showLabel = showLabel,
            icon = if (icon != null) iconPainter(icon) else painterResource(Res.drawable.ic_check),
            label = labelOverride ?: currentItem?.label ?: "",
            dropdown = true,
            active = active || expanded,
            onClick = { expanded = !expanded },
        )

        PaintingToolBubbleMenu(
            iconPainter = iconPainter,
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = items,
            selected = selected,
            showCheckmark = showCheckmark,
            onSelect = { value ->
                onSelect(value)
                expanded = false
            },
        )
    }
}
