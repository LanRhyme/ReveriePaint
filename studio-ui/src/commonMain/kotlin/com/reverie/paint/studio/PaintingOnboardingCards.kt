// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import kotlin.math.roundToInt

@Composable
private fun cardCorner(radius: Dp) = RevoSmoothCornerShape(radius * RevoTheme.corners.scale)

private fun onboardingTitle(step: Int, desktop: Boolean) = when (step) {
    0 -> Res.string.onboarding_step1_title
    1 -> Res.string.onboarding_step2_title
    2 -> Res.string.onboarding_step3_title
    3 -> Res.string.onboarding_step4_title
    4 -> Res.string.onboarding_step5_title
    5 -> if (desktop) Res.string.desktop_onboarding_step6_title else Res.string.onboarding_step6_title
    else -> Res.string.onboarding_step7_title
}

@Composable
internal fun OnboardingCard(
    desktop: Boolean,
    sliderHeight: Int,
    onSliderHeight: (Int) -> Unit,
    sliderStyle: QuickSliderStyle,
    onSliderStyle: (QuickSliderStyle) -> Unit,
    step: Int,
    totalSteps: Int,
    isCompact: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
    maxAvailableHeightPx: Float = 0f,
    onOpenThemeSettings: () -> Unit = {},
) {
    val colors = RevoTheme.colors
    val titleRes = onboardingTitle(step, desktop)

    val descRes = when (step) {
        0 -> if (desktop) Res.string.desktop_onboarding_step1_desc else Res.string.onboarding_step1_desc
        1 -> if (desktop) Res.string.desktop_onboarding_step2_desc else Res.string.onboarding_step2_desc
        2 -> if (desktop) Res.string.desktop_onboarding_step3_desc else Res.string.onboarding_step3_desc
        3 -> if (desktop) Res.string.desktop_onboarding_step4_desc else Res.string.onboarding_step4_desc
        4 -> if (desktop) Res.string.desktop_onboarding_step5_desc else Res.string.onboarding_step5_desc
        5 -> if (desktop) Res.string.desktop_onboarding_step6_desc else Res.string.onboarding_step6_desc
        else -> if (desktop) Res.string.desktop_onboarding_step7_desc else Res.string.onboarding_step7_desc
    }

    val icons = when (step) {
        0 -> listOf(
            Res.drawable.ic_brush, Res.drawable.ic_eraser,
            if (desktop) Res.drawable.ic_fill else Res.drawable.ic_finger_smudge,
        )
        1 -> listOf(Res.drawable.ic_sliders, Res.drawable.ic_picker, Res.drawable.ic_palette)
        2 -> listOf(Res.drawable.ic_focus_view, Res.drawable.ic_palette, Res.drawable.ic_sliders)
        3 -> listOf(Res.drawable.ic_undo, Res.drawable.ic_redo, Res.drawable.ic_settings)
        4 -> listOf(Res.drawable.ic_layers, Res.drawable.ic_clip, Res.drawable.ic_alpha_lock)
        5 -> listOf(Res.drawable.ic_hand, Res.drawable.ic_undo, Res.drawable.ic_redo)
        else -> listOf(Res.drawable.ic_panel_frame, Res.drawable.ic_sliders, Res.drawable.ic_settings)
    }

    val shape = cardCorner(if (isCompact) 16.dp else 20.dp)
    val contentHorizontalPadding = if (isCompact) 14.dp else 20.dp
    val contentVerticalPadding = if (isCompact) 12.dp else 18.dp

    val maxHeightModifier = if (maxAvailableHeightPx > 0f) {
        Modifier.heightIn(max = with(LocalDensity.current) { maxAvailableHeightPx.toDp() })
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.panelHi.copy(alpha = 0.98f))
            .glassBorder(shape)
            .then(maxHeightModifier)
            .padding(horizontal = contentHorizontalPadding, vertical = contentVerticalPadding)
            .verticalScroll(rememberScrollState()),
    ) {
        // 头部：步骤序号指示与特性小图标
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 步骤进度徽标
            Box(
                modifier = Modifier
                    .clip(cardCorner(6.dp))
                    .background(colors.accent.copy(alpha = 0.16f))
                    .padding(
                        horizontal = if (isCompact) 7.dp else 9.dp,
                        vertical = if (isCompact) 3.dp else 4.dp,
                    ),
            ) {
                Text(
                    text = stringResource(Res.string.onboarding_step_format, step + 1, totalSteps),
                    color = colors.accent,
                    fontSize = if (isCompact) 10.sp else 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            // 特性提示图标组
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icons.forEach { iconRes ->
                    Box(
                        modifier = Modifier
                            .size(if (isCompact) 22.dp else 28.dp)
                            .clip(CircleShape)
                            .background(colors.panel.copy(alpha = 0.85f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = colors.icon,
                            modifier = Modifier.size(if (isCompact) 12.dp else 15.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(if (isCompact) 8.dp else 14.dp))

        // 标题与说明文字
        AnimatedContent(
            targetState = Pair(titleRes, descRes),
            transitionSpec = {
                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
            },
            label = "onboarding_text_transition",
        ) { (tRes, dRes) ->
            Column {
                Text(
                    text = stringResource(tRes),
                    color = colors.text,
                    fontSize = if (isCompact) 15.sp else 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(if (isCompact) 4.dp else 8.dp))
                Text(
                    text = stringResource(dRes),
                    color = colors.subText,
                    fontSize = if (isCompact) 11.5.sp else 13.sp,
                    lineHeight = if (isCompact) 16.sp else 19.sp,
                )
            }
        }

        // 步骤专属特性小板块与交互式微调控件
        when (step) {
            1 -> {
                // 第 2 步：支持直接调整滑块长度，无需跳转设置中
                Spacer(Modifier.height(if (isCompact) 8.dp else 12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardCorner(10.dp))
                        .background(colors.panel.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = if (isCompact) 6.dp else 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.onboarding_step2_slider_height_title),
                            color = colors.text,
                            fontSize = if (isCompact) 12.sp else 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "$sliderHeight dp",
                            color = colors.accent,
                            fontSize = if (isCompact) 11.sp else 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(if (isCompact) 4.dp else 6.dp))
                    RevoSlider(
                        value = ((sliderHeight - 100f) / 160f).coerceIn(0f, 1f),
                        onValueChange = { fraction ->
                            val newHeight = (100f + fraction * 160f).roundToInt()
                            onSliderHeight(newHeight)
                        },
                        modifier = Modifier.height((if (isCompact) 18 else 24).dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(Res.string.onboarding_step2_slider_height_hint),
                        color = colors.subText,
                        fontSize = if (isCompact) 10.sp else 11.sp,
                        lineHeight = if (isCompact) 13.5.sp else 15.sp,
                    )
                    Spacer(Modifier.height(if (isCompact) 6.dp else 10.dp))
                    Text(
                        text = stringResource(Res.string.layout_quick_slider_style_title),
                        color = colors.text,
                        fontSize = if (isCompact) 11.5.sp else 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(if (isCompact) 4.dp else 6.dp))
                    PaintingQuickSliderStyleSelector(
                        selected = sliderStyle,
                        onSelect = onSliderStyle,
                        height = if (isCompact) 28.dp else 32.dp,
                        fontSize = if (isCompact) 10.sp else 11.sp,
                        trackColor = colors.bg.copy(alpha = 0.55f),
                    )
                }
            }
            2, 4, 5, 6 -> OnboardingTips(step, desktop, isCompact)
        }
        if (step == 6) {
            Spacer(Modifier.height(if (isCompact) 8.dp else 12.dp))
            RevoButton(onClick = onOpenThemeSettings, primary = false, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.onboarding_open_theme_settings))
            }
        }

        Spacer(Modifier.height(if (isCompact) 10.dp else 18.dp))

        // 底部操作栏：跳过 + 上一步 + 下一步/完成
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 跳过按钮
            Text(
                text = stringResource(Res.string.onboarding_skip),
                color = colors.subText.copy(alpha = 0.85f),
                fontSize = if (isCompact) 12.sp else 13.sp,
                modifier = Modifier
                    .clip(cardCorner(6.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onSkip,
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    RevoButton(onClick = onPrev, primary = false) { Text(stringResource(Res.string.onboarding_prev)) }
                }

                RevoButton(onClick = onNext) {
                    Text(
                        stringResource(
                            if (step < totalSteps - 1) Res.string.onboarding_next else Res.string.onboarding_finish,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingTips(step: Int, desktop: Boolean, isCompact: Boolean) {
    val colors = RevoTheme.colors
    Spacer(Modifier.height(if (isCompact) 8.dp else 12.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardCorner(10.dp))
            .background(colors.panel.copy(alpha = 0.6f))
            .padding(horizontal = 10.dp, vertical = if (isCompact) 6.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 6.dp),
    ) {
        when (step) {
            2 -> {
                FeatureTipRow(
                    Res.drawable.ic_focus_view,
                    if (desktop) Res.string.desktop_onboarding_view_tip_ref else Res.string.onboarding_view_tip_ref,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_sliders,
                    if (desktop) Res.string.desktop_onboarding_view_tip_floats
                    else Res.string.onboarding_view_tip_floats,
                    isCompact,
                )
                FeatureTipRow(Res.drawable.ic_palette, Res.string.onboarding_view_tip_oklch, isCompact)
            }
            4 -> {
                FeatureTipRow(
                    Res.drawable.ic_layers,
                    if (desktop) Res.string.desktop_onboarding_layer_tip_more else Res.string.onboarding_layer_tip_more,
                    isCompact,
                )
                FeatureTipRow(Res.drawable.ic_clip, Res.string.onboarding_layer_tip_ops, isCompact)
                FeatureTipRow(
                    Res.drawable.ic_image_adjust,
                    if (desktop) Res.string.desktop_onboarding_layer_tip_details
                    else Res.string.onboarding_layer_tip_details,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_hand,
                    if (desktop) Res.string.desktop_onboarding_layer_tip_gestures
                    else Res.string.onboarding_layer_tip_gestures,
                    isCompact,
                )
            }
            5 -> {
                FeatureTipRow(
                    Res.drawable.ic_undo,
                    if (desktop) Res.string.desktop_onboarding_gesture_undo else Res.string.onboarding_gesture_undo,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_redo,
                    if (desktop) Res.string.desktop_onboarding_gesture_redo else Res.string.onboarding_gesture_redo,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_hand,
                    if (desktop) Res.string.desktop_onboarding_gesture_pinch else Res.string.onboarding_gesture_pinch,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_focus_view,
                    if (desktop) Res.string.desktop_onboarding_gesture_fit else Res.string.onboarding_gesture_fit,
                    isCompact,
                )
            }
            6 -> {
                FeatureTipRow(
                    Res.drawable.ic_panel_frame,
                    if (desktop) Res.string.desktop_onboarding_ws_tip_drag else Res.string.onboarding_ws_tip_drag,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_sliders,
                    if (desktop) Res.string.desktop_onboarding_ws_tip_layout else Res.string.onboarding_ws_tip_layout,
                    isCompact,
                )
                FeatureTipRow(
                    Res.drawable.ic_settings,
                    if (desktop) Res.string.desktop_onboarding_ws_tip_topbar else Res.string.onboarding_ws_tip_topbar,
                    isCompact,
                )
            }
        }
    }
}

@Composable
private fun FeatureTipRow(iconRes: DrawableResource, text: StringResource, isCompact: Boolean) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 8.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier
                .padding(top = if (isCompact) 1.dp else 2.dp)
                .size(if (isCompact) 13.dp else 15.dp),
        )
        Text(
            text = stringResource(text),
            color = colors.text,
            fontSize = if (isCompact) 11.sp else 12.sp,
            lineHeight = if (isCompact) 15.sp else 17.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** The compact version retains the step counter and navigation without the extra controls. */
@Composable
internal fun CompactOnboardingCard(
    desktop: Boolean,
    step: Int,
    totalSteps: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val titleRes = onboardingTitle(step, desktop)

    val descRes = when (step) {
        0 -> if (desktop) Res.string.desktop_onboarding_step1_desc_compact else Res.string.onboarding_step1_desc_compact
        1 -> if (desktop) Res.string.desktop_onboarding_step2_desc_compact else Res.string.onboarding_step2_desc_compact
        2 -> if (desktop) Res.string.desktop_onboarding_step3_desc_compact else Res.string.onboarding_step3_desc_compact
        3 -> if (desktop) Res.string.desktop_onboarding_step4_desc_compact else Res.string.onboarding_step4_desc_compact
        4 -> if (desktop) Res.string.desktop_onboarding_step5_desc_compact else Res.string.onboarding_step5_desc_compact
        5 -> if (desktop) Res.string.desktop_onboarding_step6_desc_compact else Res.string.onboarding_step6_desc_compact
        else -> if (desktop) Res.string.desktop_onboarding_step7_desc_compact
            else Res.string.onboarding_step7_desc_compact
    }

    val shape = cardCorner(16.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.panelHi.copy(alpha = 0.98f))
            .glassBorder(shape)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        // 头部：步骤序号 + 标题 + 跳过
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Box(
                    modifier = Modifier
                        .clip(cardCorner(6.dp))
                        .background(colors.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 2.5.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.onboarding_step_format, step + 1, totalSteps),
                        color = colors.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Text(
                    text = stringResource(titleRes),
                    color = colors.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = stringResource(Res.string.onboarding_skip),
                color = colors.subText.copy(alpha = 0.85f),
                fontSize = 11.5.sp,
                modifier = Modifier
                    .clip(cardCorner(6.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onSkip,
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }

        Spacer(Modifier.height(5.dp))

        // 精炼摘要文案
        Text(
            text = stringResource(descRes),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 15.5.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(8.dp))

        // 底部：步骤指示点 + 操作按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 步骤指示条/点
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in 0 until totalSteps) {
                    if (i == step) {
                        Box(
                            modifier = Modifier
                                .size(width = 14.dp, height = 4.5.dp)
                                .clip(cardCorner(2.5.dp))
                                .background(colors.accent),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(4.5.dp)
                                .clip(CircleShape)
                                .background(colors.subText.copy(alpha = 0.28f)),
                        )
                    }
                }
            }

            // 按钮组 (上一步 + 下一步/开始创作)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    CompactNavButton(
                        text = stringResource(Res.string.onboarding_prev),
                        onClick = onPrev,
                        primary = false,
                    )
                }

                CompactNavButton(
                    text = stringResource(
                        if (step < totalSteps - 1) Res.string.onboarding_next else Res.string.onboarding_finish,
                    ),
                    onClick = onNext,
                    primary = true,
                )
            }
        }
    }
}

@Composable
private fun CompactNavButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = cardCorner(8.dp)
    val bg = if (primary) colors.accent else colors.panel
    val fg = if (primary) colors.onAccent else colors.text

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(if (!primary) Modifier.glassBorder(shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
