/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.ExportTabPage
import com.reverie.paint.ui.painting.InfiniteExportOverlay
import com.reverie.paint.ui.painting.InfiniteExportSettings
import com.reverie.paint.ui.painting.canvas.CanvasTabPage
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.PaintRevoTheme
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

enum class SettingsTab { CANVAS, EXPORT, SETTINGS }

/** 三个标签共用设置分组的底色，深色模式保留原有的玻璃层次。 */
@Composable
internal fun settingsPanelContainerColor(darkAlpha: Float = 0.5f): Color {
    val alpha = if (RevoTheme.current.dark) darkAlpha else 0.5f
    return RevoTheme.colors.panelHi.copy(alpha = alpha)
}

/**
 * Settings panel (top-right dropdown menu, multi-page 画世界 Pro style)
 */
@Composable
fun SettingsPanel(
    vm: PaintViewModel,
    onClose: () -> Unit,
    onResetView: () -> Unit = {},
    modifier: Modifier = Modifier,
    opacity: Float = 1.0f,
    hazeState: HazeState? = null,
    onOpenFilters: ((List<Int>) -> Unit)? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val initialTab = when (vm.targetSettingsTab) {
        "EXPORT" -> SettingsTab.EXPORT
        "SETTINGS" -> SettingsTab.SETTINGS
        else -> SettingsTab.CANVAS
    }
    var currentTab by remember { mutableStateOf(initialTab) }
    var picking by remember(vm.documentTasks, currentTab, vm.isInfiniteCanvas) {
        mutableStateOf<InfiniteExportSettings?>(null)
    }
    LaunchedEffect(vm.targetSettingsTab) {
        when (vm.targetSettingsTab) {
            "EXPORT" -> currentTab = SettingsTab.EXPORT
            "SETTINGS" -> currentTab = SettingsTab.SETTINGS
            "CANVAS" -> currentTab = SettingsTab.CANVAS
        }
        vm.targetSettingsTab = null
    }
    val panelShape = Theme.cornerShape(16.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .systemHoverIcon(context)
            .then(if (picking == null) Modifier.noRippleClickable(onClose) else Modifier),
    ) {
        val (baseAlign, basePaddingModifier) = if (vm.floatingUiConfig.enabled) {
            val hostPos = vm.floatingUiConfig.topBarPosition
            val mDp = vm.floatingUiConfig.popupInwardMarginDp(hostPos).dp
            when (hostPos.edge) {
                com.reverie.paint.model.PanelEdge.TOP -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = 16.dp, top = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.TopCenter to Modifier.padding(top = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.TopEnd to Modifier.padding(end = 16.dp, top = mDp)
                    }
                }
                com.reverie.paint.model.PanelEdge.BOTTOM -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.BottomStart to Modifier.padding(start = 16.dp, bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.BottomCenter to Modifier.padding(bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = 16.dp, bottom = mDp)
                    }
                }
                com.reverie.paint.model.PanelEdge.LEFT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = mDp, top = 16.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterStart to Modifier.padding(start = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomStart to Modifier.padding(start = mDp, bottom = 16.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.RIGHT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopEnd to Modifier.padding(end = mDp, top = 16.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterEnd to Modifier.padding(end = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = mDp, bottom = 16.dp)
                    }
                }
            }
        } else {
            (if (vm.leftHandMode) Alignment.TopStart else Alignment.TopEnd) to Modifier.padding(
                top = 44.dp,
                start = if (vm.leftHandMode) 8.dp else 0.dp,
                end = if (vm.leftHandMode) 0.dp else 8.dp,
                bottom = 16.dp,
            )
        }

        val maxPanelW = (LocalConfiguration.current.screenWidthDp - 24).coerceAtLeast(240).dp
        Column(
            modifier = Modifier
                // Keep the export draft and scroll position while the full-screen picker handles input.
                .then(if (picking != null) Modifier.drawWithContent {}.clearAndSetSemantics {} else Modifier)
                .systemHoverIcon(context)
                .align(baseAlign)
                .then(basePaddingModifier)
                .width(minOf(350.dp, maxPanelW))
                .heightIn(max = (LocalConfiguration.current.screenHeightDp - 60).coerceAtLeast(240).dp)
                .clip(panelShape)
                .then(
                    if (vm.blurBackground && hazeState != null) {
                        Modifier.hazeEffect(
                            state = hazeState,
                            style = Glass.popupStyle(if (opacity >= 0.99f) 0.92f else opacity),
                        )
                    } else {
                        Modifier.background(Morandi.panel.copy(alpha = opacity))
                    }
                )
                .glassBorder(panelShape)
                .padding(12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
        ) {
            // Segmented Capsule Tab Bar (3 tabs: 画布, 导出, 设置)
            val tabs = listOf(
                Triple(SettingsTab.CANVAS, R.drawable.ic_canvas_tab, R.string.panel_tab_canvas),
                Triple(SettingsTab.EXPORT, R.drawable.ic_export_tab, R.string.panel_tab_export),
                Triple(SettingsTab.SETTINGS, R.drawable.ic_settings, R.string.panel_tab_settings),
            )
            val selectedTabIdx = tabs.indexOfFirst { it.first == currentTab }.coerceAtLeast(0)
            // 面板沿用绘画页的紧凑排版，避免 Material 正文行高撑大按钮与说明文字。
            val panelTextStyle = LocalTextStyle.current
            PaintRevoTheme(vm) {
                val colors = RevoTheme.colors
                val motion = RevoTheme.motion
                RevoSegmentedBar(
                    count = tabs.size,
                    selectedIndex = selectedTabIdx,
                    onSelect = { idx -> tabs.getOrNull(idx)?.let { currentTab = it.first } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp),
                    trackColor = settingsPanelContainerColor(),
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
                Spacer(Modifier.height(10.dp))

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
                        when (tab) {
                            SettingsTab.CANVAS -> CanvasTabPage(vm, onClose, onOpenFilters = onOpenFilters)
                            SettingsTab.EXPORT -> ExportTabPage(vm, onClose, onPickExportArea = { picking = it })
                            SettingsTab.SETTINGS -> SettingsTabPage(vm = vm, onClose = onClose)
                        }
                    }
                }
            }
        }
        picking?.let { settings ->
            InfiniteExportOverlay(vm, settings, onClose = { picking = null })
        }
    }
}
