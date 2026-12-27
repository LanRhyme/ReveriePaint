/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import top.reverienook.revo.ui.liquidHighlight
import top.reverienook.revo.ui.pressScale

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
