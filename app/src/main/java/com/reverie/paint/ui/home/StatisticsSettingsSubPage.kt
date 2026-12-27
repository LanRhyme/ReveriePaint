// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import com.reverie.paint.R
import com.reverie.paint.core.CreationStatsManager
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.resetCreationStats
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.studio.home.CreationStatisticsContent
import com.reverie.paint.ui.widget.CreationStatsCompactWidgetReceiver
import com.reverie.paint.ui.widget.CreationStatsDashboardWidgetReceiver
import com.reverie.paint.ui.widget.RecentProjectCompactWidgetReceiver
import com.reverie.paint.ui.widget.RecentProjectDashboardWidgetReceiver
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
fun StatisticsSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    // 清空统计后要立刻重算一次汇总; 读取与聚合统一放到 IO 线程, 首帧复用上次汇总
    var statsEpoch by remember { mutableIntStateOf(0) }
    val stats by produceState(
        initialValue = CreationStatsManager.peekCachedSummary() ?: CreationStatsSummary(),
        key1 = vm.projects,
        key2 = statsEpoch,
    ) {
        val projects = vm.projects
        value = withContext(Dispatchers.IO) {
            CreationStatsManager.getSummary(context, projects)
        }
    }

    PaintSettingsPage(
        title = R.string.stats_title,
        subtitle = R.string.stats_subtitle,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        val locale = ConfigurationCompat.getLocales(LocalConfiguration.current).get(0) ?: Locale.US
        CreationStatisticsContent(
            stats, languageTag = locale.toLanguageTag(),
            onReset = {
                vm.resetCreationStats()
                statsEpoch++
            },
        ) {
            SettingCategoryTitle(stringResource(R.string.stats_pin_widget_title))
            PinWidgetsCard()
        }
    }
}

@Composable
private fun PinWidgetsCard() {
    val colors = RevoTheme.colors
    val context = LocalContext.current

    RevoSettingCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.stats_pin_widget_desc),
                color = colors.subText,
                fontSize = 12.sp,
            )

            // Row 1: Creation Stats Widgets
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PinWidgetButton(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_chart_bar,
                    label = stringResource(R.string.stats_pin_dashboard),
                    onClick = { requestPinWidget(context, PinWidgetType.STATS_DASHBOARD) },
                )
                PinWidgetButton(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_star_filled,
                    label = stringResource(R.string.stats_pin_compact),
                    onClick = { requestPinWidget(context, PinWidgetType.STATS_COMPACT) },
                )
            }

            // Row 2: Recent Artwork Widgets
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PinWidgetButton(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_palette,
                    label = stringResource(R.string.stats_pin_recent_dashboard),
                    onClick = { requestPinWidget(context, PinWidgetType.RECENT_DASHBOARD) },
                )
                PinWidgetButton(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_brush,
                    label = stringResource(R.string.stats_pin_recent_compact),
                    onClick = { requestPinWidget(context, PinWidgetType.RECENT_COMPACT) },
                )
            }
        }
    }
}

@Composable
private fun PinWidgetButton(
    modifier: Modifier,
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    RevoTextButton(modifier = modifier, onClick = onClick) {
        Icon(painterResource(iconRes), null, Modifier.size(15.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

private enum class PinWidgetType {
    STATS_DASHBOARD,
    STATS_COMPACT,
    RECENT_DASHBOARD,
    RECENT_COMPACT,
}

private fun requestPinWidget(context: android.content.Context, type: PinWidgetType) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val appWidgetManager = context.getSystemService(AppWidgetManager::class.java)
        if (appWidgetManager != null && appWidgetManager.isRequestPinAppWidgetSupported) {
            val receiverClass = when (type) {
                PinWidgetType.STATS_DASHBOARD -> CreationStatsDashboardWidgetReceiver::class.java
                PinWidgetType.STATS_COMPACT -> CreationStatsCompactWidgetReceiver::class.java
                PinWidgetType.RECENT_DASHBOARD -> RecentProjectDashboardWidgetReceiver::class.java
                PinWidgetType.RECENT_COMPACT -> RecentProjectCompactWidgetReceiver::class.java
            }
            val provider = ComponentName(context, receiverClass)
            appWidgetManager.requestPinAppWidget(provider, null, null)
            Toast.makeText(context, context.getString(R.string.stats_pin_success), Toast.LENGTH_SHORT).show()
            return
        }
    }
    Toast.makeText(context, context.getString(R.string.stats_pin_not_supported), Toast.LENGTH_SHORT).show()
}
