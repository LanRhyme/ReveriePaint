// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.*
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

data class QuickCanvasPreset(
    val id: String,
    val labelRes: StringResource,
    val width: Int,
    val height: Int,
    val animation: Boolean = false,
    val infinite: Boolean = false,
)

private fun quickCanvasPresets(infinite: IntSize?, animation: Boolean) = listOfNotNull(
    QuickCanvasPreset("square", Res.string.home_quick_preset_square, 2048, 2048),
    infinite?.let {
        QuickCanvasPreset("infinite", Res.string.infinite_canvas_name, it.width, it.height, infinite = true)
    },
    QuickCanvasPreset("a4", Res.string.home_quick_preset_a4, 2480, 3508),
    QuickCanvasPreset("landscape", Res.string.home_quick_preset_landscape, 2560, 1440),
    QuickCanvasPreset("phone", Res.string.home_quick_preset_phone, 1440, 3200),
    if (animation) {
        QuickCanvasPreset("animation", Res.string.home_quick_preset_animation, 1920, 1080, animation = true)
    } else null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickCanvasCard(
    colors: HomePalette,
    backdrop: Modifier?,
    onLaunchPreset: (QuickCanvasPreset) -> Unit,
    onOpenTemplates: (() -> Unit)? = null,
    onOpenCustomCreate: () -> Unit,
    infinite: IntSize? = null,
    animation: Boolean = false,
    modifier: Modifier = Modifier,
) {
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = RoundedCornerShape(RevoTheme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(Res.string.home_quick_start_title),
                color = colors.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val presets = remember(infinite, animation) { quickCanvasPresets(infinite, animation) }
                for (preset in presets) {
                    QuickCanvasChip(
                        colors = colors,
                        label = stringResource(preset.labelRes),
                        onClick = { onLaunchPreset(preset) },
                        beta = preset.infinite,
                        leading = {
                            if (preset.infinite) {
                                Icon(
                                    painterResource(Res.drawable.ic_infinity), null,
                                    Modifier.size(16.dp), colors.accent,
                                )
                            } else {
                                AspectRatioMiniPreview(preset.width, preset.height, preset.animation, colors)
                            }
                        },
                    )
                }

                if (onOpenTemplates != null) QuickCanvasChip(
                    colors = colors,
                    label = stringResource(Res.string.home_quick_templates),
                    onClick = onOpenTemplates,
                    leading = {
                        Icon(
                            imageVector = Icons.Rounded.ViewCarousel,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )

                QuickCanvasChip(
                    colors = colors,
                    label = stringResource(Res.string.home_quick_custom),
                    onClick = onOpenCustomCreate,
                    leading = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = colors.icon,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun QuickCanvasChip(
    colors: HomePalette,
    label: String,
    onClick: () -> Unit,
    beta: Boolean = false,
    leading: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .pressScale(interaction)
            .clip(CircleShape)
            .background(colors.panelHi.copy(alpha = 0.45f))
            .border(0.75.dp, colors.hairline, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading()
        Text(
            text = label,
            color = colors.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        if (beta) RevoBadge(text = stringResource(Res.string.beta_badge), dense = true)
    }
}

@Composable
fun ShortcutMiniTile(
    colors: HomePalette,
    backdrop: Modifier?,
    label: String,
    iconRes: DrawableResource? = null,
    iconVector: ImageVector? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = RoundedCornerShape(RevoTheme.corners.card),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 11.dp),
        emphasized = highlighted,
        onClick = if (enabled) onClick else null,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val iconTint = if (enabled) colors.accent else colors.subText.copy(alpha = 0.45f)
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            } else if (iconVector != null) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = label,
                color = if (enabled) colors.text else colors.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AspectRatioMiniPreview(
    width: Int,
    height: Int,
    isAnimation: Boolean,
    colors: HomePalette,
) {
    Box(
        modifier = Modifier.size(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (isAnimation) {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(14.dp),
            )
        } else {
            val ratio = width.toFloat() / height.toFloat().coerceAtLeast(1f)
            Canvas(modifier = Modifier.size(13.dp)) {
                val maxSide = size.minDimension
                val rectW: Float
                val rectH: Float
                if (ratio >= 1f) {
                    rectW = maxSide
                    rectH = (maxSide / ratio).coerceAtLeast(maxSide * 0.42f)
                } else {
                    rectH = maxSide
                    rectW = (maxSide * ratio).coerceAtLeast(maxSide * 0.42f)
                }
                val left = (size.width - rectW) * 0.5f
                val top = (size.height - rectH) * 0.5f
                drawRoundRect(
                    color = colors.accent,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(1.8.dp.toPx()),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }
        }
    }
}
