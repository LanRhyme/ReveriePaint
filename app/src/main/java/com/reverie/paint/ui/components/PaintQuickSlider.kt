/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.editSlot
import com.reverie.paint.core.globalSlots
import com.reverie.paint.core.setSlotScope
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.PaintCornerShape
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoQuickSlider
import top.reverienook.revo.ui.RevoQuickSliderStyle
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import top.reverienook.revo.ui.pressScale

/** 工具栏轨道由 RevoUI 绘制，笔刷预览、左右手位置和预设仍由绘画页控制。 */
@Composable
internal fun PaintQuickSlider(
    vm: PaintViewModel,
    isHorizontal: Boolean,
    label: String,
    title: String,
    @DrawableRes iconRes: Int,
    fraction: Float,
    valueText: String,
    onFraction: (Float) -> Unit,
    onRelease: (Float) -> Unit,
    onStep: (Boolean) -> Unit,
    slider: PresetSlider,
    input: QuickSliderInput,
    parameter: Double,
    onCommitValue: (Double) -> Unit,
    formatPreset: (Double) -> String,
    hazeState: HazeState?,
    previewCircleRadiusPx: Float? = null,
) {
    val style = when (vm.quickSliderStyle) {
        QuickSliderStyle.CLASSIC -> RevoQuickSliderStyle.Classic
        QuickSliderStyle.PILL_KNOB -> RevoQuickSliderStyle.PillKnob
        QuickSliderStyle.PILL_FILL -> RevoQuickSliderStyle.PillFill
        QuickSliderStyle.CAPY -> RevoQuickSliderStyle.Capy
    }
    val length = vm.quickSliderHeightDp.dp
    val leftHand = vm.leftHandMode
    val tooltipOffset = with(LocalDensity.current) {
        when {
            isHorizontal -> IntOffset(0, -54.dp.roundToPx())
            leftHand -> IntOffset(-44.dp.roundToPx(), 0)
            else -> IntOffset(44.dp.roundToPx(), 0)
        }
    }
    var popup by remember { mutableStateOf(false) }
    val slider = @Composable {
        Box {
            RevoQuickSlider(
                fraction = fraction,
                onFractionChange = onFraction,
                label = title,
                valueText = valueText,
                modifier = if (isHorizontal) Modifier.size(length, 32.dp) else Modifier.size(32.dp, length),
                orientation = if (isHorizontal) Orientation.Horizontal else Orientation.Vertical,
                style = style,
                tapered = previewCircleRadiusPx != null,
                onClick = { popup = true },
                // 画布在抬手与手势取消时都需要提交最后一个采样值
                onInteractionEnd = { value, _ -> onRelease(value) },
                tooltip = { visible ->
                    SliderDragTooltipPopup(
                        visible = visible,
                        alignment = when {
                            isHorizontal -> Alignment.TopCenter
                            leftHand -> Alignment.CenterEnd
                            else -> Alignment.CenterStart
                        },
                        offset = tooltipOffset,
                        valueText = valueText,
                        previewCircleRadiusPx = previewCircleRadiusPx,
                        popupAlpha = vm.popupPanelOpacity,
                    )
                },
            )
            if (popup) {
                SliderFineTunePopup(
                    title = title,
                    iconRes = iconRes,
                    valueText = valueText,
                    fraction = fraction,
                    onFraction = onFraction,
                    onRelease = onRelease,
                    onStep = onStep,
                    slider = slider,
                    input = input,
                    parameter = parameter,
                    onCommitValue = onCommitValue,
                    formatPreset = formatPreset,
                    vm = vm,
                    hazeState = hazeState,
                    onDismiss = { popup = false },
                )
            }
        }
    }
    val caption = @Composable {
        Text(label, color = RevoTheme.colors.subText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
    if (isHorizontal) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            caption()
            slider()
        }
    } else {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            caption()
            slider()
        }
    }
}

@Composable
internal fun QuickSliderStyleSelector(
    selected: QuickSliderStyle,
    onSelect: (QuickSliderStyle) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 11.sp,
    trackColor: Color = RevoTheme.colors.panel,
) {
    val options = listOf(
        QuickSliderStyle.CLASSIC to R.string.layout_quick_slider_style_classic,
        QuickSliderStyle.PILL_KNOB to R.string.layout_quick_slider_style_pill,
        QuickSliderStyle.PILL_FILL to R.string.layout_quick_slider_style_pill_fill,
        QuickSliderStyle.CAPY to R.string.layout_quick_slider_style_capy,
    )
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = options.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        trackColor = trackColor,
        pillColor = RevoTheme.colors.accent,
        trackCornerRadius = RevoTheme.corners.md,
        pillCornerRadius = RevoTheme.corners.sm,
    ) { idx, isActive ->
        Text(
            text = stringResource(options[idx].second),
            color = if (isActive) RevoTheme.colors.onAccent else RevoTheme.colors.subText,
            fontSize = fontSize,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SliderFineTunePopup(
    title: String,
    @DrawableRes iconRes: Int,
    valueText: String,
    fraction: Float,
    onFraction: (Float) -> Unit,
    onStep: (Boolean) -> Unit,
    onRelease: (Float) -> Unit,
    slider: PresetSlider,
    input: QuickSliderInput,
    parameter: Double,
    onCommitValue: (Double) -> Unit,
    formatPreset: (Double) -> String,
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val popupAlpha = vm.popupPanelOpacity
    val isLeftHand = vm.leftHandMode
    val popupOffsetPx = with(density) {
        if (isLeftHand) -52.dp.roundToPx() else 52.dp.roundToPx()
    }

    val fineTuneLabel = stringResource(R.string.slider_fine_tune)
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.currentState && !visibleState.targetState) {
            onDismiss()
        }
    }

    val brushId = vm.sliderBrushId
    val profile = brushId?.let { vm.brushInputProfiles[it] }
    val local = profile?.useLocalSlots == true
    val global = vm.globalSlots(slider)
    val presets = profile?.slots(slider, global) ?: global
    val currentValue by rememberUpdatedState(parameter)
    val selectPreset by rememberUpdatedState(onCommitValue)
    var lastDrag by remember { mutableFloatStateOf(fraction) }
    val leftInteraction = remember { MutableInteractionSource() }
    val rightInteraction = remember { MutableInteractionSource() }
    val addInteraction = remember { MutableInteractionSource() }

    Popup(
        alignment = if (isLeftHand) Alignment.CenterEnd else Alignment.CenterStart,
        offset = IntOffset(popupOffsetPx, 0),
        onDismissRequest = { visibleState.targetState = false },
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = if (RevoTheme.motion == RevoMotion.Off) {
                EnterTransition.None
            } else {
                fadeIn(RevoTheme.motion.enterSpring()) +
                    slideInHorizontally(RevoTheme.motion.enterSpring()) { if (isLeftHand) it / 2 else -it / 2 } +
                    scaleIn(initialScale = 0.92f, animationSpec = RevoTheme.motion.enterSpring())
            },
            exit = if (RevoTheme.motion == RevoMotion.Off) {
                ExitTransition.None
            } else {
                fadeOut(RevoTheme.motion.popupExitSpec()) +
                    slideOutHorizontally(RevoTheme.motion.popupExitSpec()) { if (isLeftHand) it / 2 else -it / 2 } +
                    scaleOut(targetScale = 0.92f, animationSpec = RevoTheme.motion.popupExitSpec())
            },
        ) {
            val popupCardShape = PaintCornerShape(RevoTheme.corners.card)
            val controlShape = PaintCornerShape(RevoTheme.corners.sm)
            Box(
                modifier = Modifier
                    .width(224.dp)
                    .shadow(20.dp, popupCardShape, spotColor = Color.Black.copy(alpha = 0.3f))
                    .clip(popupCardShape)
                    .background(colors.panel.copy(alpha = popupAlpha))
                    .then(
                        if (vm.blurBackground && hazeState != null) {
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
                    // Header (Icon + Title + Value Chip)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = null,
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

                        QuickSliderValue(input, parameter, onCommitValue)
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
                            RevoSlider(
                                value = fraction,
                                onValueChange = {
                                    lastDrag = it
                                    onFraction(it)
                                },
                                modifier = Modifier.height(16.dp).semantics {
                                    contentDescription = fineTuneLabel
                                    stateDescription = valueText
                                },
                                onValueChangeFinished = { onRelease(lastDrag) },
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
                        if (brushId != null) {
                            RevoSegmentedBar(
                                2, if (local) 1 else 0, { vm.setSlotScope(brushId, it == 1) },
                                Modifier.weight(1f).height(30.dp),
                            ) { index, selected ->
                                val label = if (index == 0) R.string.slider_scope_global
                                    else R.string.slider_scope_brush
                                Text(
                                    stringResource(label), fontSize = 11.sp, maxLines = 1,
                                    color = if (selected) colors.onAccent else colors.subText,
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        } else {
                            Text(
                                stringResource(R.string.slider_common_presets), fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold, color = colors.subText,
                            )
                        }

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
                                    vm.editSlot(slider, -1, currentValue)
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
                                            .background(
                                                if (presetVal != null) colors.panelHi
                                                else colors.panelHi.copy(alpha = 0.35f),
                                            )
                                            .pointerInput(idx, presetVal, brushId, local, slider) {
                                                detectTapGestures(
                                                    onTap = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        if (presetVal != null) {
                                                            selectPreset(presetVal)
                                                        } else {
                                                            vm.editSlot(slider, idx, currentValue)
                                                        }
                                                    },
                                                    onLongPress = {
                                                        if (presetVal != null) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            vm.editSlot(slider, idx, null)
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
    val colors = RevoTheme.colors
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
            enter = if (RevoTheme.motion == RevoMotion.Off) {
                EnterTransition.None
            } else {
                fadeIn(RevoTheme.motion.exitTween(110)) + scaleIn(RevoTheme.motion.popupSpring(), initialScale = 0.88f)
            },
            exit = if (RevoTheme.motion == RevoMotion.Off) {
                ExitTransition.None
            } else {
                fadeOut(RevoTheme.motion.popupExitSpec()) +
                    scaleOut(RevoTheme.motion.popupExitSpec(), targetScale = 0.88f)
            },
        ) {
            val tooltipShape = PaintCornerShape(RevoTheme.corners.sm)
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
