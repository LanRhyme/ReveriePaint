/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.components.liquidHighlight
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState

@Composable
internal fun GallerySelectionBottomBar(
    colors: AppColors,
    selectedCount: Int,
    canShareOrDuplicate: Boolean,
    hazeState: HazeState? = null,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasSelection = selectedCount > 0
    val canShare = hasSelection && canShareOrDuplicate
    val canDuplicate = hasSelection && canShareOrDuplicate
    val canMove = hasSelection
    val canDelete = hasSelection

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(HOME_DOCK_HEIGHT)
                .homeLiquidGlassSurface(
                    colors = colors,
                    shape = CircleShape,
                    hazeState = hazeState,
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SelectionActionButton(
                iconRes = R.drawable.ic_share,
                label = stringResource(R.string.common_share),
                colors = colors,
                enabled = canShare,
                onClick = onShare,
            )
            ActionDivider(colors)
            SelectionActionButton(
                iconRes = R.drawable.ic_copy,
                label = stringResource(R.string.common_copy),
                colors = colors,
                enabled = canDuplicate,
                onClick = onDuplicate,
            )
            ActionDivider(colors)
            SelectionActionButton(
                iconRes = R.drawable.ic_folder_symlink,
                label = stringResource(R.string.common_move),
                colors = colors,
                enabled = canMove,
                onClick = onMove,
            )
            ActionDivider(colors)
            SelectionActionButton(
                iconRes = R.drawable.ic_trash,
                label = stringResource(R.string.common_delete),
                colors = colors,
                tint = colors.error,
                enabled = canDelete,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun SelectionActionButton(
    iconRes: Int,
    label: String,
    colors: AppColors,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = colors.accent,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor by animateColorAsState(
        targetValue = if (enabled) tint else colors.subText.copy(alpha = 0.38f),
        animationSpec = Motion.exitTween(180),
        label = "ActionBtnColor",
    )
    val haptic = LocalHapticFeedback.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .pressScale(interactionSource, pressedScale = if (enabled) 0.92f else 1.0f)
            .clip(Theme.cornerShape(22.dp))
            .then(
                if (enabled) {
                    Modifier
                        .liquidHighlight(interactionSource, tint.copy(alpha = 0.25f), radius = 24.dp)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onClick()
                        }
                } else Modifier
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ActionDivider(colors: AppColors) {
    val isDark = colors.panel.luminance() < 0.5f
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(16.dp)
            .background((if (isDark) Color.White else Color.Black).copy(alpha = 0.10f))
    )
}

@Composable
internal fun CardSelectionBadge(
    isSelectMode: Boolean,
    isSelected: Boolean,
    colors: AppColors,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = isSelectMode,
        enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
            EnterTransition.None
        } else {
            scaleIn(Motion.springSpec(dampingRatio = 0.7f, stiffness = 400f)) + fadeIn(Motion.exitTween(160))
        },
        exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
            ExitTransition.None
        } else {
            scaleOut(Motion.exitTween(120)) + fadeOut(Motion.exitTween(120))
        },
        modifier = modifier,
    ) {
        val bgColor by animateColorAsState(
            targetValue = if (isSelected) colors.accent else Color(0xFF141418).copy(alpha = 0.48f),
            animationSpec = Motion.exitTween(180),
            label = "BadgeBgColor",
        )
        val badgeScale by animateFloatAsState(
            targetValue = if (isSelected) 1.08f else 1.0f,
            animationSpec = Motion.springSpec(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
            label = "BadgeScale",
        )

        Box(
            modifier = Modifier
                .scale(badgeScale)
                .size(24.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(bgColor)
                .border(1.5.dp, Color.White.copy(alpha = 0.92f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = isSelected,
                enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                    EnterTransition.None
                } else {
                    scaleIn(Motion.springSpec(dampingRatio = 0.65f, stiffness = 500f)) + fadeIn(Motion.exitTween(120))
                },
                exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                    ExitTransition.None
                } else {
                    scaleOut(Motion.exitTween(100)) + fadeOut(Motion.exitTween(100))
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}
