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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.*
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

@Composable
fun HomeCardSurface(
    colors: HomePalette,
    backdrop: Modifier?,
    shape: Shape = RoundedCornerShape(RevoTheme.corners.panel),
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    emphasized: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = colors.panel.luminance() < 0.5f
    val rimBrush = remember(isDark) {
        Brush.verticalGradient(
            if (isDark) listOf(Color.White.copy(.20f), Color.White.copy(.05f))
            else listOf(Color.White.copy(.72f), Color.Black.copy(.08f)),
        )
    }
    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.06f)
    val fallbackAlpha = if (isDark) 0.74f else 0.88f

    val interactionSource = remember { MutableInteractionSource() }
    val baseModifier = modifier
        .then(if (onClick != null) Modifier.pressScale(interactionSource) else Modifier)
        .shadow(
            elevation = if (isDark) 12.dp else 8.dp,
            shape = shape,
            spotColor = shadowColor,
            ambientColor = shadowColor,
            clip = false,
        )
        .clip(shape)
        .then(
            backdrop ?: Modifier.background(colors.panel.copy(alpha = fallbackAlpha)),
        )
        .then(
            if (emphasized) {
                Modifier
                    .background(colors.accent.copy(alpha = 0.10f))
                    .border(1.dp, colors.accent.copy(alpha = 0.45f), shape)
            } else {
                Modifier.border(0.75.dp, rimBrush, shape)
            },
        )
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
            } else {
                Modifier
            },
        )
        .padding(contentPadding)

    Box(modifier = baseModifier, content = content)
}


@Composable
fun StudioGreetingHeader(
    hour: Int,
    colors: HomePalette,
    backdrop: Modifier?,
    isPhone: Boolean,
    isEditingLayout: Boolean,
    onClickAuthor: () -> Unit,
    onToggleEdit: () -> Unit,
    onResetLayout: () -> Unit,
    artist: String = "",
    subtitle: (@Composable () -> Unit)? = null,
    status: (@Composable () -> Unit)? = null,
) {
    val defaultName = stringResource(Res.string.home_default_artist_name)
    val displayName = artist.ifBlank { defaultName }
    val greetingRes = when (hour) {
        in 5..11 -> Res.string.home_greeting_morning
        in 12..17 -> Res.string.home_greeting_afternoon
        in 18..22 -> Res.string.home_greeting_evening
        else -> Res.string.home_greeting_late_night
    }
    val greetingText = stringResource(greetingRes, displayName)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(RevoTheme.corners.md))
                    .clickable(onClick = onClickAuthor)
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    text = greetingText,
                    color = colors.text,
                    fontSize = if (isPhone) 26.sp else 34.sp,
                    lineHeight = if (isPhone) 32.sp else 40.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = if (isPhone) (-0.4).sp else (-0.6).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                if (subtitle == null) {
                    Text(
                        text = stringResource(Res.string.home_studio_subtitle),
                        color = colors.subText,
                        fontSize = if (isPhone) 12.5.sp else 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    subtitle()
                }
            }

            Spacer(Modifier.width(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isPhone && !isEditingLayout) {
                    status?.invoke()
                }

                if (isEditingLayout) {
                    HomeCardSurface(
                        colors = colors,
                        backdrop = backdrop,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
                        onClick = onResetLayout,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                tint = colors.subText,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(Res.string.home_customize_reset),
                                color = colors.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent)
                            .clickable(onClick = onToggleEdit)
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(Res.string.home_edit_done),
                            color = colors.onAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    val editLabel = stringResource(Res.string.home_edit_layout)
                    HomeCardSurface(
                        colors = colors,
                        backdrop = backdrop,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
                        onClick = onToggleEdit,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = editLabel,
                                tint = colors.subText,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = editLabel,
                                color = colors.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        if (isPhone && !isEditingLayout && status != null) {
            Spacer(Modifier.height(10.dp))
            status()
        }
    }
}

@Composable
fun StudioActivityBadge(
    colors: HomePalette,
    backdrop: Modifier?,
    stats: CreationStatsSummary,
    todaySeconds: Long,
    duration: (Long) -> String,
    onClick: () -> Unit,
) {
    if (stats.currentStreakDays <= 0 && todaySeconds < 60L) return
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
        onClick = onClick,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (stats.currentStreakDays > 0) {
                Icon(
                    imageVector = Icons.Rounded.LocalFireDepartment,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(Res.string.home_streak_days_chip, stats.currentStreakDays),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_clock),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(
                        Res.string.home_today_duration_chip,
                        duration(todaySeconds),
                    ),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}
