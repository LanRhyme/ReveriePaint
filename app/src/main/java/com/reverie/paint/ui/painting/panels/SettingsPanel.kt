/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.PaintingSettingsTabs
import com.reverie.paint.studio.paintingGearColor
import com.reverie.paint.studio.paintingPopupPlacement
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
import top.reverienook.revo.ui.glassBorder

typealias SettingsTab = com.reverie.paint.studio.SettingsTab

@Composable
internal fun settingsPanelContainerColor(darkAlpha: Float = 0.5f): Color = paintingGearColor(darkAlpha)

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
            paintingPopupPlacement(hostPos, mDp)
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
            val panelTextStyle = LocalTextStyle.current
            PaintRevoTheme(vm) {
                PaintingSettingsTabs(currentTab, { currentTab = it }, panelTextStyle) { tab ->
                    when (tab) {
                        SettingsTab.CANVAS -> CanvasTabPage(vm, onClose, onOpenFilters = onOpenFilters)
                        SettingsTab.EXPORT -> ExportTabPage(vm, onClose, onPickExportArea = { picking = it })
                        SettingsTab.SETTINGS -> SettingsTabPage(vm = vm, onClose = onClose)
                    }
                }
            }
        }
        picking?.let { settings ->
            InfiniteExportOverlay(vm, settings, onClose = { picking = null })
        }
    }
}
