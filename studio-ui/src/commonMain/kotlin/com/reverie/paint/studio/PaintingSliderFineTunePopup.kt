// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingSliderFineTunePopup(
    title: String,
    icon: Painter,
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
    popupAlpha: Float,
    isLeftHand: Boolean,
    presets: List<Double?>,
    brushId: String?,
    local: Boolean,
    onScopeChange: (Boolean) -> Unit,
    onEditSlot: (Int, Double?) -> Unit,
    backdrop: Modifier = Modifier,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val popupOffsetPx = with(density) {
        if (isLeftHand) -52.dp.roundToPx() else 52.dp.roundToPx()
    }

    val fineTuneLabel = stringResource(Res.string.slider_fine_tune)
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.currentState && !visibleState.targetState) {
            onDismiss()
        }
    }

    var lastDrag by remember { mutableFloatStateOf(fraction) }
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
            val focus = remember { FocusRequester() }
            LaunchedEffect(focus) { focus.requestFocus() }
            val popupCardShape = RevoSmoothCornerShape(RevoTheme.corners.card)
            val controlShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
            Box(
                modifier = Modifier
                    .onKeyEvent {
                        if (it.key != Key.Escape || it.type != KeyEventType.KeyDown) false else {
                            visibleState.targetState = false
                            true
                        }
                    }
                    .focusRequester(focus)
                    .focusable()
                    .width(224.dp)
                    .shadow(20.dp, popupCardShape, spotColor = Color.Black.copy(alpha = 0.3f))
                    .clip(popupCardShape)
                    .background(colors.panel.copy(alpha = popupAlpha))
                    .then(backdrop)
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
                                painter = icon,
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

                        PaintingQuickSliderValue(input, parameter, onCommitValue)
                    }

                    // Micro Adjustment Stepper + Horizontal Mini Slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FineStepButton(false, onStep)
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
                        FineStepButton(true, onStep)
                    }

                    // Presets Section Divider
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(colors.hairline)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (brushId != null) {
                            RevoSegmentedBar(
                                2, if (local) 1 else 0, { onScopeChange(it == 1) },
                                Modifier.weight(1f).height(30.dp),
                            ) { index, selected ->
                                val label = if (index == 0) Res.string.slider_scope_global
                                    else Res.string.slider_scope_brush
                                Text(
                                    stringResource(label), fontSize = 11.sp, maxLines = 1,
                                    color = if (selected) colors.onAccent else colors.subText,
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        } else {
                            Text(
                                stringResource(Res.string.slider_common_presets), fontSize = 11.sp,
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
                                    onEditSlot(-1, parameter)
                                }
                                .padding(horizontal = 6.dp, vertical = 2.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_plus),
                                contentDescription = stringResource(Res.string.slider_save_preset),
                                tint = colors.accent,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = stringResource(Res.string.slider_save_current),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.accent,
                            )
                        }
                    }

                    FineTunePresets(
                        slider, brushId, local, presets, parameter, formatPreset, onCommitValue, onEditSlot,
                    )
                }
            }
        }
    }
}

@Composable
private fun FineStepButton(increase: Boolean, onStep: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val colors = RevoTheme.colors
    Box(
        modifier = Modifier
            .size(28.dp)
            .pressScale(interaction, pressedScale = 0.90f)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .background(colors.panelHi)
            .clickable(interactionSource = interaction, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onStep(increase)
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(Res.drawable.ic_chevron),
            contentDescription = stringResource(
                if (increase) Res.string.slider_fine_step_up else Res.string.slider_fine_step_down,
            ),
            tint = colors.text,
            modifier = Modifier.size(14.dp).rotate(if (increase) 0f else 180f),
        )
    }
}

@Composable
private fun FineTunePresets(
    slider: PresetSlider,
    brushId: String?,
    local: Boolean,
    presets: List<Double?>,
    parameter: Double,
    formatPreset: (Double) -> String,
    onCommitValue: (Double) -> Unit,
    onEditSlot: (Int, Double?) -> Unit,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val controlShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val currentValue by rememberUpdatedState(parameter)
    val selectPreset by rememberUpdatedState(onCommitValue)
    val editSlot by rememberUpdatedState(onEditSlot)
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
                                            editSlot(idx, currentValue)
                                        }
                                    },
                                    onLongPress = {
                                        if (presetVal != null) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            editSlot(idx, null)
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
                                painter = painterResource(Res.drawable.ic_plus),
                                contentDescription = stringResource(Res.string.slider_add_preset),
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
