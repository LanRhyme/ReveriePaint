// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.CardSelectionBadge
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class FolderPreview(
    val image: ImageBitmap?,
    val aspect: Float? = null,
    val thumbnailScale: ContentScale = ContentScale.Fit,
    val thumbnailFraction: Float = 1f,
)

@Composable
fun GalleryFolderFrame(
    item0: FolderPreview,
    item1: FolderPreview,
    item2: FolderPreview,
    fanPress: Float,
    borderStrokeWidth: Dp,
    isFolderHovered: Boolean,
    isSelected: Boolean,
    isSelectMode: Boolean,
    colors: HomePalette,
    modifier: Modifier = Modifier,
    cover: GalleryCover? = null,
    rim: (Shape, Brush) -> Modifier = { shape, brush -> Modifier.border(0.75.dp, brush, shape) },
) {
    val motion = RevoTheme.motion
    val hoverRingWidth by animateDpAsState(
        targetValue = if (isFolderHovered) 3.dp else 0.dp,
        animationSpec = motion.springSpec(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "FolderHoverRingWidth",
    )
    val hoverRingAlpha by animateFloatAsState(
        targetValue = if (isFolderHovered) 1f else 0f,
        animationSpec = motion.exitTween(160),
        label = "FolderHoverRingAlpha",
    )
    val ringAlpha = if (borderStrokeWidth > 0.dp) 1f else hoverRingAlpha

    val thumb0 = item0.image
    val thumb1 = item1.image
    val thumb2 = item2.image
    val ratio0 = item0.aspect?.coerceIn(0.72f, 1.38f) ?: 1f
    val ratio1 = item1.aspect?.coerceIn(0.72f, 1.38f) ?: ratio0
    val ratio2 = item2.aspect?.coerceIn(0.72f, 1.38f) ?: ratio0

    val isDark = colors.isDarkTheme()
    val stackShape = RevoSmoothCornerShape(RevoTheme.corners.md)
    val hairlineBrush = remember(isDark) { artboardHairlineBrush(colors) }
    val backHairlineColor = if (isDark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.12f)
    val back1Fill = if (isDark) lerp(colors.panelHi, Color.White, 0.08f) else lerp(colors.panel, Color.Black, 0.07f)
    val back2Fill = if (isDark) lerp(colors.panelHi, Color.White, 0.14f) else lerp(colors.panel, Color.Black, 0.03f)
    val frontFill = if (thumb0 != null) {
        if (isDark) colors.panelHi else Color.White
    } else {
        colors.panelHi
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f),
        contentAlignment = Alignment.Center,
    ) {
        // Stacked layer 1 (左后散落卡片 — 适配 160dp 网格的清晰露角)
        Box(
            modifier = Modifier
                .fillMaxSize(0.83f)
                .aspectRatio(ratio2, matchHeightConstraintsFirst = ratio2 < 1.0f)
                .graphicsLayer {
                    rotationZ = -7.5f - 7.5f * fanPress
                    translationX = (-6.5).dp.toPx() - 6.dp.toPx() * fanPress
                    translationY = (-2.5).dp.toPx() - 4.dp.toPx() * fanPress
                }
                .shadow(
                    elevation = if (isDark) 7.dp else 5.dp,
                    shape = stackShape,
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.14f),
                    clip = false,
                )
                .clip(stackShape)
                .background(back1Fill)
                .border(0.75.dp, backHairlineColor, stackShape),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb2 != null) {
                Image(
                    bitmap = thumb2,
                    contentDescription = null,
                    contentScale = item2.thumbnailScale,
                    modifier = Modifier.fillMaxSize(item2.thumbnailFraction),
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Color.Black.copy(alpha = 0.14f),
                    ),
                )
            }
        }

        // Stacked layer 2 (右后散落卡片 — 适配 160dp 网格的清晰露角)
        Box(
            modifier = Modifier
                .fillMaxSize(0.84f)
                .aspectRatio(ratio1, matchHeightConstraintsFirst = ratio1 < 1.0f)
                .graphicsLayer {
                    rotationZ = 6.5f + 6.5f * fanPress
                    translationX = 6.5.dp.toPx() + 6.dp.toPx() * fanPress
                    translationY = (-2).dp.toPx() - 3.dp.toPx() * fanPress
                }
                .shadow(
                    elevation = if (isDark) 9.dp else 7.dp,
                    shape = stackShape,
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.44f else 0.16f),
                    clip = false,
                )
                .clip(stackShape)
                .background(back2Fill)
                .border(0.75.dp, backHairlineColor, stackShape),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb1 != null) {
                Image(
                    bitmap = thumb1,
                    contentDescription = null,
                    contentScale = item1.thumbnailScale,
                    modifier = Modifier.fillMaxSize(item1.thumbnailFraction),
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Color.Black.copy(alpha = 0.06f),
                    ),
                )
            }
        }

        // Foreground main folder cover (顶层主封面)
        val finalRingWidth = maxOf(hoverRingWidth, borderStrokeWidth)
        val coverHoverLift by animateFloatAsState(
            targetValue = if (isFolderHovered) 1f else 0f,
            animationSpec = motion.enterSpring(),
            label = "FolderCoverHoverLift",
        )
        Box(
            modifier = cover.whenLoaded(thumb0 != null)
                .fillMaxSize(0.87f)
                .aspectRatio(ratio0, matchHeightConstraintsFirst = ratio0 < 1.0f)
                .graphicsLayer {
                    rotationZ = -0.5f - 1.3f * fanPress
                    translationY = 2.dp.toPx() - 4.dp.toPx() * fanPress - 2.dp.toPx() * coverHoverLift
                }
                .shadow(
                    elevation = if (isDark) 13.dp else 10.dp,
                    shape = stackShape,
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.48f else 0.18f),
                    clip = false,
                )
                .clip(stackShape)
                .liquidSheen(trigger = isSelected)
                .background(frontFill)
                .then(
                    if (finalRingWidth > 0.dp) {
                        Modifier.border(
                            width = finalRingWidth,
                            color = colors.accent.copy(alpha = ringAlpha),
                            shape = stackShape,
                        )
                    } else {
                        rim(stackShape, hairlineBrush)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb0 != null) {
                Image(
                    bitmap = thumb0,
                    contentDescription = null,
                    contentScale = item0.thumbnailScale,
                    modifier = Modifier.fillMaxSize(item0.thumbnailFraction),
                )
            } else {
                val innerFolderShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                        .clip(innerFolderShape)
                        .background(colors.panel.copy(alpha = 0.55f))
                        .border(0.5.dp, hairlineBrush, innerFolderShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_folders),
                            contentDescription = null,
                            tint = colors.subText.copy(alpha = 0.7f),
                            modifier = Modifier.size(30.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(Res.string.gallery_badge_stack),
                            color = colors.subText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // 多选模式勾选角标 (贴合顶层主封面右下角)
            CardSelectionBadge(
                isSelectMode, isSelected, colors.accent, colors.onAccent,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
            )
        }

        // Drop hint badge when dragging project over folder
        AnimatedVisibility(
            visible = isFolderHovered,
            enter = if (motion == RevoMotion.Off) {
                EnterTransition.None
            } else {
                scaleIn(
                    motion.springSpec(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow),
                    initialScale = 0.8f,
                ) + fadeIn(motion.exitTween(140))
            },
            exit = if (motion == RevoMotion.Off) {
                ExitTransition.None
            } else {
                scaleOut(motion.exitTween(120), targetScale = 0.9f) + fadeOut(motion.exitTween(100))
            },
            modifier = Modifier.align(Alignment.Center),
        ) {
            Row(
                modifier = Modifier
                    .shadow(10.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(colors.panel.copy(alpha = 0.96f))
                    .border(0.75.dp, studioHairlineBrush(colors), CircleShape)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_folders),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(Res.string.gallery_drag_drop_to_stack),
                    color = colors.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
