// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoCheckIcon
import top.reverienook.revo.ui.RevoTheme

/** Artwork, folders and templates share one indicator. Its parent owns input and semantics. */
@Composable
internal fun CardSelectionBadge(
    isSelectMode: Boolean,
    isSelected: Boolean,
    accent: Color,
    onAccent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    val motion = RevoTheme.motion
    AnimatedVisibility(
        visible = isSelectMode,
        enter = motion.popupEnterTransition(TransformOrigin.Center),
        exit = motion.popupExitTransition(TransformOrigin.Center),
        modifier = modifier,
    ) {
        val bgColor by animateColorAsState(
            targetValue = if (isSelected) accent else RevoTheme.colors.scrim.copy(alpha = 0.48f),
            animationSpec = motion.effects(),
            label = "BadgeBgColor",
        )
        val badgeScale by animateFloatAsState(
            targetValue = if (isSelected) 1.08f else 1.0f,
            animationSpec = motion.spatial(215, bounce = 0.20f, visibilityThreshold = 0.001f),
            visibilityThreshold = 0.001f,
            label = "BadgeScale",
        )
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = badgeScale
                    scaleY = badgeScale
                }
                .size(size)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(bgColor)
                .border(1.5.dp, Color.White.copy(alpha = 0.92f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            RevoCheckIcon(checked = isSelected, tint = onAccent, size = size * 0.625f)
        }
    }
}
