// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.studio.paintingPlural
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

data class HomeQuote(val text: String, val author: String)

@Composable
fun DailyQuoteCard(
    colors: HomePalette,
    backdrop: Modifier?,
    quote: HomeQuote,
    preferChinese: Boolean,
    isLoading: Boolean,
    isEditing: Boolean,
    onRefresh: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = RevoTheme.motion
    val refreshDesc = stringResource(Res.string.home_quote_refresh)
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = RoundedCornerShape(RevoTheme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = if (!isEditing) onCopy else null,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FormatQuote,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(Res.string.home_card_quote_title),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (!isEditing) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !isLoading, onClick = onRefresh),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                strokeWidth = 1.6.dp,
                                color = colors.accent,
                                modifier = Modifier.size(13.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = refreshDesc,
                                tint = colors.subText.copy(alpha = 0.8f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            AnimatedContent(
                targetState = quote,
                transitionSpec = {
                    if (motion == RevoMotion.Off) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(motion.exitTween(220)) togetherWith fadeOut(motion.exitTween(160))
                    }
                },
                label = "DailyQuoteTransition",
            ) { current ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = current.text,
                        color = colors.text,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    val dash = if (preferChinese) "——" else "—"
                    Text(
                        text = "$dash ${current.author}",
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** Calendar data stays with the host. Values use the same four intensity steps in both galleries. */
@Composable
fun HomeActivityCard(
    colors: HomePalette,
    backdrop: Modifier?,
    isPhone: Boolean,
    weekLabels: List<String>,
    levels: (weeks: Int) -> List<List<Int>>,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    overlay: @Composable BoxScope.(Int) -> Unit = {},
    gift: @Composable () -> Unit = {},
) {
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = RoundedCornerShape(RevoTheme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = if (playing) null else onClick,
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val cellDp = if (isPhone) 10.dp else 11.dp
            val gapDp = 3.5.dp
            val labelColWidth = 18.dp
            val gridAvailWidth = (maxWidth - labelColWidth - 6.dp).coerceAtLeast(120.dp)
            val weeksCount = remember(gridAvailWidth, cellDp, gapDp) {
                ((gridAvailWidth + gapDp) / (cellDp + gapDp)).toInt().coerceIn(12, 24)
            }

            val gridWeeks = levels(weeksCount)
            val activeDaysInWindow = gridWeeks.sumOf { week -> week.count { it > 0 } }
            if (playing) overlay(weeksCount)
            Column(
                Modifier.fillMaxWidth().layout { measurable, constraints ->
                    val front = measurable.measure(constraints)
                    layout(front.width, front.height) {
                        if (!playing) front.placeRelative(0, 0)
                    }
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.home_heatmap_title),
                            color = colors.text,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        gift()
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.home_heatmap_view_all),
                            color = colors.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Column(
                        modifier = Modifier.width(labelColWidth),
                        verticalArrangement = Arrangement.spacedBy(gapDp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        for (lbl in weekLabels) {
                            Box(
                                modifier = Modifier.height(cellDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (lbl.isNotEmpty()) {
                                    Text(
                                        text = lbl,
                                        // A CJK glyph may be taller than its grid cell. Keep its full line centered.
                                        modifier = Modifier.wrapContentHeight(unbounded = true),
                                        maxLines = 1,
                                        lineHeight = 11.sp,
                                        color = colors.subText.copy(alpha = 0.65f),
                                        fontSize = 8.5.sp,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    val cellShape = RoundedCornerShape(RevoTheme.corners.xs)
                    Row(horizontalArrangement = Arrangement.spacedBy(gapDp)) {
                        for (week in gridWeeks) {
                            Column(verticalArrangement = Arrangement.spacedBy(gapDp)) {
                                for (level in week) {
                                    val cellColor = when (level) {
                                        1 -> colors.accent.copy(alpha = 0.28f)
                                        2 -> colors.accent.copy(alpha = 0.52f)
                                        3 -> colors.accent.copy(alpha = 0.78f)
                                        4 -> colors.accent
                                        else -> colors.subText.copy(alpha = 0.14f)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(cellDp)
                                            .clip(cellShape)
                                            .background(cellColor),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = paintingPlural(
                                Res.plurals.home_heatmap_recent_weeks, weeksCount, weeksCount, activeDaysInWindow,
                            ) + " · $summary",
                        color = colors.subText,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    Spacer(Modifier.width(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val legendShape = RoundedCornerShape(RevoTheme.corners.xs)
                        val legendAlphas = listOf(0.14f, 0.28f, 0.52f, 0.78f, 1.0f)
                        for (i in legendAlphas.indices) {
                            val base = if (i == 0) colors.subText else colors.accent
                            val c = base.copy(alpha = legendAlphas[i])
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(legendShape)
                                    .background(c),
                            )
                        }
                    }
                }
            }
        }
    }
}
