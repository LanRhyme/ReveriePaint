// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

enum class SettingsTab { CANVAS, EXPORT, SETTINGS }

/** 三个标签共用设置分组的底色，深色模式保留原有的玻璃层次。 */
@Composable
fun paintingGearColor(darkAlpha: Float = 0.5f): Color {
    val alpha = if (RevoTheme.current.dark) darkAlpha else 0.5f
    return RevoTheme.colors.panelHi.copy(alpha = alpha)
}

@Composable
fun ColumnScope.PaintingSettingsTabs(
    currentTab: SettingsTab,
    selectTab: (SettingsTab) -> Unit,
    panelTextStyle: TextStyle = LocalTextStyle.current,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable (SettingsTab) -> Unit,
) {
    val tabs = listOf(
        Triple(SettingsTab.CANVAS, Res.drawable.ic_canvas_tab, Res.string.panel_tab_canvas),
        Triple(SettingsTab.EXPORT, Res.drawable.ic_export_tab, Res.string.panel_tab_export),
        Triple(SettingsTab.SETTINGS, Res.drawable.ic_settings, Res.string.panel_tab_settings),
    )
    val selectedTabIdx = tabs.indexOfFirst { it.first == currentTab }.coerceAtLeast(0)

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val colors = RevoTheme.colors
        RevoSegmentedBar(
            count = tabs.size,
            selectedIndex = selectedTabIdx,
            onSelect = { idx -> tabs.getOrNull(idx)?.let { selectTab(it.first) } },
            modifier = Modifier
                .weight(1f)
                .height(38.dp),
            trackColor = paintingGearColor(),
            pillColor = colors.panel,
            trackCornerRadius = RevoTheme.corners.md,
            pillCornerRadius = RevoTheme.corners.sm,
            trackPadding = 3.dp,
        ) { idx, isActive ->
            val (_, iconRes, labelRes) = tabs[idx]
            val label = stringResource(labelRes)
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = label,
                    tint = if (isActive) colors.accent else colors.subText,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = label,
                    color = if (isActive) colors.text else colors.subText,
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        trailing?.invoke()
    }
    Spacer(Modifier.height(10.dp))
    val motion = RevoTheme.motion

    CompositionLocalProvider(LocalTextStyle provides panelTextStyle) {
        AnimatedContent(
            targetState = currentTab,
            transitionSpec = {
                if (motion == RevoMotion.Off) {
                    (EnterTransition.None togetherWith ExitTransition.None).using(null)
                } else {
                    fadeIn(motion.exitTween(180)) togetherWith fadeOut(motion.exitTween(120))
                }
            },
            modifier = Modifier.weight(1f, fill = false),
            label = "SettingsTabTransition",
        ) { tab ->
            content(tab)
        }
    }
}

@Composable
fun PaintingPanelScroll(
    modifier: Modifier = Modifier,
    export: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    PaintingPanelScroll(rememberScrollState(), modifier, export, content)
}

@Composable
internal fun PaintingPanelScroll(
    scroll: ScrollState,
    modifier: Modifier = Modifier,
    export: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalFeatherEdge(scroll).verticalScroll(scroll)
                .then(if (export) Modifier.padding(vertical = 4.dp) else Modifier),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
        if (export) RevoTopRightScrollIndicator(scrollState = scroll)
    }
}
