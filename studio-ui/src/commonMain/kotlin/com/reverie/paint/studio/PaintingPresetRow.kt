// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Host supplies decoded thumbnails, optional stroke strips and platform gestures. */
@Composable
fun PaintingPresetRow(
    name: String,
    isSelected: Boolean,
    isFav: Boolean,
    thumbnail: @Composable () -> ImageBitmap?,
    onClick: () -> Unit,
    onToggleFav: () -> Unit,
    modifier: Modifier = Modifier,
    isModified: Boolean = false,
    isBatchMode: Boolean = false,
    isChecked: Boolean = false,
    translatedName: String? = null,
    subtitleText: String? = null,
    showStroke: Boolean = false,
    showIcon: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    itemGestureModifier: Modifier? = null,
    preview: @Composable (Modifier, Color) -> Unit = { _, _ -> },
) {
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.md)
    val favoriteIcon = if (isFav) Res.drawable.ic_star_filled else Res.drawable.ic_star
    val favoriteLabel = stringResource(if (isFav) Res.string.brush_fav_remove else Res.string.brush_fav_add)
    val rowHeight = if (showStroke) 50.dp else 40.dp
    val cellBg = when {
        isBatchMode && isChecked -> colors.accent.copy(alpha = 0.28f)
        isSelected -> colors.accent.copy(alpha = 0.30f)
        else -> colors.panelHi.copy(alpha = 0.35f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
            .clip(shape)
            .background(cellBg)
            .then(
                if (isSelected && !isBatchMode) {
                    Modifier.border(1.5.dp, colors.accent, shape)
                } else if (isBatchMode && isChecked) {
                    Modifier.border(1.5.dp, colors.accent.copy(alpha = 0.6f), shape)
                } else Modifier
            )
            .then(
                itemGestureModifier ?: Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            )
            .padding(
                start = if (showIcon) 5.dp else 8.dp,
                end = if (showStroke) 6.dp else 4.dp,
                top = if (showStroke) 4.dp else 3.dp,
                bottom = if (showStroke) 4.dp else 3.dp,
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isBatchMode) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (isChecked) colors.accent else Color.Transparent)
                    .border(1.5.dp, if (isChecked) colors.accent else colors.hairline, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isChecked) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_check),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
        }

        if (showIcon) {
            val iconSize = if (showStroke) 40.dp else 34.dp
            Box(
                modifier = Modifier.size(iconSize),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbnail()
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = name,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (isSelected && !isBatchMode) {
                                    Modifier.graphicsLayer {
                                        scaleX = 1.05f
                                        scaleY = 1.05f
                                    }
                                } else Modifier
                            )
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                            .background(colors.panelHi)
                    )
                }
                if (isModified) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                    )
                }
            }
            Spacer(Modifier.width(if (showStroke) 7.dp else 8.dp))
        }

        val inUseText = if (isSelected && !isBatchMode) stringResource(Res.string.brush_in_use_hint) else null
        val fullSubtitle = remember(translatedName, inUseText, subtitleText) {
            val parts = mutableListOf<String>()
            if (translatedName != null) {
                parts.add(translatedName)
            }
            if (inUseText != null) {
                parts.add(inUseText)
            }
            if (subtitleText != null) {
                parts.add(subtitleText)
            }
            if (parts.isNotEmpty()) parts.joinToString(" · ") else null
        }

        if (showStroke) {
            val primaryColor = if (isSelected && !isBatchMode) colors.accent else colors.text
            val secondaryColor = if (isSelected && !isBatchMode) {
                colors.accent.copy(alpha = 0.8f)
            } else {
                colors.subText.copy(alpha = 0.72f)
            }
            val titleText = remember(name, fullSubtitle, primaryColor, secondaryColor, isSelected, isBatchMode) {
                buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            color = primaryColor,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected && !isBatchMode) FontWeight.Bold else FontWeight.Medium,
                        )
                    ) {
                        append(name)
                    }
                    if (fullSubtitle != null) {
                        withStyle(
                            SpanStyle(
                                color = secondaryColor,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Normal,
                            )
                        ) {
                            append("  ")
                            append(fullSubtitle)
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!showIcon && isModified) {
                        Box(
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                        )
                    }
                    Text(
                        text = titleText,
                        fontSize = 11.5.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!isBatchMode) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onToggleFav),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(favoriteIcon),
                                contentDescription = favoriteLabel,
                                tint = if (isFav) colors.accent else colors.subText.copy(alpha = 0.30f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                val previewTint = if (isSelected && !isBatchMode) colors.accent else colors.text
                preview(Modifier.weight(1f), previewTint)
            }
        } else {
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    color = if (isSelected && !isBatchMode) colors.accent else colors.text,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    fontWeight = if (isSelected && !isBatchMode) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (fullSubtitle != null) {
                    Text(
                        fullSubtitle,
                        color = if (isSelected && !isBatchMode) colors.accent.copy(alpha = 0.85f)
                            else colors.subText.copy(alpha = 0.75f),
                        fontSize = 9.5.sp,
                        lineHeight = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Star button (hidden in batch mode)
            if (!isBatchMode) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleFav),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(favoriteIcon),
                        contentDescription = favoriteLabel,
                        tint = if (isFav) colors.accent else colors.subText.copy(alpha = 0.35f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}
