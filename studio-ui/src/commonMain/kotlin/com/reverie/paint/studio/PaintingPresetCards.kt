// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingPresetGridCard(
    name: String,
    thumbnail: @Composable () -> ImageBitmap?,
    isSelected: Boolean,
    isModified: Boolean = false,
    isBatchMode: Boolean = false,
    isChecked: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    itemGestureModifier: Modifier? = null,
    modifier: Modifier = Modifier,
) {
    val cellBg = when {
        isBatchMode && isChecked -> RevoTheme.colors.accent.copy(alpha = 0.28f)
        isSelected -> RevoTheme.colors.accent.copy(alpha = 0.32f)
        else -> RevoTheme.colors.panelHi.copy(alpha = 0.45f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(cellBg)
            .then(
                if (isSelected && !isBatchMode) {
                    Modifier.border(1.5.dp, RevoTheme.colors.accent, RoundedCornerShape(RevoTheme.corners.md))
                } else if (isBatchMode && isChecked) {
                    Modifier.border(
                        1.5.dp, RevoTheme.colors.accent.copy(alpha = 0.6f), RoundedCornerShape(RevoTheme.corners.md),
                    )
                } else Modifier
            )
            .then(
                itemGestureModifier ?: Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            )
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(RevoTheme.corners.sm))
                .background(RevoTheme.colors.panel.copy(alpha = 0.5f)),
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
                                    scaleX = 1.04f
                                    scaleY = 1.04f
                                }
                            } else Modifier
                        )
                        .clip(RoundedCornerShape(RevoTheme.corners.sm)),
                )
            }
            if (isBatchMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(3.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(
                            if (isChecked) RevoTheme.colors.accent else RevoTheme.colors.panel.copy(alpha = 0.85f),
                        )
                        .border(
                            1.dp, if (isChecked) RevoTheme.colors.accent else RevoTheme.colors.hairline, CircleShape,
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isChecked) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_check),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                }
            } else if (isModified) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(RevoTheme.colors.accent)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            name,
            color = when {
                isSelected && !isBatchMode -> RevoTheme.colors.accent
                isBatchMode && isChecked -> RevoTheme.colors.text
                else -> RevoTheme.colors.subText
            },
            fontSize = 10.sp,
            fontWeight = if (if (isBatchMode) isChecked else isSelected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 1.dp)
        )
    }
}

@Composable
fun PaintingStrokePreviewStrip(
    strokePreview: ImageBitmap?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.xs))
            .background(RevoTheme.colors.panel.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        if (strokePreview != null) {
            Image(
                bitmap = strokePreview,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = ColorFilter.tint(tint),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(RevoTheme.colors.subText.copy(alpha = 0.14f))
            )
        }
    }
}

@Composable
fun PaintingPresetTwoColumnCard(
    name: String,
    thumbnail: @Composable () -> ImageBitmap?,
    isSelected: Boolean,
    isFav: Boolean,
    isModified: Boolean = false,
    isBatchMode: Boolean = false,
    isChecked: Boolean = false,
    strokePreview: ImageBitmap? = null,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    itemGestureModifier: Modifier? = null,
    modifier: Modifier = Modifier,
) {
    val cellBg = when {
        isBatchMode && isChecked -> RevoTheme.colors.accent.copy(alpha = 0.28f)
        isSelected -> RevoTheme.colors.accent.copy(alpha = 0.30f)
        else -> RevoTheme.colors.panelHi.copy(alpha = 0.38f)
    }
    val previewTint = if (isSelected && !isBatchMode) RevoTheme.colors.accent else RevoTheme.colors.text

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(cellBg)
            .then(
                if (isSelected && !isBatchMode) {
                    Modifier.border(1.5.dp, RevoTheme.colors.accent, RoundedCornerShape(RevoTheme.corners.md))
                } else if (isBatchMode && isChecked) {
                    Modifier.border(
                        1.5.dp, RevoTheme.colors.accent.copy(alpha = 0.6f), RoundedCornerShape(RevoTheme.corners.md),
                    )
                } else Modifier
            )
            .then(
                itemGestureModifier ?: Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isBatchMode) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (isChecked) RevoTheme.colors.accent else Color.Transparent)
                        .border(
                            1.dp, if (isChecked) RevoTheme.colors.accent else RevoTheme.colors.hairline, CircleShape,
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isChecked) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_check),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(9.dp)
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
            Box(
                modifier = Modifier.size(20.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbnail()
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = name,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
                            .background(RevoTheme.colors.panel.copy(alpha = 0.5f))
                    )
                }
                if (isModified) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(1.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(RevoTheme.colors.accent)
                    )
                }
            }
            Spacer(Modifier.width(5.dp))
            Text(
                name,
                color = if (isSelected && !isBatchMode) RevoTheme.colors.accent else RevoTheme.colors.text,
                fontSize = 11.sp,
                fontWeight = if (isSelected && !isBatchMode) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isFav && !isBatchMode) {
                Spacer(Modifier.width(3.dp))
                Icon(
                    painter = painterResource(Res.drawable.ic_star_filled),
                    contentDescription = null,
                    tint = RevoTheme.colors.accent,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
        PaintingStrokePreviewStrip(
            strokePreview = strokePreview,
            tint = previewTint,
            modifier = Modifier.weight(1f)
        )
    }
}
