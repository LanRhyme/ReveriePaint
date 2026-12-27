// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun GalleryFolderBackPill(
    folderName: String,
    itemCount: Int,
    isDragging: Boolean,
    isExitDrop: Boolean,
    colors: HomePalette,
    surface: @Composable () -> Modifier,
    onExitFolder: () -> Unit,
    onBounds: (Rect) -> Unit,
) {
    val motion = RevoTheme.motion
    val interaction = remember { MutableInteractionSource() }
    val pillScale by animateFloatAsState(
        targetValue = if (isExitDrop) 1.04f else 1f,
        animationSpec = motion.enterSpring(),
        label = "FolderPillDropScale",
    )
    val dragHintAlpha = if (!isDragging || motion == RevoMotion.Off) {
        0.85f
    } else {
        val pulseTransition = rememberInfiniteTransition(label = "FolderExitHintPulse")
        val animated by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.92f,
            animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "FolderExitHintAlpha",
        )
        animated
    }

    val pillShape = CircleShape
    val surfaceModifier = if (isExitDrop) {
        Modifier
            .shadow(10.dp, pillShape, spotColor = colors.accent.copy(alpha = 0.40f), clip = false)
            .clip(pillShape)
            .background(colors.accent)
            .border(1.5.dp, colors.onAccent.copy(alpha = 0.55f), pillShape)
    } else {
        surface()
            .then(
                if (isDragging) {
                    Modifier.border(1.5.dp, colors.accent.copy(alpha = dragHintAlpha), pillShape)
                } else {
                    Modifier
                },
            )
    }

    val fgColor by animateColorAsState(
        targetValue = if (isExitDrop) colors.onAccent else colors.text,
        animationSpec = motion.exitTween(150),
        label = "FolderPillFg",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .graphicsLayer {
                scaleX = pillScale
                scaleY = pillScale
            }
            .height(42.dp)
            .pressScale(interaction, pressedScale = 0.95f)
            .then(surfaceModifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onExitFolder,
            )
            .padding(horizontal = 12.dp),
    ) {
        Icon(
            painter = painterResource(
                if (isExitDrop || isDragging) Res.drawable.ic_external_link else Res.drawable.ic_arrow_left,
            ),
            contentDescription = stringResource(Res.string.common_back),
            tint = if (isDragging && !isExitDrop) colors.accent else fgColor,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                isExitDrop -> stringResource(Res.string.gallery_drag_move_out)
                isDragging -> stringResource(Res.string.gallery_drag_exit_hint)
                else -> folderName
            },
            color = if (isDragging && !isExitDrop) colors.accent else fgColor,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
        if (!isExitDrop && !isDragging) {
            Spacer(Modifier.width(7.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.panelHi.copy(alpha = 0.85f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "$itemCount",
                    color = colors.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
fun GallerySelectionActions(
    colors: HomePalette,
    selectedCount: Int,
    canShareOrDuplicate: Boolean,
    surface: @Composable () -> Modifier,
    deleteText: String = stringResource(Res.string.common_delete),
    deleteColor: Color = RevoTheme.colors.error,
    onShare: (() -> Unit)? = null,
    onDuplicate: (() -> Unit)? = null,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onCopyFiles: (() -> Unit)? = null,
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
                .then(surface())
                .then(if (onCopyFiles != null) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (onShare != null) {
                SelectionActionButton(
                    iconRes = Res.drawable.ic_share,
                    label = stringResource(Res.string.common_share),
                    colors = colors,
                    enabled = canShare,
                    onClick = onShare,
                )
                ActionDivider(colors)
            }
            if (onCopyFiles != null) {
                SelectionActionButton(
                    iconRes = Res.drawable.ic_copy,
                    label = stringResource(Res.string.gallery_copy_files),
                    colors = colors,
                    enabled = hasSelection,
                    onClick = onCopyFiles,
                )
                ActionDivider(colors)
            }
            if (onDuplicate != null) {
                SelectionActionButton(
                    iconRes = if (onCopyFiles != null) Res.drawable.ic_copy_new else Res.drawable.ic_copy,
                    label = stringResource(
                        if (onCopyFiles != null) Res.string.home_draft_duplicate else Res.string.common_copy,
                    ),
                    colors = colors,
                    enabled = canDuplicate,
                    onClick = onDuplicate,
                )
                ActionDivider(colors)
            }
            SelectionActionButton(
                iconRes = Res.drawable.ic_folder_symlink,
                label = stringResource(Res.string.common_move),
                colors = colors,
                enabled = canMove,
                onClick = onMove,
            )
            ActionDivider(colors)
            SelectionActionButton(
                iconRes = Res.drawable.ic_trash,
                label = deleteText,
                colors = colors,
                tint = deleteColor,
                enabled = canDelete,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun SelectionActionButton(
    iconRes: DrawableResource,
    label: String,
    colors: HomePalette,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = colors.accent,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor by animateColorAsState(
        targetValue = if (enabled) tint else colors.subText.copy(alpha = 0.38f),
        animationSpec = RevoTheme.motion.exitTween(180),
        label = "ActionBtnColor",
    )
    val haptic = LocalHapticFeedback.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .pressScale(interactionSource, pressedScale = if (enabled) 0.92f else 1.0f)
            .clip(CircleShape)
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
private fun ActionDivider(colors: HomePalette) {
    val isDark = colors.panel.luminance() < 0.5f
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(16.dp)
            .background((if (isDark) Color.White else Color.Black).copy(alpha = 0.10f))
    )
}
