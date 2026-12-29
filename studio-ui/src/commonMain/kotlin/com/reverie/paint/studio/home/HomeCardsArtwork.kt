// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.studio.paintingPlural
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

data class HeroImage(val bitmap: ImageBitmap, val edgeMatColor: Color? = null)

@Composable
fun EaselSpotlightCard(
    colors: HomePalette,
    backdrop: Modifier?,
    heroProject: HomeArtwork?,
    recentArtworks: List<HomeArtwork>,
    isPhone: Boolean,
    preview: @Composable (HomeArtwork) -> HeroImage?,
    thumbnail: @Composable (HomeArtwork) -> ImageBitmap?,
    onSelectProject: (HomeArtwork) -> Unit,
    onContinueProject: (HomeArtwork, Rect?) -> Unit,
    onStartNew: () -> Unit,
    modifier: Modifier = Modifier,
    formatDuration: (Long) -> String,
    thumbnailScale: (HomeArtwork) -> ContentScale = { ContentScale.Fit },
    thumbnailFraction: (HomeArtwork) -> Float = { 1f },
    badges: @Composable BoxScope.() -> Unit = {},
) {
    val motion = RevoTheme.motion
    val spotlightBounds = remember { object { var rect: Rect? = null } }
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = RevoSmoothCornerShape(RevoTheme.corners.panel),
        contentPadding = PaddingValues(if (isPhone) 12.dp else 16.dp),
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                spotlightBounds.rect = coords.boundsInRoot()
            },
    ) {
        if (heroProject == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (isPhone) 20.dp else 44.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_brush),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(25.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(Res.string.home_hero_empty_title),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(Res.string.home_hero_empty_desc),
                    color = colors.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(18.dp))
                LaunchCapsuleButton(
                    colors = colors,
                    label = stringResource(Res.string.home_hero_empty_cta),
                    iconRes = Res.drawable.ic_plus,
                    compact = isPhone,
                    onClick = onStartNew,
                )
            }
            return@HomeCardSurface
        }

        val isDark = colors.panel.luminance() < 0.5f
        val previewShape = RevoSmoothCornerShape(RevoTheme.corners.card)
        val previewInteraction = remember { MutableInteractionSource() }
        val heroPreview = preview(heroProject)
        val matBg = heroPreview?.edgeMatColor ?: colors.panelHi.copy(alpha = 0.45f)

        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (isPhone) 16f / 10f else 16f / 10.5f)
                    .pressScale(previewInteraction)
                    .clip(previewShape)
                    .background(matBg)
                    .clickable(
                        interactionSource = previewInteraction,
                        indication = null,
                    ) {
                        onContinueProject(heroProject, spotlightBounds.rect)
                    },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = heroPreview,
                    transitionSpec = {
                        if (motion == RevoMotion.Off) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(motion.exitTween(220)) togetherWith fadeOut(motion.exitTween(180))
                        }
                    },
                    label = "HeroArtworkPreview",
                ) { target ->
                    if (target != null) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Image(
                                bitmap = target.bitmap,
                                contentDescription = heroProject.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (isDark && (target.edgeMatColor?.luminance() ?: 0f) > 0.72f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.06f)),
                                )
                            }
                        }
                    } else {
                        Icon(
                            painter = painterResource(Res.drawable.ic_brush),
                            contentDescription = null,
                            tint = colors.subText.copy(alpha = 0.4f),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }

                badges()
            }

            Spacer(Modifier.height(if (isPhone) 12.dp else 14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = heroProject.name,
                        color = colors.text,
                        fontSize = if (isPhone) 17.sp else 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    val metaParts = buildList {
                        if (heroProject.width > 0 && heroProject.height > 0) {
                            add("${heroProject.width}×${heroProject.height}")
                        }
                        if (heroProject.layers > 0) {
                            val layers = heroProject.layers
                            add(paintingPlural(Res.plurals.home_hero_layers_count, layers, layers))
                        }
                        if (heroProject.seconds > 0L) {
                            add(formatDuration(heroProject.seconds))
                        }
                    }
                    Text(
                        text = metaParts.joinToString(" · "),
                        color = colors.subText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(12.dp))

                LaunchCapsuleButton(
                    colors = colors,
                    label = stringResource(Res.string.home_hero_continue),
                    iconRes = Res.drawable.ic_brush,
                    compact = isPhone,
                    onClick = { onContinueProject(heroProject, spotlightBounds.rect) },
                )
            }

            if (recentArtworks.size > 1) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.home_hero_recent_switcher),
                        color = colors.subText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(recentArtworks, key = { it.key }) { item ->
                            val selected = item.key == heroProject.key
                            val thumb = thumbnail(item)
                            val slotShape = RevoSmoothCornerShape(RevoTheme.corners.xs)
                            Box(
                                modifier = Modifier
                                    .size(if (isPhone) 32.dp else 36.dp)
                                    .clip(slotShape)
                                    .background(colors.panelHi.copy(alpha = 0.45f))
                                    .border(
                                        width = if (selected) 1.8.dp else 0.75.dp,
                                        color = if (selected) colors.accent else colors.hairline,
                                        shape = slotShape,
                                    )
                                    .clickable { onSelectProject(item) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription = item.name,
                                        contentScale = thumbnailScale(item),
                                        alpha = if (selected) 1f else 0.65f,
                                        modifier = Modifier.fillMaxSize(thumbnailFraction(item)),
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_brush),
                                        contentDescription = null,
                                        tint = colors.subText,
                                        modifier = Modifier.size(14.dp),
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

@Composable
private fun LaunchCapsuleButton(
    colors: HomePalette,
    label: String,
    iconRes: DrawableResource,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isDark = colors.panel.luminance() < 0.5f

    Row(
        modifier = Modifier
            .pressScale(interactionSource)
            .shadow(
                elevation = 10.dp,
                shape = CircleShape,
                spotColor = colors.accent.copy(alpha = if (isDark) 0.30f else 0.24f),
                clip = false,
            )
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(colors.accent, colors.accentHi),
                ),
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(
                horizontal = if (compact) 14.dp else 17.dp,
                vertical = if (compact) 9.dp else 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 7.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.onAccent,
            modifier = Modifier.size(if (compact) 15.dp else 16.dp),
        )
        Text(
            text = label,
            color = colors.onAccent,
            fontSize = if (compact) 12.5.sp else 13.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}
