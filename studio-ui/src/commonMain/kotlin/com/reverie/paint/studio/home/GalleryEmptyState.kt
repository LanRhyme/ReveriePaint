// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

fun HomePalette.isDarkTheme(): Boolean = panel.luminance() < 0.5f

fun studioHairlineBrush(colors: HomePalette): Brush =
    if (colors.isDarkTheme()) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.04f),
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.65f),
                Color.Black.copy(alpha = 0.08f),
            ),
        )
    }

fun artboardHairlineBrush(colors: HomePalette): Brush =
    if (colors.isDarkTheme()) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.18f),
                Color.White.copy(alpha = 0.06f),
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.Black.copy(alpha = 0.09f),
                Color.Black.copy(alpha = 0.06f),
            ),
        )
    }

@Composable
fun GalleryEmptyState(
    colors: HomePalette,
    isSearching: Boolean,
    isInFolder: Boolean,
    onCreateNew: () -> Unit,
    onImport: () -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = RevoTheme.motion
    val isDark = colors.isDarkTheme()
    val enterAnim = remember(isSearching, isInFolder) {
        Animatable(if (motion == RevoMotion.Off) 1f else 0f)
    }
    LaunchedEffect(isSearching, isInFolder) {
        if (motion == RevoMotion.Off) {
            enterAnim.snapTo(1f)
        } else {
            enterAnim.animateTo(1f, motion.enterSpring())
        }
    }
    val iconRes = when {
        isSearching -> Res.drawable.ic_search
        isInFolder -> Res.drawable.ic_folders
        else -> Res.drawable.ic_canvas_tab
    }
    val titleText = when {
        isSearching -> stringResource(Res.string.gallery_empty_search_title)
        isInFolder -> stringResource(Res.string.gallery_empty_stack_title)
        else -> stringResource(Res.string.gallery_empty_main_title)
    }
    val descText = when {
        isSearching -> stringResource(Res.string.gallery_empty_search_desc)
        isInFolder -> stringResource(Res.string.gallery_empty_stack_desc)
        else -> stringResource(Res.string.gallery_empty_main_desc)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = enterAnim.value
                translationY = (1f - enterAnim.value) * 18.dp.toPx()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            // Layered studio artboard emblem
            Box(
                modifier = Modifier.size(116.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    colors.accent.copy(alpha = if (isDark) 0.16f else 0.12f),
                                    Color.Transparent,
                                ),
                            ),
                            shape = CircleShape,
                        ),
                )
                val backCardColor = if (isDark) lerp(colors.panelHi, colors.bg, 0.35f)
                else lerp(colors.panel, Color.Black, 0.04f)
                val backCardShape = RoundedCornerShape(RevoTheme.corners.card)
                val frontCardShape = RoundedCornerShape(RevoTheme.corners.card)
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .graphicsLayer {
                            rotationZ = -11f
                            translationX = (-14).dp.toPx()
                            translationY = 4.dp.toPx()
                        }
                        .clip(backCardShape)
                        .background(backCardColor)
                        .border(0.75.dp, artboardHairlineBrush(colors), backCardShape),
                )
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .graphicsLayer {
                            rotationZ = 9f
                            translationX = 14.dp.toPx()
                            translationY = (-3).dp.toPx()
                        }
                        .clip(backCardShape)
                        .background(colors.panelHi)
                        .border(0.75.dp, artboardHairlineBrush(colors), backCardShape),
                )
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .shadow(
                            elevation = if (isDark) 14.dp else 10.dp,
                            shape = frontCardShape,
                            spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.14f),
                            clip = false,
                        )
                        .clip(frontCardShape)
                        .background(colors.panel)
                        .border(0.75.dp, studioHairlineBrush(colors), frontCardShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = titleText,
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = descText,
                color = colors.subText,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 280.dp),
            )
            if (!isInFolder || isSearching) {
                Spacer(Modifier.height(22.dp))
                if (isSearching) {
                    EmptyStatePillButton(
                        text = stringResource(Res.string.gallery_empty_clear_search),
                        iconRes = Res.drawable.ic_x,
                        primary = false,
                        colors = colors,
                        onClick = onClearSearch,
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EmptyStatePillButton(
                            text = stringResource(Res.string.home_new_canvas),
                            iconRes = Res.drawable.ic_plus,
                            primary = true,
                            colors = colors,
                            onClick = onCreateNew,
                        )
                        EmptyStatePillButton(
                            text = stringResource(Res.string.common_import),
                            iconRes = Res.drawable.ic_import,
                            primary = false,
                            colors = colors,
                            onClick = onImport,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStatePillButton(
    text: String,
    iconRes: DrawableResource,
    primary: Boolean,
    colors: HomePalette,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val bgColor = if (primary) colors.accent else colors.panelHi
    val fgColor = if (primary) colors.onAccent else colors.text
    val highlight = if (primary) Color.White else colors.accent
    Row(
        modifier = Modifier
            .pressScale(interaction, pressedScale = 0.94f)
            .then(
                if (primary) {
                    Modifier.shadow(
                        elevation = 10.dp,
                        shape = CircleShape,
                        spotColor = colors.accent.copy(alpha = 0.35f),
                        clip = false,
                    )
                } else {
                    Modifier
                },
            )
            .clip(CircleShape)
            .background(bgColor)
            .then(
                if (!primary) {
                    Modifier.border(0.75.dp, studioHairlineBrush(colors), CircleShape)
                } else {
                    Modifier
                },
            )
            .liquidHighlight(interaction, highlight, radius = 36.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = fgColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = text,
            color = fgColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
