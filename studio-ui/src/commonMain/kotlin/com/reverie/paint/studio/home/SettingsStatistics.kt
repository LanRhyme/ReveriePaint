// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingItem
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

internal class ActivityCalendar(
    val today: String,
    val weeks: List<List<String>>,
    val monthHeaders: Map<Int, String>,
    val displayDate: (String) -> String,
)

internal expect fun activityCalendar(
    today: String, weeks: Int, languageTag: String, datePattern: String,
): ActivityCalendar

internal expect fun formatStrokeCount(value: Long, languageTag: String, abbreviation: String? = null): String

/** Home and settings use the same Monday-based local calendar and daily intensity scale. */
fun CreationStatsSummary.activityLevels(today: String = asOfDate): List<List<Int>> {
    val grid = activityCalendar(today, 24, "en", "yyyy-MM-dd")
    return grid.weeks.map { week ->
        week.map { if (it > grid.today) 0 else dailyActivities[it]?.level ?: 0 }
    }
}

@Composable
fun CreationStatisticsContent(
    stats: CreationStatsSummary,
    onReset: () -> Unit,
    languageTag: String = Locale.current.toLanguageTag(),
    widgets: (@Composable () -> Unit)? = null,
) {
    Spacer(Modifier.height(8.dp))
    SettingsSection(stringResource(Res.string.stats_category_overview))
    OverviewMetricsCards(stats, languageTag)
    Spacer(Modifier.height(16.dp))
    SettingsSection(stringResource(Res.string.stats_heatmap_title))
    ActivityHeatmapCard(stats, languageTag)
    Spacer(Modifier.height(16.dp))
    SettingsSection(stringResource(Res.string.stats_category_preferences))
    CreationPreferencesCards(stats)
    if (widgets != null) {
        Spacer(Modifier.height(16.dp))
        widgets()
    }
    Spacer(Modifier.height(16.dp))
    StatsResetCard(onReset)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewMetricsCards(stats: CreationStatsSummary, languageTag: String) {
    val colors = RevoTheme.colors

    val hours = stats.totalDurationSeconds / 3600
    val mins = (stats.totalDurationSeconds % 3600) / 60
    val durationText = if (hours > 0) {
        stringResource(Res.string.stats_hours_mins, hours, mins)
    } else {
        stringResource(Res.string.stats_mins_only, mins)
    }

    val countPattern = stringResource(
        if (languageTag.substringBefore('-') == "zh") Res.string.stats_strokes_wan else Res.string.stats_strokes_k,
    )
    val strokesText = formatStrokeCount(stats.totalStrokes, languageTag, countPattern)
    val items = listOf(
        Triple(Res.drawable.ic_clock, stringResource(Res.string.stats_total_duration), durationText),
        Triple(
            Res.drawable.ic_pencil, stringResource(Res.string.stats_total_strokes),
            stringResource(Res.string.stats_strokes_unit, strokesText),
        ),
        Triple(
            Res.drawable.ic_image, stringResource(Res.string.stats_total_canvases),
            pluralStringResource(Res.plurals.stats_canvases_unit, stats.totalCanvases, stats.totalCanvases),
        ),
        Triple(
            Res.drawable.ic_share, stringResource(Res.string.stats_total_exports),
            pluralStringResource(Res.plurals.stats_times_unit, stats.totalExports, stats.totalExports),
        ),
        Triple(
            Res.drawable.ic_star, stringResource(Res.string.stats_current_streak),
            pluralStringResource(Res.plurals.stats_days_unit, stats.currentStreakDays, stats.currentStreakDays),
        ),
        Triple(
            Res.drawable.ic_chart_bar, stringResource(Res.string.stats_active_days_year),
            pluralStringResource(Res.plurals.stats_days_unit, stats.activeDaysPastYear, stats.activeDaysPastYear),
        ),
    )

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        maxItemsInEachRow = 3,
    ) {
        for (item in items) {
            RevoSettingCard(Modifier.weight(1f).widthIn(min = 150.dp)) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(item.first),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Text(
                            text = item.second,
                            color = colors.subText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = item.third,
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/**
 * 过去 52 周的 GitHub 风格活跃热力图卡片
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityHeatmapCard(stats: CreationStatsSummary, languageTag: String) {
    val colors = RevoTheme.colors
    val visibleBorder = colors.hairline
    val datePattern = stringResource(Res.string.stats_date_pattern)
    val calendar = remember(stats.asOfDate, languageTag, datePattern) {
        activityCalendar(stats.asOfDate, 52, languageTag, datePattern)
    }
    val todayStr = calendar.today
    val gridWeeks = calendar.weeks
    var selectedDate by remember(todayStr) { mutableStateOf(todayStr) }
    val scrollState = rememberScrollState()
    LaunchedEffect(Unit) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    RevoSettingCard {
        Column(Modifier.padding(18.dp)) {
            // 窄屏或长译文下让连续天数标签整体换行
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(Res.string.stats_heatmap_sub),
                    modifier = Modifier.align(Alignment.CenterVertically),
                    color = colors.subText,
                    fontSize = 12.sp,
                )

                // Streak tag
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(RevoTheme.corners.sm))
                        .background(colors.accent.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_star_filled),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                    val streak = pluralStringResource(
                        Res.plurals.stats_days_unit,
                        stats.longestStreakDays,
                        stats.longestStreakDays,
                    )
                    Text(
                        text = "${stringResource(Res.string.stats_longest_streak)}: $streak",
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Horizontally Scrollable 52-Week Grid
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState),
                verticalAlignment = Alignment.Top,
            ) {
                // Day of week labels on left
                Column(
                    modifier = Modifier.padding(end = 6.dp, top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val days = listOf(
                        stringResource(Res.string.stats_day_mon),
                        "",
                        stringResource(Res.string.stats_day_wed),
                        "",
                        stringResource(Res.string.stats_day_fri),
                        "",
                        stringResource(Res.string.stats_day_sun),
                    )
                    for (name in days) {
                        Box(
                            modifier = Modifier.size(width = 24.dp, height = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (name.isNotEmpty()) {
                                Text(
                                    text = name,
                                    color = colors.subText.copy(alpha = 0.7f),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                // Grid of 52 weeks
                Column {
                    // Month labels row
                    Row(
                        modifier = Modifier.padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        for (w in gridWeeks.indices) {
                            val header = calendar.monthHeaders[w]
                            Box(
                                modifier = Modifier.width(12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (header != null) {
                                    Text(
                                        text = header,
                                        modifier = Modifier.wrapContentWidth(
                                            align = if (w >= gridWeeks.size - 2) Alignment.End else Alignment.Start,
                                            unbounded = true,
                                        ),
                                        color = colors.subText,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }

                    val cellShape = RoundedCornerShape(RevoTheme.corners.xs)
                    for (dayIdx in 0 until 7) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(bottom = 3.dp),
                        ) {
                            for (w in gridWeeks.indices) {
                                val dateStr = gridWeeks[w][dayIdx]
                                val activity = stats.dailyActivities[dateStr]
                                val level = activity?.level ?: 0
                                val isSelected = dateStr == selectedDate
                                val isFuture = dateStr > todayStr

                                val cellColor = when {
                                    isFuture -> Color.Transparent
                                    level == 0 -> colors.subText.copy(alpha = 0.08f)
                                    level == 1 -> colors.accent.copy(alpha = 0.28f)
                                    level == 2 -> colors.accent.copy(alpha = 0.52f)
                                    level == 3 -> colors.accent.copy(alpha = 0.78f)
                                    else -> colors.accent
                                }

                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(cellShape)
                                        .background(cellColor)
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(1.5.dp, colors.text, cellShape)
                                            } else if (!isFuture && level == 0) {
                                                Modifier.border(0.5.dp, visibleBorder, cellShape)
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .semantics {
                                            contentDescription = dateStr
                                            selected = isSelected
                                        }
                                        .clickable(enabled = !isFuture) {
                                            selectedDate = dateStr
                                        },
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 日期和图例分别测量，避免把图例压缩成单字列
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Selected Date Detail Banner
                val selectedActivity = stats.dailyActivities[selectedDate]
                val formattedSelectedDate = calendar.displayDate(selectedDate)
                if (selectedActivity != null && selectedActivity.level > 0) {
                    val dHours = selectedActivity.durationSeconds / 3600
                    val dMins = (selectedActivity.durationSeconds % 3600) / 60
                    val dText = if (dHours > 0) {
                        stringResource(Res.string.stats_hours_mins, dHours, dMins)
                    } else {
                        stringResource(Res.string.stats_mins_only, dMins)
                    }
                    val strokesStr = formatStrokeCount(selectedActivity.strokes.toLong(), languageTag)
                    Text(
                        text = stringResource(Res.string.stats_day_detail, formattedSelectedDate, dText, strokesStr),
                        color = colors.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    Text(
                        text = "$formattedSelectedDate · ${stringResource(Res.string.stats_day_no_activity)}",
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                }

                // Legend: Less -> More
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.stats_heatmap_less),
                        color = colors.subText,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(end = 2.dp),
                    )
                    val legendLevels = listOf(
                        colors.subText.copy(alpha = 0.08f),
                        colors.accent.copy(alpha = 0.28f),
                        colors.accent.copy(alpha = 0.52f),
                        colors.accent.copy(alpha = 0.78f),
                        colors.accent,
                    )
                    val legendShape = RoundedCornerShape(RevoTheme.corners.xs)
                    for (c in legendLevels) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(legendShape)
                                .background(c)
                                .border(0.5.dp, visibleBorder, legendShape),
                        )
                    }
                    Text(
                        text = stringResource(Res.string.stats_heatmap_more),
                        color = colors.subText,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                }
            }
        }
    }
}

/**
 * 创作偏好卡片（常用画幅比例与常用画笔）
 */
@Composable
private fun CreationPreferencesCards(stats: CreationStatsSummary) {
    val colors = RevoTheme.colors

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Left Card: Aspect Ratios
        RevoSettingCard(Modifier.weight(1f)) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_rect),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(Res.string.stats_top_aspect_ratios),
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(12.dp))

                if (stats.topAspectRatios.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.stats_day_no_activity),
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                } else {
                    val maxCount = stats.topAspectRatios.maxOfOrNull { it.second } ?: 1
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((ratio, count) in stats.topAspectRatios) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = ratio,
                                        color = colors.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = pluralStringResource(Res.plurals.stats_canvases_unit, count, count),
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                val barShape = RoundedCornerShape(RevoTheme.corners.xs)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(barShape)
                                        .background(colors.subText.copy(alpha = 0.12f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth((count.toFloat() / maxCount).coerceIn(0.05f, 1f))
                                            .height(4.dp)
                                            .clip(barShape)
                                            .background(colors.accent),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Right Card: Top Brushes
        RevoSettingCard(Modifier.weight(1f)) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_pencil),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(Res.string.stats_top_brushes),
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(12.dp))

                if (stats.topBrushes.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.stats_day_no_activity),
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((brushName, count) in stats.topBrushes) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                                    .background(colors.bg.copy(alpha = 0.5f))
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = brushName,
                                    color = colors.text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = pluralStringResource(Res.plurals.stats_times_unit, count, count),
                                    color = colors.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsResetCard(onReset: () -> Unit) {
    val colors = RevoTheme.colors
    var confirm by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.stats_reset_title)
    RevoSettingCard(
        modifier = Modifier.settingsAnchor(title), first = true, last = true,
        highlighted = LocalSettingsSelection.current?.highlightTitle == title,
    ) {
        RevoSettingItem(
            title = title,
            summary = stringResource(Res.string.stats_reset_summary),
            icon = { Icon(Icons.Rounded.DeleteOutline, null, tint = colors.error) },
        ) {
            RevoTextButton(onClick = { confirm = true }, contentColor = colors.error) {
                Text(stringResource(Res.string.clear))
            }
        }
    }

    if (confirm) {
        RevoConfirmDialog(
            title = stringResource(Res.string.stats_reset_title),
            message = stringResource(Res.string.stats_reset_confirm),
            confirmText = stringResource(Res.string.clear),
            cancelText = stringResource(Res.string.common_cancel),
            isDestructive = true,
            onConfirm = {
                confirm = false
                onReset()
            },
            onDismissRequest = { confirm = false },
        )
    }
}
