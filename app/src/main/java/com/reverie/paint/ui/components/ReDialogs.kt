/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.ui.theme.optimalTextColor

/**
 * 统一对话框表面修饰符：24dp 圆角 + 柔和投影 + 微光高阶描边 + Motion 缩放淡入。
 */
@Composable
fun Modifier.reDialogSurface(
    shape: Shape = RoundedCornerShape(Theme.corners.dialog),
    containerColor: Color = Theme.current.panelHi,
    useGlassBorder: Boolean = true,
): Modifier {
    val colors = Theme.current
    val isDark = colors.panel.luminance() < 0.5f
    val enter = remember {
        Animatable(if (Motion.currentSpeed == UiAnimationSpeed.OFF) 1f else 0f)
    }
    LaunchedEffect(Unit) {
        if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
            enter.snapTo(1f)
        } else {
            enter.animateTo(1f, Motion.enterSpring())
        }
    }
    return this
        .graphicsLayer {
            val p = enter.value.coerceIn(0f, 1.05f)
            val s = 0.94f + 0.06f * p
            scaleX = s
            scaleY = s
            alpha = p.coerceIn(0f, 1f)
        }
        .shadow(
            elevation = if (isDark) 24.dp else 18.dp,
            shape = shape,
            spotColor = Color.Black.copy(alpha = if (isDark) 0.46f else 0.16f),
            ambientColor = Color.Black.copy(alpha = 0.10f),
            clip = false,
        )
        .clip(shape)
        .background(containerColor)
        .then(
            if (useGlassBorder) {
                Modifier.glassBorder(shape)
            } else {
                Modifier.border(0.75.dp, colors.hairline, shape)
            },
        )
}

/**
 * 统一模态对话框容器：居中卡片 + 背景点击关闭 + [reDialogSurface] 统一视觉与入场动效。
 */
@Composable
fun ReDialogSurface(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 280.dp,
    maxWidth: Dp = 440.dp,
    shape: Shape = RoundedCornerShape(Theme.corners.dialog),
    containerColor: Color = Theme.current.panelHi,
    properties: DialogProperties = DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
    ),
    dismissOnBackdropTap: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdropInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .then(
                    if (dismissOnBackdropTap) {
                        Modifier.clickable(
                            interactionSource = backdropInteraction,
                            indication = null,
                            onClick = onDismissRequest,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .widthIn(min = minWidth, max = maxWidth)
                    .then(modifier)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = {},
                    )
                    .reDialogSurface(shape = shape, containerColor = containerColor)
                    .padding(22.dp),
                content = content,
            )
        }
    }
}

/**
 * 统一二次确认对话框（支持常规确认与危险删除态）。
 */
@Composable
fun ReConfirmDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    confirmText: String = stringResource(R.string.common_confirm),
    cancelText: String = stringResource(R.string.common_cancel),
    isDestructive: Boolean = false,
    @DrawableRes iconRes: Int? = if (isDestructive) R.drawable.ic_alert_triangle else null,
    confirmEnabled: Boolean = true,
) {
    val colors = Theme.current
    val badgeColor = if (isDestructive) colors.error else colors.accent
    val confirmContainer = if (isDestructive) colors.error else colors.accent
    val confirmContent = confirmContainer.optimalTextColor()

    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = modifier,
        maxWidth = 360.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != null) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(badgeColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = title,
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = message,
            color = colors.subText,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
        )

        Spacer(Modifier.height(22.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReTextButton(
                text = cancelText,
                onClick = onDismiss,
                textColor = colors.subText,
                fontSize = 14.sp,
            )
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                text = confirmText,
                onClick = onConfirm,
                primary = true,
                enabled = confirmEnabled,
                containerColor = confirmContainer,
                contentColor = confirmContent,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
        }
    }
}
