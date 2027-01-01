// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.studio.paintingPlural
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlin.time.Clock
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun BoxScope.AnimationBadge(dense: Boolean = false) {
    GalleryBadge(
        stringResource(Res.string.gallery_badge_anim), painterResource(Res.drawable.ic_clock),
        Color(0xFF141418).copy(alpha = .68f), Color.White, Color.White.copy(alpha = .16f), dense,
        Modifier.align(Alignment.TopEnd).padding(6.dp),
    )
}

@Composable
internal fun ArtworkAnimation.playbackLabel(): String =
    paintingPlural(Res.plurals.gallery_playback_frames, frames, frames, fps)

@Composable
fun GalleryArtworkFrame(
    thumb: ImageBitmap?,
    aspect: Float,
    cardRingWidth: Dp,
    selectTint: Color,
    isSelected: Boolean = false,
    isSelectMode: Boolean = false,
    isMergePending: Boolean = false,
    isMergeTarget: Boolean = false,
    colors: HomePalette,
    modifier: Modifier = Modifier,
    thumbnailScale: ContentScale = ContentScale.Fit,
    thumbnailFraction: Float = 1f,
    cover: GalleryCover? = null,
    rim: (Shape, Brush) -> Modifier = { shape, brush -> Modifier.border(0.75.dp, brush, shape) },
    badges: @Composable BoxScope.() -> Unit = {},
) {
    val motion = RevoTheme.motion
    val rawRatio = aspect.coerceIn(0.52f, 1.90f)
    val thumbFade by animateFloatAsState(
        targetValue = if (thumb != null) 1f else 0f,
        animationSpec = motion.exitTween(240),
        label = "ThumbFade",
    )
    // 400ms 互叠合并倒计时进度环
    val mergeProgress = remember { Animatable(0f) }
    LaunchedEffect(isMergePending, motion) {
        if (isMergePending && motion != RevoMotion.Off) {
            mergeProgress.snapTo(0f)
            mergeProgress.animateTo(1f, tween(GALLERY_MERGE_MILLIS, easing = LinearEasing))
        } else {
            mergeProgress.snapTo(if (isMergePending) 1f else 0f)
        }
    }
    // 拖拽互叠合并提示脉冲光圈
    val mergePulse by animateFloatAsState(
        targetValue = if (isMergeTarget) 1.07f else 1.0f,
        animationSpec = motion.springSpec(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "MergePulse",
    )
    val isDark = colors.isDarkTheme()
    val artShape = RevoSmoothCornerShape(RevoTheme.corners.md)
    val hairlineBrush = remember(isDark) { artboardHairlineBrush(colors) }
    val backdropColor = if (thumb != null) {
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
        Box(
            modifier = cover.whenLoaded(thumb != null)
                .fillMaxSize(0.92f)
                .graphicsLayer {
                    val pendingScale = if (isMergePending) 1f + 0.035f * mergeProgress.value else 1f
                    val s = mergePulse * pendingScale
                    scaleX = s
                    scaleY = s
                    if (isMergePending) {
                        rotationZ = 3.5f * mergeProgress.value
                    }
                }
                .aspectRatio(rawRatio, matchHeightConstraintsFirst = rawRatio < 1.0f)
                .shadow(
                    elevation = if (isMergeTarget) 16.dp else if (isDark) 10.dp else 8.dp,
                    shape = artShape,
                    spotColor = if (isMergeTarget) {
                        colors.accent.copy(alpha = 0.45f)
                    } else {
                        Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f)
                    },
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.08f),
                    clip = false,
                )
                .clip(artShape)
                .liquidSheen(trigger = isSelected)
                .background(backdropColor)
                .then(
                    if (isMergeTarget) {
                        Modifier.border(2.5.dp, colors.accent, artShape)
                    } else if (isMergePending) {
                        Modifier.border(
                             1.5.dp, colors.accent.copy(alpha = 0.45f + 0.45f * mergeProgress.value), artShape,
                        )
                    } else if (cardRingWidth > 0.dp) {
                        Modifier.border(cardRingWidth, colors.accent, artShape)
                    } else {
                        rim(artShape, hairlineBrush)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = null,
                    contentScale = thumbnailScale,
                    modifier = Modifier
                        .fillMaxSize(thumbnailFraction)
                        .graphicsLayer {
                            val settle = 0.985f + 0.015f * thumbFade
                            alpha = thumbFade
                            scaleX = settle
                            scaleY = settle
                        },
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_canvas_tab),
                        contentDescription = null,
                        tint = colors.subText.copy(alpha = 0.45f),
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            // 选中蒙层
            Box(modifier = Modifier.fillMaxSize().background(selectTint))
            badges()
            // 多选模式勾选角标 (贴合画框右下角)
            GallerySelectionBadge(
                isSelectMode = isSelectMode,
                isSelected = isSelected,
                colors = colors,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(7.dp),
            )
        }
        // 400ms 合并蓄力环形进度指示
        AnimatedVisibility(
            visible = isMergePending && !isMergeTarget,
            enter = if (motion == RevoMotion.Off) {
                EnterTransition.None
            } else {
                scaleIn(initialScale = 0.75f, animationSpec = motion.enterSpring()) + fadeIn(motion.exitTween(120))
            },
            exit = if (motion == RevoMotion.Off) {
                ExitTransition.None
            } else {
                fadeOut(motion.exitTween(80))
            },
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .shadow(8.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(colors.panel.copy(alpha = 0.94f)),
                contentAlignment = Alignment.Center,
            ) {
                val trackColor = colors.accent.copy(alpha = 0.22f)
                val arcColor = colors.accent
                Canvas(modifier = Modifier.fillMaxSize().padding(3.5.dp)) {
                    val strokeW = 2.5.dp.toPx()
                    drawCircle(
                        color = trackColor,
                        style = Stroke(width = strokeW),
                    )
                    drawArc(
                        color = arcColor,
                        startAngle = -90f,
                        sweepAngle = 360f * mergeProgress.value,
                        useCenter = false,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round),
                    )
                }
                Icon(
                    painter = painterResource(Res.drawable.ic_folder_plus),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        // 互叠合成新画集浮动提示徽章
        AnimatedVisibility(
            visible = isMergeTarget,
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
                    painter = painterResource(Res.drawable.ic_folder_plus),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(Res.string.gallery_drag_merge_stack),
                    color = colors.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun GallerySelectionBadge(
    isSelectMode: Boolean,
    isSelected: Boolean,
    colors: HomePalette,
    modifier: Modifier = Modifier,
) {
    val motion = RevoTheme.motion
    AnimatedVisibility(
        visible = isSelectMode,
        enter = if (motion == RevoMotion.Off) {
            EnterTransition.None
        } else {
            scaleIn(motion.springSpec(dampingRatio = 0.7f, stiffness = 400f)) + fadeIn(motion.exitTween(160))
        },
        exit = if (motion == RevoMotion.Off) {
            ExitTransition.None
        } else {
            scaleOut(motion.exitTween(120)) + fadeOut(motion.exitTween(120))
        },
        modifier = modifier,
    ) {
        val bgColor by animateColorAsState(
            targetValue = if (isSelected) colors.accent else Color(0xFF141418).copy(alpha = 0.48f),
            animationSpec = motion.exitTween(180),
            label = "BadgeBgColor",
        )
        val badgeScale by animateFloatAsState(
            targetValue = if (isSelected) 1.08f else 1.0f,
            animationSpec = motion.springSpec(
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
                enter = if (motion == RevoMotion.Off) {
                    EnterTransition.None
                } else {
                    scaleIn(motion.springSpec(dampingRatio = 0.65f, stiffness = 500f)) + fadeIn(motion.exitTween(120))
                },
                exit = if (motion == RevoMotion.Off) {
                    ExitTransition.None
                } else {
                    scaleOut(motion.exitTween(100)) + fadeOut(motion.exitTween(100))
                },
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
fun GalleryMetadata(
    title: String,
    colors: HomePalette,
    dimensions: String?,
    subtitle: String?,
    onTitleClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    showDetails: Boolean = true,
    dense: Boolean = false,
    autoSaved: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val motion = RevoTheme.motion
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(if (dense) 6.dp else 9.dp))
        // 标题行: 点击弹出重命名对话框
        Box(
            modifier = Modifier
                .clip(RevoTheme.corners.smoothShape(6.dp))
                .combinedClickable(
                    enabled = true,
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onTitleClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = if (dense) 2.dp else 6.dp, vertical = 1.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = if (dense) 12.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 副标题行: 居中展示尺寸、笔画或相对时间 / 自动保存状态 / 画集作品数 (可由右上角菜单切换显隐)
        AnimatedVisibility(
            visible = showDetails,
            enter = motion.expandEnter(),
            exit = motion.collapseExit(),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(2.dp))
                val metaFontSize = if (dense) 10.sp else 11.sp
                if (autoSaved) {
                    val info = listOfNotNull(dimensions, subtitle).joinToString(" · ")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(colors.accent),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = info,
                            color = colors.accent,
                            fontSize = metaFontSize,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    val metaLine = listOfNotNull(dimensions, subtitle).joinToString(" · ")
                    if (metaLine.isNotEmpty()) {
                        Text(
                            text = metaLine,
                            color = colors.subText.copy(alpha = 0.80f),
                            fontSize = metaFontSize,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun gallerySubtitle(strokes: Int, modified: Long): String? {
    if (strokes > 0) return paintingPlural(Res.plurals.gallery_stroke_count, strokes, strokes)
    if (modified <= 0L) return null
    val minutes = (Clock.System.now().toEpochMilliseconds() - modified).coerceAtLeast(0L) / 60_000L
    return when {
        minutes < 1 -> stringResource(Res.string.gallery_time_just_now)
        minutes < 60 -> stringResource(Res.string.gallery_time_minutes_ago, minutes.toInt())
        minutes < 1440 -> stringResource(Res.string.gallery_time_hours_ago, (minutes / 60).toInt())
        minutes < 7 * 1440 -> stringResource(Res.string.gallery_time_days_ago, (minutes / 1440).toInt())
        else -> remember(modified) { galleryDate(modified, compact = true) }
    }
}
