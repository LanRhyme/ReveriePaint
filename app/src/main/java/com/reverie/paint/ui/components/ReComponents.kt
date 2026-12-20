/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.ui.platform.LocalView
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlin.math.abs
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.QuickSliderStyle
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import com.reverie.paint.ui.theme.Morandi
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.offset
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.ui.theme.glassRimBrush
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlin.math.roundToInt
import com.reverie.paint.core.isCurrentlyDark

fun Modifier.noRippleClickable(onClick: () -> Unit): Modifier = composed {
    clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {
        onClick()
    }
}

/**
 * Shared component library (画世界 Pro / Procreate style).
 *
 * Rules for every component:
 *  - read ALL colors from Theme.current - never hardcode
 *  - min 44dp touch targets
 *  - reusable: panels/buttons/sliders are built here, pages only compose
 */

// ---------- design tokens ----------
object Dimens {
    val touch = 44.dp
    val radius: Dp
        get() = Theme.corners.md
    val radiusSm: Dp
        get() = Theme.corner(9.dp)
    val icon = 20.dp
    val iconLg = 24.dp
    val barHeight = 56.dp
}

// ---------- icon button (top bar, rails) ----------
@Composable
fun ReIconButton(
    @DrawableRes icon: Int,
    desc: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 32.dp,
    tint: Color? = null,
    iconSize: androidx.compose.ui.unit.Dp = Dimens.icon,
    /** false = 置灰且不响应点击 (例如变换期间禁用撤销) */
    enabled: Boolean = true,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val baseTint = tint ?: if (selected) colors.accent else colors.icon
    val tintColor by animateColorAsState(
        if (enabled) baseTint else baseTint.copy(alpha = 0.32f),
        Motion.springSpec(dampingRatio = 0.90f, stiffness = 500f),
        label = "iconTint",
    )

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = size, minHeight = size)
            .pressScale(interaction, pressedScale = 0.90f)
            .liquidLean(interaction, maxOffset = 2.dp)
            .clip(Theme.cornerShape(10.dp))
            .liquidHighlight(
                interaction,
                color = if (selected) colors.accent else Color.Unspecified,
                radius = 18.dp,
                maxAlpha = if (selected) 0.18f else 0.13f,
                drawBehindContent = true,
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onTap() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = desc,
            tint = tintColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun ReIconButton(
    desc: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    emphasizeColorIconOnSelect: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 32.dp,
    tint: Color? = null,
    iconSize: androidx.compose.ui.unit.Dp = Dimens.icon,
    enabled: Boolean = true,
    content: @Composable (tintColor: Color, iconSize: androidx.compose.ui.unit.Dp) -> Unit,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val baseTint = tint ?: if (selected) colors.accent else colors.icon
    val tintColor by animateColorAsState(
        if (enabled) baseTint else baseTint.copy(alpha = 0.32f),
        Motion.springSpec(dampingRatio = 0.90f, stiffness = 500f),
        label = "iconTintCustom",
    )
    val targetScale = if (emphasizeColorIconOnSelect) {
        if (selected) 1.12f else 0.94f
    } else {
        1f
    }
    val iconScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = Motion.springSpec(dampingRatio = 0.72f, stiffness = 460f),
        label = "icon_select_scale",
    )
    val targetAlpha = when {
        !enabled -> 0.32f
        emphasizeColorIconOnSelect && !selected -> 0.62f
        else -> 1f
    }
    val iconAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = Motion.exitTween(160),
        label = "icon_select_alpha",
    )
    val shape = Theme.cornerShape(10.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = size, minHeight = size)
            .pressScale(interaction, pressedScale = 0.90f)
            .liquidLean(interaction, maxOffset = 2.dp)
            .clip(shape)
            .liquidHighlight(
                interaction,
                color = if (selected) colors.accent else Color.Unspecified,
                radius = 18.dp,
                maxAlpha = if (selected) 0.18f else 0.13f,
                drawBehindContent = true,
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onTap() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.graphicsLayer {
                scaleX = iconScale
                scaleY = iconScale
                alpha = iconAlpha
            },
            contentAlignment = Alignment.Center,
        ) {
            content(tintColor, iconSize)
        }
    }
}

// ---------- primary / secondary text button ----------
@Composable
fun ReButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val buttonShape = RoundedCornerShape(Theme.corners.md)
    Box(
        modifier =
            modifier
                .then(
                    if (!enabled) Modifier
                    else if (primary) Modifier.pressGrow(interaction, growFraction = 0.03f)
                    else Modifier.pressScale(interaction, pressedScale = 0.97f),
                )
                .alpha(if (enabled) 1f else 0.45f)
                .clip(buttonShape)
                .liquidHighlight(interaction, color = if (primary) Color.White else Color.Unspecified, radius = 40.dp)
                .background(if (primary) colors.accent else colors.panelHi)
                .then(if (!primary) Modifier.glassBorder(buttonShape) else Modifier)
                .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onClick() }
                .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (primary) colors.onAccent else colors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

// ---------- Fine-tuning & Preset Bookmarks Floating Popup ----------
@Composable
fun SliderFineTunePopup(
    title: String,
    iconRes: Int = com.reverie.paint.R.drawable.ic_brush,
    valueText: String,
    fraction: Float,
    onFraction: (Float) -> Unit,
    onStep: (Boolean) -> Unit,
    quickChips: List<Pair<String, () -> Unit>> = emptyList(),
    presets: List<Double?>,
    onSelectPreset: (Double) -> Unit,
    onSavePreset: (Int) -> Unit,
    onDeletePreset: (Int) -> Unit,
    formatPreset: (Double) -> String,
    vm: PaintViewModel? = null,
    hazeState: HazeState? = null,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val popupAlpha = vm?.popupPanelOpacity ?: 0.94f
    val isLeftHand = vm?.leftHandMode == true
    val popupOffsetPx = with(density) {
        if (isLeftHand) -52.dp.roundToPx() else 52.dp.roundToPx()
    }

    val visibleState = remember { MutableTransitionState(false) }
    LaunchedEffect(Unit) {
        visibleState.targetState = true
    }

    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.currentState && !visibleState.targetState) {
            onDismiss()
        }
    }

    val leftInteraction = remember { MutableInteractionSource() }
    val rightInteraction = remember { MutableInteractionSource() }
    val addInteraction = remember { MutableInteractionSource() }

    Popup(
        alignment = if (isLeftHand) Alignment.CenterEnd else Alignment.CenterStart,
        offset = androidx.compose.ui.unit.IntOffset(popupOffsetPx, 0),
        onDismissRequest = { visibleState.targetState = false },
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                EnterTransition.None
            } else {
                fadeIn(Motion.enterSpring()) +
                    slideInHorizontally(Motion.enterSpring()) { if (isLeftHand) it / 2 else -it / 2 } +
                    scaleIn(initialScale = 0.92f, animationSpec = Motion.enterSpring())
            },
            exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                ExitTransition.None
            } else {
                fadeOut(Motion.popupExitSpec()) +
                    slideOutHorizontally(Motion.popupExitSpec()) { if (isLeftHand) it / 2 else -it / 2 } +
                    scaleOut(targetScale = 0.92f, animationSpec = Motion.popupExitSpec())
            },
        ) {
            val popupCardShape = RoundedCornerShape(Theme.corners.card)
            val controlShape = RoundedCornerShape(Theme.corners.sm)
            Box(
                modifier = Modifier
                    .width(224.dp)
                    .shadow(20.dp, popupCardShape, spotColor = Color.Black.copy(alpha = 0.3f))
                    .clip(popupCardShape)
                    .background(colors.panel.copy(alpha = popupAlpha))
                    .then(
                        if (vm?.blurBackground == true && hazeState != null) {
                            Modifier.hazeEffect(
                                state = hazeState,
                                style = Glass.popupStyle(popupAlpha),
                            )
                        } else {
                            Modifier
                        }
                    )
                    .glassBorder(popupCardShape)
                    .padding(14.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Header (Icon + Title + Animated Value Chip)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = title,
                                tint = colors.subText,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.text,
                            )
                        }

                        // Value Pill
                        Box(
                            modifier = Modifier
                                .clip(Theme.cornerShape(10.dp))
                                .background(colors.panelHi)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = valueText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.text,
                            )
                        }
                    }

                    // Micro Adjustment Stepper + Horizontal Mini Slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Left step button (<)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .pressScale(leftInteraction, pressedScale = 0.90f)
                                .clip(controlShape)
                                .background(colors.panelHi)
                                .clickable(
                                    interactionSource = leftInteraction,
                                    indication = null
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStep(false)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(com.reverie.paint.R.drawable.ic_chevron),
                                contentDescription = stringResource(R.string.slider_fine_step_down),
                                tint = colors.text,
                                modifier = Modifier
                                    .size(14.dp)
                                    .rotate(180f),
                            )
                        }

                        // Horizontal Fine Slider
                        Box(modifier = Modifier.weight(1f)) {
                            ReSlider(
                                value = fraction,
                                onValue = onFraction,
                                height = 16,
                            )
                        }

                        // Right step button (>)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .pressScale(rightInteraction, pressedScale = 0.90f)
                                .clip(controlShape)
                                .background(colors.panelHi)
                                .clickable(
                                    interactionSource = rightInteraction,
                                    indication = null
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStep(true)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(com.reverie.paint.R.drawable.ic_chevron),
                                contentDescription = stringResource(R.string.slider_fine_step_up),
                                tint = colors.text,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }

                    // Presets Section Divider
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(colors.hairline)
                    )

                    // Presets Header Row (常用预设 + 存入当前)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.slider_common_presets),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.subText,
                        )

                        Row(
                            modifier = Modifier
                                .pressScale(addInteraction, pressedScale = 0.90f)
                                .clip(controlShape)
                                .background(colors.panelHi)
                                .clickable(
                                    interactionSource = addInteraction,
                                    indication = null
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSavePreset(-1)
                                }
                                .padding(horizontal = 6.dp, vertical = 2.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                painter = painterResource(com.reverie.paint.R.drawable.ic_plus),
                                contentDescription = stringResource(R.string.slider_save_preset),
                                tint = colors.accent,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = stringResource(R.string.slider_save_current),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.accent,
                            )
                        }
                    }

                    // 3x3 Presets Grid
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        for (row in 0 until 3) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                for (col in 0 until 3) {
                                    val idx = row * 3 + col
                                    val presetVal = presets.getOrNull(idx)

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1.2f)
                                            .clip(controlShape)
                                            .background(if (presetVal != null) colors.panelHi else colors.panelHi.copy(alpha = 0.35f))
                                            .pointerInput(idx, presetVal) {
                                                detectTapGestures(
                                                    onTap = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        if (presetVal != null) {
                                                            onSelectPreset(presetVal)
                                                        } else {
                                                            onSavePreset(idx)
                                                        }
                                                    },
                                                    onLongPress = {
                                                        if (presetVal != null) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            onDeletePreset(idx)
                                                        }
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (presetVal != null) {
                                            Text(
                                                text = formatPreset(presetVal),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.text,
                                                maxLines = 1,
                                            )
                                        } else {
                                            Icon(
                                                painter = painterResource(com.reverie.paint.R.drawable.ic_plus),
                                                contentDescription = stringResource(R.string.slider_add_preset),
                                                tint = colors.subText.copy(alpha = 0.3f),
                                                modifier = Modifier.size(11.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------- vertical capsule slider (brush size / opacity) ----------
private val QUICK_SLIDER_PILL_END_PADDING = 3.dp
private val QUICK_SLIDER_CAPY_END_PADDING = 1.5.dp
private const val QUICK_SLIDER_CAPY_THUMB_AXIS_DP = 6.5f

private fun quickSliderKnobRestDp(crossTrackDp: Int): Float =
    (crossTrackDp - 6).coerceAtLeast(12).toFloat()

private fun mapQuickSliderDragFraction(
    touchPx: Float,
    trackPx: Int,
    crossTrackDp: Int,
    sliderStyle: QuickSliderStyle,
    invert: Boolean,
    density: androidx.compose.ui.unit.Density,
): Float {
    val raw = when (sliderStyle) {
        QuickSliderStyle.PILL_KNOB -> {
            val centerInsetPx = with(density) {
                (QUICK_SLIDER_PILL_END_PADDING + (quickSliderKnobRestDp(crossTrackDp) * 0.5f).dp).toPx()
            }
            val span = (trackPx.toFloat() - 2f * centerInsetPx).coerceAtLeast(1f)
            ((touchPx - centerInsetPx) / span).coerceIn(0f, 1f)
        }
        QuickSliderStyle.PILL_FILL -> {
            val insetPx = with(density) { QUICK_SLIDER_PILL_END_PADDING.toPx() }
            val span = (trackPx.toFloat() - 2f * insetPx).coerceAtLeast(1f)
            ((touchPx - insetPx) / span).coerceIn(0f, 1f)
        }
        QuickSliderStyle.CAPY -> {
            val centerInsetPx = with(density) {
                (QUICK_SLIDER_CAPY_END_PADDING + (QUICK_SLIDER_CAPY_THUMB_AXIS_DP * 0.5f).dp).toPx()
            }
            val span = (trackPx.toFloat() - 2f * centerInsetPx).coerceAtLeast(1f)
            ((touchPx - centerInsetPx) / span).coerceIn(0f, 1f)
        }
        QuickSliderStyle.CLASSIC -> (touchPx / trackPx.toFloat()).coerceIn(0f, 1f)
    }
    return if (invert) 1f - raw else raw
}

private fun computeQuickSliderFillFraction(
    displayFraction: Float,
    sliderStyle: QuickSliderStyle,
    endPadPx: Float,
    travelPx: Float,
    indicatorAxisPx: Float,
    trackTotalPx: Float,
): Float {
    return when (sliderStyle) {
        QuickSliderStyle.CLASSIC, QuickSliderStyle.PILL_FILL -> displayFraction
        QuickSliderStyle.PILL_KNOB, QuickSliderStyle.CAPY -> when {
            displayFraction <= 0.001f -> 0f
            displayFraction >= 0.999f -> 1f
            else -> ((endPadPx + displayFraction * travelPx + indicatorAxisPx * 0.5f) / trackTotalPx.coerceAtLeast(1f))
                .coerceIn(0f, 1f)
        }
    }
}

private fun buildCapyVerticalWedgePath(
    widthPx: Float,
    heightPx: Float,
    rMinPx: Float,
    rMaxPx: Float,
): Path {
    val cx = widthPx * 0.5f
    val topCy = rMaxPx
    val botCy = (heightPx - rMinPx).coerceAtLeast(topCy + 1f)
    return Path().apply {
        arcTo(
            rect = androidx.compose.ui.geometry.Rect(cx - rMaxPx, topCy - rMaxPx, cx + rMaxPx, topCy + rMaxPx),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        lineTo(cx + rMinPx, botCy)
        arcTo(
            rect = androidx.compose.ui.geometry.Rect(cx - rMinPx, botCy - rMinPx, cx + rMinPx, botCy + rMinPx),
            startAngleDegrees = 0f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        close()
    }
}

private fun buildCapyHorizontalWedgePath(
    widthPx: Float,
    heightPx: Float,
    rMinPx: Float,
    rMaxPx: Float,
): Path {
    val cy = heightPx * 0.5f
    val startCx = rMinPx
    val endCx = (widthPx - rMaxPx).coerceAtLeast(startCx + 1f)
    return Path().apply {
        arcTo(
            rect = androidx.compose.ui.geometry.Rect(endCx - rMaxPx, cy - rMaxPx, endCx + rMaxPx, cy + rMaxPx),
            startAngleDegrees = -90f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        lineTo(startCx, cy + rMinPx)
        arcTo(
            rect = androidx.compose.ui.geometry.Rect(startCx - rMinPx, cy - rMinPx, startCx + rMinPx, cy + rMinPx),
            startAngleDegrees = 90f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        close()
    }
}

@Composable
internal fun QuickSliderStyleSelector(
    selected: QuickSliderStyle,
    onSelect: (QuickSliderStyle) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 11.sp,
    trackColor: Color = Morandi.panel,
) {
    val options = listOf(
        QuickSliderStyle.CLASSIC to R.string.layout_quick_slider_style_classic,
        QuickSliderStyle.PILL_KNOB to R.string.layout_quick_slider_style_pill,
        QuickSliderStyle.PILL_FILL to R.string.layout_quick_slider_style_pill_fill,
        QuickSliderStyle.CAPY to R.string.layout_quick_slider_style_capy,
    )
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    LiquidSegmentedBar(
        count = options.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        trackColor = trackColor,
        pillColor = Morandi.accent,
        trackCornerRadius = com.reverie.paint.ui.theme.Theme.corners.md,
        pillCornerRadius = com.reverie.paint.ui.theme.Theme.corners.sm,
    ) { idx, isActive ->
        Text(
            text = stringResource(options[idx].second),
            color = if (isActive) Morandi.onAccent else Morandi.subText,
            fontSize = fontSize,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ReVerticalSlider(
    label: String,
    fraction: Float,
    onFraction: (Float) -> Unit,
    onRelease: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
    trackWidth: Int = 26,
    trackHeight: Int = 175,
    title: String = stringResource(R.string.slider_fine_tune),
    iconRes: Int = com.reverie.paint.R.drawable.ic_brush,
    valueText: String,
    previewCircleRadiusPx: Float? = null,
    onStep: ((Boolean) -> Unit)? = null,
    quickChips: List<Pair<String, () -> Unit>> = emptyList(),
    presets: List<Double?> = emptyList(),
    onSelectPreset: ((Double) -> Unit)? = null,
    onSavePreset: ((Int) -> Unit)? = null,
    onDeletePreset: ((Int) -> Unit)? = null,
    formatPreset: (Double) -> String = { "${it.toInt()}" },
    vm: PaintViewModel? = null,
    hazeState: HazeState? = null,
) {
    val colors = Theme.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var isDragging by remember { mutableStateOf(false) }
    val fractionAnim = remember { Animatable(fraction.coerceIn(0f, 1f)) }
    LaunchedEffect(fraction) {
        if (!isDragging) {
            val target = fraction.coerceIn(0f, 1f)
            if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                fractionAnim.snapTo(target)
            } else {
                fractionAnim.animateTo(
                    target,
                    Motion.springSpec(dampingRatio = 0.88f, stiffness = 620f),
                )
            }
        }
    }
    val displayFraction = fractionAnim.value.coerceIn(0f, 1f)
    var trackPx by remember { mutableIntStateOf(1) }
    var showPopup by remember { mutableStateOf(false) }
    var lastHapticStep by remember { mutableIntStateOf((fraction * 100).toInt()) }
    var dragSpeed by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isDragging) {
        if (!isDragging) {
            dragSpeed = 0f
            return@LaunchedEffect
        }
        while (true) {
            kotlinx.coroutines.delay(16)
            dragSpeed *= 0.82f
            if (dragSpeed < 0.05f) dragSpeed = 0f
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
    ) {
        // Label above slider
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = colors.subText,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
        }

        Box(
            modifier = Modifier.height(trackHeight.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            // Fine-tune & Preset Popup (Click-to-open detailed popover)
            if (showPopup && onStep != null) {
                SliderFineTunePopup(
                    title = title,
                    iconRes = iconRes,
                    valueText = valueText,
                    fraction = displayFraction,
                    onFraction = { frac ->
                        scope.launch { fractionAnim.snapTo(frac.coerceIn(0f, 1f)) }
                        onFraction(frac)
                    },
                    onStep = onStep,
                    quickChips = quickChips,
                    presets = presets,
                    onSelectPreset = { p ->
                        onSelectPreset?.invoke(p)
                    },
                    onSavePreset = { idx ->
                        onSavePreset?.invoke(idx)
                    },
                    onDeletePreset = { idx ->
                        onDeletePreset?.invoke(idx)
                    },
                    formatPreset = formatPreset,
                    vm = vm,
                    hazeState = hazeState,
                    onDismiss = { showPopup = false },
                )
            }

            val sliderStyle = vm?.quickSliderStyle ?: QuickSliderStyle.CLASSIC
            val isSizeSlider = previewCircleRadiusPx != null
            Box(
                modifier =
                    Modifier
                        .width((trackWidth + 6).dp)
                        .height(trackHeight.dp)
                        .onSizeChanged { trackPx = it.height }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showPopup = !showPopup
                                }
                            )
                        }
                        .pointerInput(sliderStyle, trackWidth) {
                            var lastEventMs = 0L
                            detectDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    dragSpeed = 0f
                                    lastEventMs = android.os.SystemClock.uptimeMillis()
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                                onDragEnd = {
                                    isDragging = false
                                    dragSpeed = 0f
                                    onRelease?.invoke(fractionAnim.value)
                                },
                                onDragCancel = {
                                    isDragging = false
                                    dragSpeed = 0f
                                    onRelease?.invoke(fractionAnim.value)
                                }
                            ) { change, dragAmount ->
                                val nowMs = android.os.SystemClock.uptimeMillis()
                                val dtSec = ((nowMs - lastEventMs).coerceIn(4L, 64L)) / 1000f
                                lastEventMs = nowMs
                                val velDpPerSec = (kotlin.math.abs(dragAmount.y) / density.density) / dtSec
                                val normSpeed = ((velDpPerSec - 60f) / 45f).coerceIn(0f, 16f)
                                dragSpeed = maxOf(dragSpeed * 0.7f, normSpeed)
                                val value = mapQuickSliderDragFraction(
                                    touchPx = change.position.y,
                                    trackPx = trackPx,
                                    crossTrackDp = trackWidth,
                                    sliderStyle = sliderStyle,
                                    invert = true,
                                    density = density,
                                )
                                scope.launch { fractionAnim.snapTo(value) }
                                onFraction(value)
                                val curStep = (value * 50).toInt()
                                if (curStep != lastHapticStep) {
                                    lastHapticStep = curStep
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                change.consume()
                            }
                        },
                contentAlignment = Alignment.BottomCenter,
            ) {
                val capsuleRadius = if (sliderStyle == QuickSliderStyle.CLASSIC) {
                    com.reverie.paint.ui.theme.Theme.corner((trackWidth / 2).dp)
                } else {
                    (trackWidth / 2).dp
                }
                val capsuleGrow by animateFloatAsState(
                    targetValue = if (isDragging) 1.06f else 1f,
                    animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 480f),
                    label = "capsuleGrow"
                )

                // Track Background (现代专业级内凹轨道：自然负向深度腔体与极简微透发光边框)
                val panelAlpha = vm?.uiOpacity ?: 1f
                val isDark = vm?.isCurrentlyDark() ?: (colors.bg.luminance() < 0.5f)
                val trackBgColor = if (isDark) {
                    Color.Black.copy(alpha = (0.25f * panelAlpha).coerceIn(0.12f, 0.36f))
                } else {
                    Color.Black.copy(alpha = (0.05f * panelAlpha).coerceIn(0.02f, 0.08f))
                }
                val trackBorderColor = if (isDark) {
                    Color.White.copy(alpha = (0.10f * panelAlpha).coerceIn(0.06f, 0.14f))
                } else {
                    Color.Black.copy(alpha = (0.08f * panelAlpha).coerceIn(0.04f, 0.12f))
                }
                // 动量微拉伸：拖拽时沿滑动轴随真实物理速度 (dp/s) 伸长，横向微压缩保持流体体积感
                val dynamicStretch by animateFloatAsState(
                    targetValue = if (isDragging) (dragSpeed * 0.9f).coerceIn(0f, 14f) else 0f,
                    animationSpec = Motion.springSpec(dampingRatio = 0.70f, stiffness = 560f),
                    label = "ind_stretch"
                )

                val knobRestDp = quickSliderKnobRestDp(trackWidth)
                val animatedHeight by animateDpAsState(
                    targetValue = when (sliderStyle) {
                        QuickSliderStyle.PILL_KNOB -> if (isDragging) (knobRestDp + 1.5f + dynamicStretch * 0.55f).dp else knobRestDp.dp
                        QuickSliderStyle.CAPY -> if (isDragging) (8.0f + dynamicStretch * 0.45f).dp else QUICK_SLIDER_CAPY_THUMB_AXIS_DP.dp
                        QuickSliderStyle.PILL_FILL -> 0.dp
                        QuickSliderStyle.CLASSIC -> if (isDragging) (10.0f + dynamicStretch).dp else 3.5.dp
                    },
                    animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 480f),
                    label = "ind_h"
                )
                val animatedWidth by animateDpAsState(
                    targetValue = when (sliderStyle) {
                        QuickSliderStyle.PILL_KNOB -> if (isDragging) {
                            (knobRestDp + 1.5f - dynamicStretch * 0.14f).coerceAtLeast(12f).dp
                        } else {
                            knobRestDp.dp
                        }
                        QuickSliderStyle.CAPY -> {
                            val base = (trackWidth - 3).coerceAtLeast(16).toFloat()
                            if (isDragging) (base + 2f - dynamicStretch * 0.12f).coerceAtLeast(14f).dp else base.dp
                        }
                        QuickSliderStyle.PILL_FILL -> 0.dp
                        QuickSliderStyle.CLASSIC -> if (isDragging) ((trackWidth + 2f) - dynamicStretch * 0.35f).coerceAtLeast(10f).dp else (trackWidth - 2f).dp
                    },
                    animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 480f),
                    label = "ind_w"
                )
                val indicatorWidth = QuickSliderStyle.safeThumbDimension(animatedWidth.value).dp
                val indicatorHeight = QuickSliderStyle.safeThumbDimension(animatedHeight.value).dp
                val indicatorAlpha by animateFloatAsState(
                    targetValue = when {
                        sliderStyle == QuickSliderStyle.CAPY && isDragging -> 0.98f
                        sliderStyle == QuickSliderStyle.CAPY -> 0.92f
                        sliderStyle == QuickSliderStyle.PILL_KNOB && isDragging -> 0.98f
                        sliderStyle == QuickSliderStyle.PILL_KNOB -> 0.90f
                        isDragging -> 0.94f
                        else -> 0.78f
                    },
                    animationSpec = Motion.springSpec(dampingRatio = 0.80f, stiffness = 460f),
                    label = "ind_alpha"
                )

                val endPadding = when (sliderStyle) {
                    QuickSliderStyle.PILL_KNOB -> QUICK_SLIDER_PILL_END_PADDING
                    QuickSliderStyle.CAPY -> QUICK_SLIDER_CAPY_END_PADDING
                    QuickSliderStyle.CLASSIC, QuickSliderStyle.PILL_FILL -> 0.dp
                }
                val endPadPx = with(density) { endPadding.toPx() }
                val travelPx = with(density) {
                    (trackHeight.dp - indicatorHeight - endPadding * 2).coerceAtLeast(1.dp).toPx()
                }
                val indicatorHpx = with(density) { indicatorHeight.toPx() }
                val trackTotalPx = with(density) { trackHeight.dp.toPx() }
                val fillFraction = computeQuickSliderFillFraction(
                    displayFraction = displayFraction,
                    sliderStyle = sliderStyle,
                    endPadPx = endPadPx,
                    travelPx = travelPx,
                    indicatorAxisPx = indicatorHpx,
                    trackTotalPx = trackTotalPx,
                )

                when (sliderStyle) {
                    QuickSliderStyle.CAPY -> {
                        val capyAccent = colors.accent.copy(alpha = (0.42f * panelAlpha).coerceIn(0.18f, 0.55f))
                        val capyNeutralTop = lerp(colors.text, colors.accent, 0.25f)
                        Canvas(
                            modifier = Modifier
                                .width(trackWidth.dp)
                                .fillMaxHeight()
                                .padding(vertical = 2.dp)
                                .graphicsLayer {
                                    scaleX = capsuleGrow
                                    scaleY = 1f
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                                },
                        ) {
                            if (isSizeSlider) {
                                val rMin = 2.dp.toPx()
                                val rMax = (size.width * 0.27f).coerceIn(5.dp.toPx(), 7.5.dp.toPx())
                                val wedge = buildCapyVerticalWedgePath(size.width, size.height, rMin, rMax)
                                drawPath(
                                    path = wedge,
                                    color = if (isDark) {
                                        Color.White.copy(alpha = (0.24f * panelAlpha).coerceIn(0.12f, 0.34f))
                                    } else {
                                        Color.Black.copy(alpha = (0.16f * panelAlpha).coerceIn(0.08f, 0.24f))
                                    },
                                )
                                val activeH = (fillFraction * size.height).coerceIn(0f, size.height)
                                if (activeH > 0.5f) {
                                    clipPath(wedge) {
                                        drawRect(
                                            color = capyAccent,
                                            topLeft = Offset(0f, size.height - activeH),
                                            size = Size(size.width, activeH),
                                        )
                                    }
                                }
                            } else {
                                val barW = (size.width * 0.42f).coerceIn(9.dp.toPx(), 12.dp.toPx())
                                val barLeft = (size.width - barW) * 0.5f
                                val barRadius = barW * 0.5f
                                drawRoundRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            capyNeutralTop.copy(alpha = (if (isDark) 0.56f else 0.50f) * panelAlpha),
                                            capyNeutralTop.copy(alpha = 0.06f * panelAlpha),
                                        ),
                                    ),
                                    topLeft = Offset(barLeft, 0f),
                                    size = Size(barW, size.height),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barRadius, barRadius),
                                )
                                drawRoundRect(
                                    color = colors.text.copy(alpha = 0.10f * panelAlpha),
                                    topLeft = Offset(barLeft, 0f),
                                    size = Size(barW, size.height),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barRadius, barRadius),
                                    style = Stroke(width = 0.5.dp.toPx()),
                                )
                            }
                        }
                    }

                    QuickSliderStyle.PILL_FILL -> {
                        val innerRadius = ((trackWidth - 6).coerceAtLeast(8) / 2f).dp
                        val fillColor = lerp(colors.accent, colors.text, if (isDragging) 0.30f else 0.20f)
                            .copy(alpha = (if (isDragging) 0.96f else 0.86f) * panelAlpha.coerceIn(0.75f, 1f))
                        Box(
                            modifier = Modifier
                                .width(trackWidth.dp)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = capsuleGrow
                                    scaleY = 1f
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                                }
                                .clip(RoundedCornerShape(capsuleRadius))
                                .background(trackBgColor)
                                .border(0.5.dp, trackBorderColor, RoundedCornerShape(capsuleRadius))
                                .padding(QUICK_SLIDER_PILL_END_PADDING),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(innerRadius)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(fillFraction)
                                        .align(Alignment.BottomCenter)
                                        .background(fillColor),
                                )
                            }
                        }
                    }

                    QuickSliderStyle.CLASSIC, QuickSliderStyle.PILL_KNOB -> {
                        Box(
                            modifier = Modifier
                                .width(trackWidth.dp)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = capsuleGrow
                                    scaleY = 1f
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                                }
                                .clip(RoundedCornerShape(capsuleRadius))
                                .background(trackBgColor)
                                .border(
                                    0.5.dp,
                                    trackBorderColor,
                                    RoundedCornerShape(capsuleRadius)
                                )
                        ) {
                            // Active progress fill level
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(fillFraction)
                                    .align(Alignment.BottomCenter)
                                    .background(colors.accent.copy(alpha = (0.24f * panelAlpha).coerceIn(0.10f, 0.28f)))
                            )
                        }
                    }
                }

                if (sliderStyle != QuickSliderStyle.PILL_FILL) {
                    val indicatorShape = RoundedCornerShape(
                        when (sliderStyle) {
                            QuickSliderStyle.PILL_KNOB -> minOf(indicatorWidth, indicatorHeight) / 2
                            QuickSliderStyle.CAPY -> com.reverie.paint.ui.theme.Theme.corner(3.25.dp)
                            else -> indicatorHeight / 2
                        },
                    )
                    val indicatorColor = lerp(
                        colors.text,
                        colors.accent,
                        when (sliderStyle) {
                            QuickSliderStyle.PILL_KNOB -> 0.55f
                            QuickSliderStyle.CAPY -> 0.20f
                            else -> 0.45f
                        },
                    )

                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .graphicsLayer {
                                translationY = -(endPadPx + displayFraction * travelPx)
                            }
                            .width(indicatorWidth)
                            .height(indicatorHeight)
                            .shadow(
                                elevation = if (isDragging) 3.5.dp else 1.5.dp,
                                shape = indicatorShape,
                                spotColor = Color.Black.copy(alpha = 0.22f),
                            )
                            .clip(indicatorShape)
                            .background(indicatorColor.copy(alpha = indicatorAlpha))
                    )
                }

                // Live floating tooltip (Fixed cleanly at Center-Start/Center-End of the slider, no jumping/jittering)
                val isLeftHand = vm?.leftHandMode == true
                val tooltipOffsetPx = with(density) {
                    if (isLeftHand) -(trackWidth + 18).dp.roundToPx() else (trackWidth + 18).dp.roundToPx()
                }
                SliderDragTooltipPopup(
                    visible = isDragging,
                    alignment = if (isLeftHand) Alignment.CenterEnd else Alignment.CenterStart,
                    offset = IntOffset(tooltipOffsetPx, 0),
                    valueText = valueText,
                    previewCircleRadiusPx = previewCircleRadiusPx,
                    popupAlpha = vm?.popupPanelOpacity ?: 0.94f,
                )
            }
        }
    }
}

/**
 * 水平滑动条 (用于悬浮模式停靠在上下边缘时的笔刷大小与不透明度调节)
 */
@Composable
fun ReHorizontalSlider(
    label: String,
    fraction: Float,
    onFraction: (Float) -> Unit,
    onRelease: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
    trackWidth: Int = 175,
    trackHeight: Int = 26,
    title: String = stringResource(R.string.slider_fine_tune),
    iconRes: Int = com.reverie.paint.R.drawable.ic_brush,
    valueText: String,
    previewCircleRadiusPx: Float? = null,
    onStep: ((Boolean) -> Unit)? = null,
    quickChips: List<Pair<String, () -> Unit>> = emptyList(),
    presets: List<Double?> = emptyList(),
    onSelectPreset: ((Double) -> Unit)? = null,
    onSavePreset: ((Int) -> Unit)? = null,
    onDeletePreset: ((Int) -> Unit)? = null,
    formatPreset: (Double) -> String = { "${it.toInt()}" },
    vm: PaintViewModel? = null,
    hazeState: HazeState? = null,
) {
    val colors = Theme.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var isDragging by remember { mutableStateOf(false) }
    val fractionAnim = remember { Animatable(fraction.coerceIn(0f, 1f)) }
    LaunchedEffect(fraction) {
        if (!isDragging) {
            val target = fraction.coerceIn(0f, 1f)
            if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                fractionAnim.snapTo(target)
            } else {
                fractionAnim.animateTo(
                    target,
                    Motion.springSpec(dampingRatio = 0.88f, stiffness = 620f),
                )
            }
        }
    }
    val displayFraction = fractionAnim.value.coerceIn(0f, 1f)
    var trackPx by remember { mutableIntStateOf(1) }
    var showPopup by remember { mutableStateOf(false) }
    var lastHapticStep by remember { mutableIntStateOf((fraction * 100).toInt()) }
    var dragSpeed by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isDragging) {
        if (!isDragging) {
            dragSpeed = 0f
            return@LaunchedEffect
        }
        while (true) {
            kotlinx.coroutines.delay(16)
            dragSpeed *= 0.82f
            if (dragSpeed < 0.05f) dragSpeed = 0f
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = colors.subText,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(4.dp))
        }

        Box(
            modifier = Modifier.width(trackWidth.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (showPopup && onStep != null) {
                SliderFineTunePopup(
                    title = title,
                    iconRes = iconRes,
                    valueText = valueText,
                    fraction = displayFraction,
                    onFraction = { frac ->
                        scope.launch { fractionAnim.snapTo(frac.coerceIn(0f, 1f)) }
                        onFraction(frac)
                    },
                    onStep = onStep,
                    quickChips = quickChips,
                    presets = presets,
                    onSelectPreset = { p -> onSelectPreset?.invoke(p) },
                    onSavePreset = { idx -> onSavePreset?.invoke(idx) },
                    onDeletePreset = { idx -> onDeletePreset?.invoke(idx) },
                    formatPreset = formatPreset,
                    vm = vm,
                    hazeState = hazeState,
                    onDismiss = { showPopup = false },
                )
            }

            val sliderStyle = vm?.quickSliderStyle ?: QuickSliderStyle.CLASSIC
            val isSizeSlider = previewCircleRadiusPx != null
            Box(
                modifier = Modifier
                    .width(trackWidth.dp)
                    .height((trackHeight + 6).dp)
                    .onSizeChanged { trackPx = it.width }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showPopup = !showPopup
                            }
                        )
                    }
                    .pointerInput(sliderStyle, trackHeight) {
                        var lastEventMs = 0L
                        detectDragGestures(
                            onDragStart = {
                                isDragging = true
                                dragSpeed = 0f
                                lastEventMs = android.os.SystemClock.uptimeMillis()
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                                onDragEnd = {
                                    isDragging = false
                                    dragSpeed = 0f
                                    onRelease?.invoke(fractionAnim.value)
                                },
                                onDragCancel = {
                                    isDragging = false
                                    dragSpeed = 0f
                                    onRelease?.invoke(fractionAnim.value)
                                }
                            ) { change, dragAmount ->
                                val nowMs = android.os.SystemClock.uptimeMillis()
                                val dtSec = ((nowMs - lastEventMs).coerceIn(4L, 64L)) / 1000f
                                lastEventMs = nowMs
                                val velDpPerSec = (kotlin.math.abs(dragAmount.x) / density.density) / dtSec
                                val normSpeed = ((velDpPerSec - 60f) / 45f).coerceIn(0f, 16f)
                                dragSpeed = maxOf(dragSpeed * 0.7f, normSpeed)
                                val value = mapQuickSliderDragFraction(
                                    touchPx = change.position.x,
                                    trackPx = trackPx,
                                    crossTrackDp = trackHeight,
                                    sliderStyle = sliderStyle,
                                    invert = false,
                                    density = density,
                                )
                                scope.launch { fractionAnim.snapTo(value) }
                                onFraction(value)
                            val curStep = (value * 50).toInt()
                            if (curStep != lastHapticStep) {
                                lastHapticStep = curStep
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            change.consume()
                        }
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                val capsuleRadius = if (sliderStyle == QuickSliderStyle.CLASSIC) {
                    com.reverie.paint.ui.theme.Theme.corner((trackHeight / 2).dp)
                } else {
                    (trackHeight / 2).dp
                }
                val capsuleGrow by animateFloatAsState(
                    targetValue = if (isDragging) 1.06f else 1f,
                    animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 480f),
                    label = "capsuleGrowH"
                )

                val panelAlpha = vm?.uiOpacity ?: 1f
                val isDark = vm?.isCurrentlyDark() ?: (colors.bg.luminance() < 0.5f)
                val trackBgColor = if (isDark) {
                    Color.Black.copy(alpha = (0.25f * panelAlpha).coerceIn(0.12f, 0.36f))
                } else {
                    Color.Black.copy(alpha = (0.05f * panelAlpha).coerceIn(0.02f, 0.08f))
                }
                val trackBorderColor = if (isDark) {
                    Color.White.copy(alpha = (0.10f * panelAlpha).coerceIn(0.06f, 0.14f))
                } else {
                    Color.Black.copy(alpha = (0.08f * panelAlpha).coerceIn(0.04f, 0.12f))
                }
                // 动量微拉伸：拖拽时沿水平轴随真实物理速度 (dp/s) 伸长，纵向微压缩保持流体体积感
                val dynamicStretch by animateFloatAsState(
                    targetValue = if (isDragging) (dragSpeed * 0.9f).coerceIn(0f, 14f) else 0f,
                    animationSpec = Motion.springSpec(dampingRatio = 0.70f, stiffness = 560f),
                    label = "ind_stretch_h"
                )

                val knobRestDp = quickSliderKnobRestDp(trackHeight)
                val animatedWidth by animateDpAsState(
                    targetValue = when (sliderStyle) {
                        QuickSliderStyle.PILL_KNOB -> if (isDragging) (knobRestDp + 1.5f + dynamicStretch * 0.55f).dp else knobRestDp.dp
                        QuickSliderStyle.CAPY -> if (isDragging) (8.0f + dynamicStretch * 0.45f).dp else QUICK_SLIDER_CAPY_THUMB_AXIS_DP.dp
                        QuickSliderStyle.PILL_FILL -> 0.dp
                        QuickSliderStyle.CLASSIC -> if (isDragging) (10.0f + dynamicStretch).dp else 3.5.dp
                    },
                    animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 480f),
                    label = "ind_w_h"
                )
                val animatedHeight by animateDpAsState(
                    targetValue = when (sliderStyle) {
                        QuickSliderStyle.PILL_KNOB -> if (isDragging) {
                            (knobRestDp + 1.5f - dynamicStretch * 0.14f).coerceAtLeast(12f).dp
                        } else {
                            knobRestDp.dp
                        }
                        QuickSliderStyle.CAPY -> {
                            val base = (trackHeight - 3).coerceAtLeast(16).toFloat()
                            if (isDragging) (base + 2f - dynamicStretch * 0.12f).coerceAtLeast(14f).dp else base.dp
                        }
                        QuickSliderStyle.PILL_FILL -> 0.dp
                        QuickSliderStyle.CLASSIC -> if (isDragging) ((trackHeight + 2f) - dynamicStretch * 0.35f).coerceAtLeast(10f).dp else (trackHeight - 2f).dp
                    },
                    animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 480f),
                    label = "ind_h_h"
                )
                val indicatorWidth = QuickSliderStyle.safeThumbDimension(animatedWidth.value).dp
                val indicatorHeight = QuickSliderStyle.safeThumbDimension(animatedHeight.value).dp
                val indicatorAlpha by animateFloatAsState(
                    targetValue = when {
                        sliderStyle == QuickSliderStyle.CAPY && isDragging -> 0.98f
                        sliderStyle == QuickSliderStyle.CAPY -> 0.92f
                        sliderStyle == QuickSliderStyle.PILL_KNOB && isDragging -> 0.98f
                        sliderStyle == QuickSliderStyle.PILL_KNOB -> 0.90f
                        isDragging -> 0.94f
                        else -> 0.78f
                    },
                    animationSpec = Motion.springSpec(dampingRatio = 0.80f, stiffness = 460f),
                    label = "ind_alpha_h"
                )

                val endPadding = when (sliderStyle) {
                    QuickSliderStyle.PILL_KNOB -> QUICK_SLIDER_PILL_END_PADDING
                    QuickSliderStyle.CAPY -> QUICK_SLIDER_CAPY_END_PADDING
                    QuickSliderStyle.CLASSIC, QuickSliderStyle.PILL_FILL -> 0.dp
                }
                val endPadPx = with(density) { endPadding.toPx() }
                val travelPx = with(density) {
                    (trackWidth.dp - indicatorWidth - endPadding * 2).coerceAtLeast(1.dp).toPx()
                }
                val indicatorWpx = with(density) { indicatorWidth.toPx() }
                val trackTotalPx = with(density) { trackWidth.dp.toPx() }
                val fillFraction = computeQuickSliderFillFraction(
                    displayFraction = displayFraction,
                    sliderStyle = sliderStyle,
                    endPadPx = endPadPx,
                    travelPx = travelPx,
                    indicatorAxisPx = indicatorWpx,
                    trackTotalPx = trackTotalPx,
                )

                when (sliderStyle) {
                    QuickSliderStyle.CAPY -> {
                        val capyAccent = colors.accent.copy(alpha = (0.42f * panelAlpha).coerceIn(0.18f, 0.55f))
                        val capyNeutralTop = lerp(colors.text, colors.accent, 0.25f)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(trackHeight.dp)
                                .padding(horizontal = 2.dp)
                                .graphicsLayer {
                                    scaleY = capsuleGrow
                                    scaleX = 1f
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                                },
                        ) {
                            if (isSizeSlider) {
                                val rMin = 2.dp.toPx()
                                val rMax = (size.height * 0.27f).coerceIn(5.dp.toPx(), 7.5.dp.toPx())
                                val wedge = buildCapyHorizontalWedgePath(size.width, size.height, rMin, rMax)
                                drawPath(
                                    path = wedge,
                                    color = if (isDark) {
                                        Color.White.copy(alpha = (0.24f * panelAlpha).coerceIn(0.12f, 0.34f))
                                    } else {
                                        Color.Black.copy(alpha = (0.16f * panelAlpha).coerceIn(0.08f, 0.24f))
                                    },
                                )
                                val activeW = (fillFraction * size.width).coerceIn(0f, size.width)
                                if (activeW > 0.5f) {
                                    clipPath(wedge) {
                                        drawRect(
                                            color = capyAccent,
                                            topLeft = Offset.Zero,
                                            size = Size(activeW, size.height),
                                        )
                                    }
                                }
                            } else {
                                val barH = (size.height * 0.42f).coerceIn(9.dp.toPx(), 12.dp.toPx())
                                val barTop = (size.height - barH) * 0.5f
                                val barRadius = barH * 0.5f
                                drawRoundRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            capyNeutralTop.copy(alpha = 0.06f * panelAlpha),
                                            capyNeutralTop.copy(alpha = (if (isDark) 0.56f else 0.50f) * panelAlpha),
                                        ),
                                    ),
                                    topLeft = Offset(0f, barTop),
                                    size = Size(size.width, barH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barRadius, barRadius),
                                )
                                drawRoundRect(
                                    color = colors.text.copy(alpha = 0.10f * panelAlpha),
                                    topLeft = Offset(0f, barTop),
                                    size = Size(size.width, barH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barRadius, barRadius),
                                    style = Stroke(width = 0.5.dp.toPx()),
                                )
                            }
                        }
                    }

                    QuickSliderStyle.PILL_FILL -> {
                        val innerRadius = ((trackHeight - 6).coerceAtLeast(8) / 2f).dp
                        val fillColor = lerp(colors.accent, colors.text, if (isDragging) 0.30f else 0.20f)
                            .copy(alpha = (if (isDragging) 0.96f else 0.86f) * panelAlpha.coerceIn(0.75f, 1f))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(trackHeight.dp)
                                .graphicsLayer {
                                    scaleY = capsuleGrow
                                    scaleX = 1f
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                                }
                                .clip(RoundedCornerShape(capsuleRadius))
                                .background(trackBgColor)
                                .border(0.5.dp, trackBorderColor, RoundedCornerShape(capsuleRadius))
                                .padding(QUICK_SLIDER_PILL_END_PADDING),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(innerRadius)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(fillFraction)
                                        .align(Alignment.CenterStart)
                                        .background(fillColor),
                                )
                            }
                        }
                    }

                    QuickSliderStyle.CLASSIC, QuickSliderStyle.PILL_KNOB -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(trackHeight.dp)
                                .graphicsLayer {
                                    scaleY = capsuleGrow
                                    scaleX = 1f
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                                }
                                .clip(RoundedCornerShape(capsuleRadius))
                                .background(trackBgColor)
                                .border(
                                    0.5.dp,
                                    trackBorderColor,
                                    RoundedCornerShape(capsuleRadius)
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(fillFraction)
                                    .align(Alignment.CenterStart)
                                    .background(colors.accent.copy(alpha = (0.24f * panelAlpha).coerceIn(0.10f, 0.28f)))
                            )
                        }
                    }
                }

                if (sliderStyle != QuickSliderStyle.PILL_FILL) {
                    val indicatorShape = RoundedCornerShape(
                        when (sliderStyle) {
                            QuickSliderStyle.PILL_KNOB -> minOf(indicatorWidth, indicatorHeight) / 2
                            QuickSliderStyle.CAPY -> com.reverie.paint.ui.theme.Theme.corner(3.25.dp)
                            else -> indicatorWidth / 2
                        },
                    )
                    val indicatorColor = lerp(
                        colors.text,
                        colors.accent,
                        when (sliderStyle) {
                            QuickSliderStyle.PILL_KNOB -> 0.55f
                            QuickSliderStyle.CAPY -> 0.20f
                            else -> 0.45f
                        },
                    )

                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .graphicsLayer {
                                translationX = endPadPx + displayFraction * travelPx
                            }
                            .width(indicatorWidth)
                            .height(indicatorHeight)
                            .shadow(
                                elevation = if (isDragging) 3.5.dp else 1.5.dp,
                                shape = indicatorShape,
                                spotColor = Color.Black.copy(alpha = 0.22f),
                            )
                            .clip(indicatorShape)
                            .background(indicatorColor.copy(alpha = indicatorAlpha))
                    )
                }

                val tooltipOffsetYPx = with(density) { -(trackHeight + 28).dp.roundToPx() }
                SliderDragTooltipPopup(
                    visible = isDragging,
                    alignment = Alignment.TopCenter,
                    offset = IntOffset(0, tooltipOffsetYPx),
                    valueText = valueText,
                    previewCircleRadiusPx = previewCircleRadiusPx,
                    popupAlpha = vm?.popupPanelOpacity ?: 0.94f,
                )
            }
        }
    }
}

/** 滑块拖拽时的悬浮数值与笔刷尺寸预览气泡（支持进入/退出动效及动效速度开关）。 */
@Composable
private fun SliderDragTooltipPopup(
    visible: Boolean,
    alignment: Alignment,
    offset: IntOffset,
    valueText: String,
    previewCircleRadiusPx: Float?,
    popupAlpha: Float,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    val visibleState = remember { MutableTransitionState(false) }
    LaunchedEffect(visible) {
        visibleState.targetState = visible
    }
    if (!visibleState.currentState && !visibleState.targetState) {
        return
    }

    Popup(
        alignment = alignment,
        offset = offset,
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                EnterTransition.None
            } else {
                fadeIn(Motion.exitTween(110)) + scaleIn(Motion.popupSpring(), initialScale = 0.88f)
            },
            exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                ExitTransition.None
            } else {
                fadeOut(Motion.popupExitSpec()) + scaleOut(Motion.popupExitSpec(), targetScale = 0.88f)
            },
        ) {
            val tooltipShape = RoundedCornerShape(Theme.corners.sm)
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

// ---------- horizontal slider (panels) ----------
@Composable
fun ReSlider(
    value: Float,
    onValue: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    height: Int = 20,
    onRelease: (() -> Unit)? = null,
) {
    val colors = Theme.current
    val rangeSpan = maxOf(0.0001f, valueRange.endInclusive - valueRange.start)
    val currentOnValue by rememberUpdatedState { frac: Float ->
        onValue(valueRange.start + frac * rangeSpan)
    }
    val currentOnRelease by rememberUpdatedState(onRelease)
    val scope = rememberCoroutineScope()
    var isHolding by remember { mutableStateOf(false) }
    var interacting by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        if ((isHolding || interacting) && enabled) 1.22f else 1f,
        Motion.springSpec(dampingRatio = 0.82f, stiffness = 520f),
        label = "sliderThumbScale",
    )
    val trackScaleY by animateFloatAsState(
        if (interacting && enabled) 1.08f else 1f,
        Motion.springSpec(dampingRatio = 0.85f, stiffness = 500f),
        label = "sliderTrackScaleY",
    )
    val glowAlpha by animateFloatAsState(
        if ((isHolding || interacting) && enabled) 0.24f else 0f,
        Motion.springSpec(dampingRatio = 0.85f, stiffness = 480f),
        label = "sliderGlow",
    )

    val density = LocalDensity.current
    val thumbW = with(density) { 4.dp.toPx() }
    val pad = thumbW / 2f + with(density) { 2.dp.toPx() }

    val normalizedVal = ((value - valueRange.start) / rangeSpan).coerceIn(0f, 1f)
    val fractionAnim = remember { Animatable(normalizedVal) }
    LaunchedEffect(normalizedVal) {
        if (!interacting) {
            if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                fractionAnim.snapTo(normalizedVal)
            } else {
                fractionAnim.animateTo(
                    normalizedVal,
                    Motion.springSpec(dampingRatio = 0.94f, stiffness = 780f),
                )
            }
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    // 支持与纵向滚动容器（LazyColumn/verticalScroll）完美协作的手势识别器：
                    // 1. 触摸按下不立即修改数值，防页面滚动时手指落点误触改值
                    // 2. 纵向位移优先判定为容器滚动，主动放弃并让渡事件
                    // 3. 横向位移超过 touchSlop 且占优时，才消费事件并开始拖动滑块
                    // 4. 原地轻点（Tap）直接定位并触发 onRelease
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w0 = size.width.toFloat()
                        if (w0 <= 0f) return@awaitEachGesture

                        val span = maxOf(1f, w0 - 2 * pad)
                        val touchSlop = viewConfiguration.touchSlop
                        var isDragging = false
                        var isScrollingVertically = false
                        isHolding = true

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) {
                                    // 手指抬起 (Up)
                                    if (!isScrollingVertically) {
                                        if (!isDragging) {
                                            // 原地点击滑块
                                            val tapVal = ((change.position.x - pad) / span).coerceIn(0f, 1f)
                                            currentOnValue(tapVal)
                                        }
                                        currentOnRelease?.invoke()
                                    }
                                    break
                                }

                                if (isScrollingVertically) {
                                    // 判定为列表滚动，不拦截、不改值
                                    break
                                }

                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                val absDx = kotlin.math.abs(dx)
                                val absDy = kotlin.math.abs(dy)

                                if (!isDragging) {
                                    if (absDy > touchSlop && absDy > absDx) {
                                        // 纵向滚动优先，退出手势让渡给外层可滚动容器
                                        isScrollingVertically = true
                                        isHolding = false
                                        break
                                    } else if (absDx > touchSlop && absDx >= absDy) {
                                        // 横向拖拽生效
                                        isDragging = true
                                        interacting = true
                                    }
                                }

                                if (isDragging) {
                                    change.consume()
                                    val curVal = ((change.position.x - pad) / span).coerceIn(0f, 1f)
                                    scope.launch { fractionAnim.snapTo(curVal) }
                                    currentOnValue(curVal)
                                }
                            }
                        } finally {
                            interacting = false
                            isHolding = false
                        }
                    }
                },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val cy = h / 2f
            val currentFraction = fractionAnim.value.coerceIn(0f, 1f)

            val minTrackH = minOf(6.dp.toPx(), h)
            val baseTrackH = (height * 0.65f).dp.toPx().coerceIn(minTrackH, maxOf(minTrackH, h))
            val trackH = (baseTrackH * trackScaleY).coerceAtMost(h)
            val trackCorner = androidx.compose.ui.geometry.CornerRadius(trackH / 2f, trackH / 2f)

            val thumbH = (trackH + 4.dp.toPx()).coerceAtMost(h)
            val currentThumbH = thumbH * thumbScale
            val currentThumbW = thumbW * thumbScale
            val thumbCorner = androidx.compose.ui.geometry.CornerRadius(currentThumbW / 2f, currentThumbW / 2f)

            val span = maxOf(1f, w - 2 * pad)
            val thumbX = pad + currentFraction * span
            val gap = 4.dp.toPx()

            val trackBgColor = if (enabled) colors.panelHi else colors.panelHi.copy(alpha = 0.5f)
            val activeColor = if (enabled) colors.accent else colors.subText.copy(alpha = 0.4f)
            val thumbColor = if (enabled) colors.accent else colors.subText.copy(alpha = 0.5f)

            // 1. 完整背景轨道 (未激活部分: panelHi 高表面色，与莫兰迪底色层次分明)
            drawRoundRect(
                color = trackBgColor,
                topLeft = Offset(0f, cy - trackH / 2f),
                size = androidx.compose.ui.geometry.Size(w, trackH),
                cornerRadius = trackCorner,
            )

            // 2. 激活轨道 (走过部分，留出 gap 与滑块微间隙)
            val activeEnd = maxOf(0f, thumbX - gap)
            if (activeEnd > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = androidx.compose.ui.geometry.Size(activeEnd, trackH),
                    cornerRadius = trackCorner,
                )
            }

            // 3. 拖拽时呼吸外光晕
            if (glowAlpha > 0.01f && enabled) {
                drawCircle(
                    color = activeColor.copy(alpha = glowAlpha),
                    radius = currentThumbH * 0.8f,
                    center = Offset(thumbX, cy),
                )
            }

            // 4. MD3 垂直圆角指示线滑块
            drawRoundRect(
                color = thumbColor,
                topLeft = Offset(thumbX - currentThumbW / 2f, cy - currentThumbH / 2f),
                size = androidx.compose.ui.geometry.Size(currentThumbW, currentThumbH),
                cornerRadius = thumbCorner,
            )
        }
    }
}

// ---------- toggle switch ----------
@Composable
fun ReSwitch(
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = Theme.current
    val view = LocalView.current
    val isDark = colors.bg.luminance() < 0.5f

    val latestChecked by rememberUpdatedState(checked)
    val latestOnChecked by rememberUpdatedState(onChecked)

    var isHolding by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableStateOf<Float?>(null) }

    val visualTarget = dragProgress ?: if (checked) 1f else 0f
    val thumbProgress by animateFloatAsState(
        targetValue = visualTarget,
        animationSpec = if (dragProgress != null) {
            Motion.springSpec(dampingRatio = 1f, stiffness = 2400f)
        } else {
            Motion.springSpec(dampingRatio = 0.68f, stiffness = 520f)
        },
        label = "switchThumb",
    )
    val holdStretch by animateFloatAsState(
        targetValue = if (isHolding && enabled) 1f else 0f,
        animationSpec = Motion.springSpec(dampingRatio = 0.65f, stiffness = 520f),
        label = "switchHoldStretch",
    )
    val trackScale by animateFloatAsState(
        targetValue = if (isHolding && enabled) 1.04f else 1f,
        animationSpec = Motion.springSpec(dampingRatio = 0.68f, stiffness = 520f),
        label = "switchTrackScale",
    )

    val effectiveOn = (dragProgress?.let { it >= 0.5f } ?: checked)
    val trackColor by animateColorAsState(
        if (effectiveOn) colors.accent else colors.panelHi,
        Motion.colorSpec(),
        label = "switchTrackColor",
    )
    val thumbColor by animateColorAsState(
        if (effectiveOn) colors.onAccent else colors.subText,
        Motion.colorSpec(),
        label = "switchThumbColor",
    )
    val switchShape = Theme.cornerShape(14.dp)

    Box(
        modifier =
            modifier
                .graphicsLayer {
                    alpha = if (enabled) 1f else 0.4f
                    scaleX = trackScale
                    scaleY = trackScale
                }
                .size(48.dp, 28.dp)
                .clip(switchShape)
                .background(trackColor)
                .then(
                    if (!effectiveOn) {
                        Modifier.border(1.dp, colors.hairline, switchShape)
                    } else {
                        Modifier
                    },
                )
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val touchSlop = viewConfiguration.touchSlop
                        val travelPx = 20.dp.toPx()
                        val startProgress = if (latestChecked) 1f else 0f
                        var dragging = false
                        var scrollingVertically = false
                        var lastHalf = latestChecked
                        isHolding = true

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!scrollingVertically) {
                                        change.consume()
                                        val nextChecked = if (dragging) {
                                            (dragProgress ?: startProgress) >= 0.5f
                                        } else {
                                            !latestChecked
                                        }
                                        if (nextChecked != latestChecked) {
                                            if (!dragging) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            }
                                            latestOnChecked(nextChecked)
                                        }
                                    }
                                    break
                                }

                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                val absDx = kotlin.math.abs(dx)
                                val absDy = kotlin.math.abs(dy)

                                if (!dragging) {
                                    if (absDy > touchSlop && absDy > absDx) {
                                        scrollingVertically = true
                                        isHolding = false
                                        break
                                    } else if (absDx > touchSlop * 0.6f && absDx >= absDy) {
                                        dragging = true
                                    }
                                }

                                if (dragging) {
                                    change.consume()
                                    val p = (startProgress + dx / travelPx).coerceIn(0f, 1f)
                                    dragProgress = p
                                    val half = p >= 0.5f
                                    if (half != lastHalf) {
                                        lastHalf = half
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                            }
                        } finally {
                            dragProgress = null
                            isHolding = false
                        }
                    }
                }
                .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val baseSizePx = with(density) { 22.dp.toPx() }
        val travelSpanPx = with(density) { 20.dp.toPx() }
        val flightStretch = sin(thumbProgress.coerceIn(0f, 1f) * PI).toFloat()
        val extraWidthPx = with(density) { 5.dp.toPx() } * maxOf(holdStretch, flightStretch * 0.7f)
        val thumbW = with(density) { (baseSizePx + extraWidthPx).toDp() }
        val offsetPx = thumbProgress.coerceIn(0f, 1f) * (travelSpanPx - extraWidthPx)

        val thumbShape = Theme.cornerShape(11.dp)

        Box(
            Modifier
                .offset { IntOffset(offsetPx.roundToInt(), 0) }
                .size(width = thumbW, height = 22.dp)
                .shadow(
                    elevation = if (isHolding) 4.dp else 2.dp,
                    shape = thumbShape,
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.32f else 0.16f),
                )
                .clip(thumbShape)
                .background(thumbColor),
        )
    }
}

// ---------- color dot / swatch ----------
@Composable
fun ReColorDot(
    color: Color,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    size: Int = 40,
) {
    val colors = Theme.current
    val dotInteraction = remember { MutableInteractionSource() }
    val selectedScale by animateFloatAsState(if (selected) 1.06f else 1f, Motion.springSnap, label = "dotSel")
    Box(
        modifier =
            modifier
                .size(size.dp)
                .scale(selectedScale)
                .pressScale(dotInteraction, pressedScale = 0.88f)
                .clip(Theme.cornerShape((size / 4).dp))
                .liquidHighlight(dotInteraction, Color.White, radius = (size * 0.7f).dp)
                .background(if (selected) colors.accentHi else Color.Transparent)
                .clickable(interactionSource = dotInteraction, indication = null) { onTap() }
                .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().clip(Theme.cornerShape(((size - 6) / 4).dp)).background(color),
        )
    }
}

// ---------- section title inside a panel ----------
@Composable
fun ReSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        color = Theme.current.subText,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier.padding(top = 10.dp, bottom = 4.dp),
    )
}

// ---------- bottom-sheet panel with full-screen scrim ----------
@Composable
fun RePanel(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    opacity: Float = 0.95f,
    visible: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = Theme.current
    var dismissRequested by remember { mutableStateOf(false) }
    val visibleState = remember { MutableTransitionState(false) }

    LaunchedEffect(visible) {
        if (visible) dismissRequested = false
        visibleState.targetState = visible
    }

    LaunchedEffect(visibleState.currentState, visibleState.targetState, dismissRequested) {
        if (dismissRequested && !visibleState.currentState && !visibleState.targetState) {
            onClose()
        }
    }

    val requestClose = {
        if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
            onClose()
        } else {
            dismissRequested = true
            visibleState.targetState = false
        }
    }

    if (!visibleState.currentState && !visibleState.targetState && !visible) {
        return
    }

    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) EnterTransition.None else fadeIn(Motion.exitTween(180)),
            exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) ExitTransition.None else fadeOut(Motion.exitTween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .noRippleClickable { requestClose() },
            )
        }

        AnimatedVisibility(
            visibleState = visibleState,
            enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                EnterTransition.None
            } else {
                slideInVertically(initialOffsetY = { it }, animationSpec = Motion.enterSpring())
            },
            exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                ExitTransition.None
            } else {
                slideOutVertically(targetOffsetY = { it }, animationSpec = Motion.exitTween(200))
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val panelShape = RoundedCornerShape(topStart = Theme.corners.dialog, topEnd = Theme.corners.dialog)
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(panelShape)
                        .background(
                            color = colors.panel.copy(alpha = opacity),
                            shape = panelShape,
                        ).padding(bottom = 12.dp)
                        .clickable(enabled = false) {}, // consume clicks inside panel
            ) {
                // drag handle
                Box(
                    Modifier
                        .padding(top = 8.dp, bottom = 2.dp)
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(Theme.cornerShape(2.dp))
                        .background(colors.hairline),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title,
                        color = colors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    ReIconButton(
                        icon = com.reverie.paint.R.drawable.ic_x,
                        desc = stringResource(R.string.common_close),
                        onTap = requestClose,
                    )
                }
                content()
            }
        }
    }
}

// ---------- small labeled value row (settings style) ----------
@Composable
fun ReSettingRow(
    label: String,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    val colors = Theme.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = colors.text, fontSize = 14.sp)
        trailing()
    }
}

// ---------- generic chip (preset selection) ----------
@Composable
fun ReChip(
    text: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val shape = Theme.cornerShape(9.dp)
    Box(
        modifier =
            modifier
                .pressScale(interaction, pressedScale = 0.93f)
                .liquidLean(interaction, maxOffset = 3.dp)
                .clip(shape)
                .liquidHighlight(interaction, color = if (selected) colors.accent else Color.Unspecified, radius = 26.dp)
                .background(colors.panelHi)
                .then(if (selected) Modifier.border(1.dp, colors.accent.copy(alpha = 0.55f), shape).liquidSheen(trigger = selected) else Modifier)
                .clickable(interactionSource = interaction, indication = null) { onTap() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) colors.accent else colors.text,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------- glass text button (dialog actions) ----------
/**
 * 对话框文字按钮：玻璃胶囊 + 按压光效。替换全部 material3 TextButton/Button。
 * - 默认幽灵态：panelHi 半透玻璃底 + glassBorder，文字色由调用点传入保留原语义
 * - primary=true：accent 实心胶囊（主操作）
 * - containerColor/contentColor 可覆盖（危险操作红底等）
 */
@Composable
fun ReTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    primary: Boolean = false,
    containerColor: Color? = null,
    contentColor: Color? = null,
    textColor: Color = Theme.current.accent,
    fontSize: androidx.compose.ui.unit.TextUnit = 14.sp,
    fontWeight: FontWeight? = FontWeight.Medium,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(Theme.corners.card),
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val bg = when {
        containerColor != null -> containerColor
        primary -> colors.accent
        else -> colors.panelHi.copy(alpha = if (enabled) 0.55f else 0.3f)
    }
    val fg = when {
        contentColor != null -> contentColor
        primary -> colors.onAccent
        else -> textColor
    }
    Box(
        modifier =
            modifier
                .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
                .pressScale(interaction, pressedScale = 0.94f)
                .clip(shape)
                .liquidHighlight(
                    interaction,
                    color = if (primary || containerColor != null) Color.White else Color.Unspecified,
                    radius = 30.dp,
                )
                .background(bg)
                .then(if (!primary && containerColor == null && enabled) Modifier.glassBorder(shape) else Modifier)
                .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onClick() }
                .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text,
                color = fg,
                fontSize = fontSize,
                fontWeight = fontWeight,
            )
        }
    }
}

// ---------- floating action button (glass circle) ----------
/** 圆形玻璃 FAB：accent 实心 + 高光缘 + pressGrow 光效，替换 material3 FloatingActionButton */
@Composable
fun ReFab(
    icon: Int,
    desc: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    sizeDp: androidx.compose.ui.unit.Dp = 56.dp,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .pressGrow(interaction, growFraction = 0.06f)
                .size(sizeDp)
                .shadow(12.dp, CircleShape, spotColor = Color.Black.copy(alpha = 0.35f))
                .clip(CircleShape)
                .liquidHighlight(interaction, Color.White, radius = sizeDp * 0.7f)
                .background(colors.accent)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                .clickable(interactionSource = interaction, indication = null) { onTap() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = desc,
            tint = colors.onAccent,
            modifier = Modifier.size(22.dp),
        )
    }
}

// ---------- modal text field (replaces the ad-hoc text dialog) ----------
@Composable
fun ReTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions =
        androidx.compose.foundation.text.KeyboardOptions.Default,
    maxLines: Int = 1,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = Theme.current
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = maxLines == 1,
        maxLines = maxLines,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        trailingIcon = trailingIcon,
        shape = RoundedCornerShape(Theme.corners.md),
        placeholder = { Text(placeholder, color = colors.subText) },
        colors =
            androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.hairline,
                focusedContainerColor = colors.panel,
                unfocusedContainerColor = colors.panel,
                cursorColor = colors.accent,
                focusedTextColor = colors.text,
                unfocusedTextColor = colors.text,
            ),
        modifier = modifier.fillMaxWidth(),
    )
}

// ---------- menu item (dropdown style panels) ----------
@Composable
fun ReMenuItem(
    @DrawableRes icon: Int,
    label: String,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    iconColor: Color = Theme.current.icon,
    textColor: Color = Theme.current.text,
) {
    val colors = Theme.current
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val cardBg by animateColorAsState(
        targetValue = if (isPressed) colors.panelHi.copy(alpha = 0.95f) else colors.panelHi.copy(alpha = 0.6f),
        animationSpec = Motion.colorSpec(),
        label = "reMenuItemBg",
    )
    val animatedIconTint by animateColorAsState(
        targetValue = if (isPressed) colors.accent else iconColor,
        animationSpec = Motion.colorSpec(),
        label = "reMenuItemIcon",
    )
    val animatedTextColor by animateColorAsState(
        targetValue = if (isPressed) colors.accent else textColor,
        animationSpec = Motion.colorSpec(),
        label = "reMenuItemText",
    )

    Column(
        modifier = modifier
            .pressScale(interaction, pressedScale = 0.93f)
            .liquidLean(interaction, maxOffset = 3.dp)
            .clip(Theme.cornerShape(10.dp))
            .liquidHighlight(interaction, Color.Unspecified, radius = 30.dp)
            .background(cardBg)
            .clickable(interactionSource = interaction, indication = null) { onTap() }
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = animatedIconTint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            color = animatedTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

// ---------- Pin Button & Drag Handle for Floating Companion Panels ----------

@Composable
fun PinButton(
    isPinned: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(Theme.cornerShape(5.dp))
            .background(if (isPinned) colors.accent.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(12.dp)) {
            val tint = if (isPinned) colors.accent else colors.subText
            val path = Path().apply {
                moveTo(size.width * 0.3f, 0f)
                lineTo(size.width * 0.7f, 0f)
                lineTo(size.width * 0.6f, size.height * 0.45f)
                lineTo(size.width * 0.85f, size.height * 0.55f)
                lineTo(size.width * 0.55f, size.height * 0.55f)
                lineTo(size.width * 0.5f, size.height)
                lineTo(size.width * 0.45f, size.height * 0.55f)
                lineTo(size.width * 0.15f, size.height * 0.55f)
                lineTo(size.width * 0.4f, size.height * 0.45f)
                close()
            }
            drawPath(path, color = tint)
        }
    }
}

@Composable
fun DragPillHandle(
    onDrag: (Offset) -> Unit,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val colors = Theme.current
    Box(
        modifier = modifier
            .size(DragGripSpec.PILL_WIDTH_DP.dp, DragGripSpec.PILL_HEIGHT_DP.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { onDragStart() },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp, 3.5.dp)
                .clip(CircleShape)
                .background(colors.subText.copy(alpha = 0.45f))
        )
    }
}

@Composable
fun PanelCloseButton(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "✕",
            color = colors.subText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** 50% 避让唯一的过渡规格：进入/离开均 70ms，避免两套动画相位差。 */
private val EvadeEnterSpec = tween<Float>(durationMillis = 70, easing = FastOutSlowInEasing)
private val EvadeExitSpec = tween<Float>(durationMillis = 70, easing = FastOutLinearInEasing)

/**
 * 把面板的 root 实测边界登记到 [PaintViewModel.panelOcclusion]。
 *
 * ownerToken 只在 Modifier.Node 生命周期内申请与清除, 调用点不得传入, 避免父组件
 * 每次重组都换 token。必须挂在面板最外层视觉容器上, 且在 `.shadow` / `.clip` /
 * `.background` / `.hazeChild` 之前, 保证 bounds 覆盖阴影与背景整体。
 *
 * 阴影外扩 dp 在此按当前 density 换算为像素后登记，供前缓冲孔径裁剪使用；
 * 32dp/40dp 避让距离判定仍只使用面板本体 bounds。
 */
internal fun Modifier.reportUiSlot(vm: PaintViewModel?, slot: UiPanelSlot): Modifier =
    if (vm == null) {
        this
    } else {
        composed {
            val density = LocalDensity.current.density
            this.then(UiSlotElement(vm, slot, density))
        }
    }

/**
 * 可避让面板的外壳背景、毛玻璃交叉淡化与 100% 轮廓修饰符。
 *
 * 必须在 `.reportUiSlot(vm, slot).shadow(elevation, shape).clip(shape)` 之后调用：
 * - 外层 `.shadow` 不受本修饰符影响，保持 100% 阴影；
 * - `EVADING` 态卸载 `hazeChild` 实时模糊，通过 `drawWithContent` 将面板底色
 *   平滑过渡到 50%；
 * - `drawWithContent` 在内容之上以 100% 不透明度绘制 1.dp 面板边框，保留清晰轮廓。
 *
 * 与 [evadablePanelContent] 共享 [PaintViewModel.slotEvadeAlpha] 同一个 Animatable。
 */
internal fun Modifier.evadablePanelSurface(
    vm: PaintViewModel,
    slot: UiPanelSlot,
    shape: Shape,
    baseOpacity: Float,
    hazeState: HazeState?,
    isBarStyle: Boolean = false,
    panelColor: Color = Morandi.panel,
    drawBorder: Boolean = true,
): Modifier = composed {
    if (!slot.evadable) return@composed this
    val isEvading = vm.slotEvading[slot.ordinal].value
    val evadeAlpha = vm.slotEvadeAlpha[slot.ordinal]
    // 每个槽位只允许这一处驱动动画；content 修饰符只读取同一个 Animatable。
    LaunchedEffect(isEvading) {
        evadeAlpha.animateTo(
            targetValue = if (isEvading) 0.5f else 1f,
            animationSpec = if (isEvading) EvadeEnterSpec else EvadeExitSpec,
        )
    }
    val isDark = panelColor.luminance() < 0.5f
    val rimBrush = remember(isDark) { glassRimBrush(isDark) }
    val useHaze = vm.blurBackground && hazeState != null && !isEvading && evadeAlpha.value >= 0.999f
    val hazeModifier = if (useHaze) {
        val style = if (isBarStyle) {
            Glass.barStyle(if (baseOpacity >= 0.99f) 0.92f else baseOpacity)
        } else {
            Glass.popupStyle(if (baseOpacity >= 0.99f) 0.90f else baseOpacity)
        }
        Modifier.hazeEffect(state = hazeState!!, style = style)
    } else {
        Modifier
    }
    this
        .then(hazeModifier)
        .drawWithContent {
            val factor = evadeAlpha.value
            if (!useHaze || factor < 0.999f) {
                val bgAlpha = if (!useHaze) {
                    (baseOpacity * factor).coerceIn(0f, 1f)
                } else {
                    // 从 EVADING 返回 NORMAL 的 70ms 内，纯色层平滑淡出交给 hazeChild。
                    val crossfade = ((1f - factor) * 2f).coerceIn(0f, 1f)
                    (baseOpacity * 0.5f * crossfade).coerceIn(0f, 1f)
                }
                if (bgAlpha > 0f) {
                    drawRect(color = panelColor.copy(alpha = bgAlpha))
                }
            }
            drawContent()
            if (drawBorder) {
                val strokePx = 0.75.dp.toPx().coerceAtLeast(1f)
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(
                    outline = outline,
                    brush = rimBrush,
                    alpha = evadeAlpha.value,
                    style = Stroke(width = strokePx),
                )
            }
        }
}

/**
 * 可避让面板的内部内容透明度与绘画态被动穿透修饰符。
 *
 * - 在 RenderNode 层级将内部控件/图标/色轮透明度设为 `evadeAlpha`
 *   （1.0f <-> 0.5f），零重组、零 Measure/Layout；
 * - 当 [PaintViewModel.isStrokeSessionActive] 为 true 时处于被动避让态，
 *   在 Initial pass 消费额外触点，绝不抢断正在进行的笔画。
 */
internal fun Modifier.evadablePanelContent(
    vm: PaintViewModel,
    slot: UiPanelSlot,
): Modifier = if (!slot.evadable) {
    this
} else {
    val evadeAlpha = vm.slotEvadeAlpha[slot.ordinal]
    this
        .graphicsLayer { alpha = evadeAlpha.value }
        .pointerInput(slot) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (vm.isStrokeSessionActive) {
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
}

private data class UiSlotElement(
    val vm: PaintViewModel,
    val slot: UiPanelSlot,
    val density: Float,
) : ModifierNodeElement<UiSlotNode>() {
    override fun create(): UiSlotNode = UiSlotNode(vm, slot, density)

    override fun update(node: UiSlotNode) {
        if (node.vm !== vm || node.slot != slot) {
            node.unregister()
            node.vm = vm
            node.slot = slot
            node.density = density
            if (node.isAttached) node.register()
        } else {
            node.density = density
        }
    }
}

private class UiSlotNode(
    var vm: PaintViewModel,
    var slot: UiPanelSlot,
    var density: Float,
) : Modifier.Node(), GlobalPositionAwareModifierNode {

    private var ownerToken = 0

    override fun onAttach() {
        register()
    }

    override fun onDetach() {
        unregister()
    }

    override fun onReset() {
        unregister()
    }

    fun register() {
        ownerToken = vm.panelOcclusion.nextToken()
    }

    fun unregister() {
        if (ownerToken != 0) {
            vm.panelOcclusion.clear(slot, ownerToken)
            ownerToken = 0
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        if (ownerToken == 0) return
        val b = coordinates.boundsInRoot()
        val d = density
        vm.panelOcclusion.update(
            slot,
            ownerToken,
            b.left,
            b.top,
            b.right,
            b.bottom,
            padH = slot.shadowPadHDp * d,
            padT = slot.shadowPadTopDp * d,
            padB = slot.shadowPadBottomDp * d,
        )
    }
}

/** 为垂直滚动容器添加上下边缘柔焦羽化渐变 (随滚动位置平滑显隐)。 */
@Composable
fun Modifier.verticalFeatherEdge(
    showTop: Boolean,
    showBottom: Boolean,
    edgeHeight: Dp = 22.dp,
): Modifier {
    val topAlpha by animateFloatAsState(
        targetValue = if (showTop) 1f else 0f,
        animationSpec = Motion.exitTween(160),
        label = "VerticalFeatherTop",
    )
    val bottomAlpha by animateFloatAsState(
        targetValue = if (showBottom) 1f else 0f,
        animationSpec = Motion.exitTween(160),
        label = "VerticalFeatherBottom",
    )
    return this
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            val fadePx = minOf(edgeHeight.toPx(), size.height * 0.25f)
            if (fadePx > 0f && topAlpha > 0.01f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 1f - topAlpha), Color.Black),
                        startY = 0f,
                        endY = fadePx,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(size.width, fadePx),
                    blendMode = BlendMode.DstIn,
                )
            }
            if (fadePx > 0f && bottomAlpha > 0.01f) {
                val startY = (size.height - fadePx).coerceAtLeast(0f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Black, Color.Black.copy(alpha = 1f - bottomAlpha)),
                        startY = startY,
                        endY = size.height,
                    ),
                    topLeft = Offset(0f, startY),
                    size = Size(size.width, size.height - startY),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}

@Composable
fun Modifier.verticalFeatherEdge(
    scrollState: ScrollState,
    edgeHeight: Dp = 22.dp,
): Modifier = verticalFeatherEdge(
    showTop = scrollState.canScrollBackward,
    showBottom = scrollState.canScrollForward,
    edgeHeight = edgeHeight,
)

@Composable
fun Modifier.verticalFeatherEdge(
    listState: LazyListState,
    edgeHeight: Dp = 18.dp,
): Modifier = verticalFeatherEdge(
    showTop = listState.canScrollBackward,
    showBottom = listState.canScrollForward,
    edgeHeight = edgeHeight,
)

/**
 * 带上下边缘柔焦羽化的设置页全屏滚动容器: 将底色绘制于外层容器，确保羽化仅作用于滚动内容而不擦透底色。
 */
@Composable
fun ReSettingsScrollContainer(
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color.Transparent,
    edgeHeight: Dp = 24.dp,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    showScrollIndicator: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalFeatherEdge(scrollState, edgeHeight = edgeHeight)
                .verticalScroll(scrollState),
            horizontalAlignment = horizontalAlignment,
            content = content,
        )
        if (showScrollIndicator) {
            ReTopRightScrollIndicator(scrollState = scrollState)
        }
    }
}

/**
 * 长按确认按钮: 按住期间胶囊被填充色逐渐填满, 填满即触发; 提前松手则回退。
 *
 * 用于删除、放弃这类不可撤销的破坏性操作, 避免手指误触。
 */
@Composable
fun ReHoldToConfirmButton(
    text: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    holdMillis: Int = 600,
    color: Color = Theme.current.error,
) {
    val colors = Theme.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val progress = remember { Animatable(0f) }
    val shape = RoundedCornerShape(Theme.corners.card)

    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.panelHi.copy(alpha = 0.55f))
            .glassBorder(shape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val job = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(1f, tween(holdMillis, easing = LinearEasing))
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onConfirm()
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (job.isActive) {
                                job.cancel()
                                scope.launch { progress.animateTo(0f, tween(140)) }
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (progress.value > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .align(Alignment.CenterStart),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .background(color),
                )
            }
        }
        Text(
            text = text,
            color = lerp(color, Color.White, (progress.value * 1.6f).coerceIn(0f, 1f)),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}
