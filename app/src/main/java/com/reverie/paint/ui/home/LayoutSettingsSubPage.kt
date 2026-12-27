/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.WorkspacePreferences
import com.reverie.paint.studio.home.CanvasDisplay
import com.reverie.paint.studio.home.CanvasGridSettings
import com.reverie.paint.studio.home.PaintingScaleSettings
import com.reverie.paint.studio.home.PaintingPreferenceGroup
import com.reverie.paint.studio.home.PaintingPanelDisplay
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.ui.painting.FloatingLayoutConfigDialog

@Composable
internal fun LayoutSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    var showFloatingLayoutDialog by remember { mutableStateOf(false) }
    val isSmallScreen = LocalConfiguration.current.smallestScreenWidthDp < 600 ||
        LocalWindowInfo.current.containerDpSize.width < 600.dp

    PaintSettingsPage(
        title = R.string.settings_layout,
        subtitle = R.string.settings_layout_sub,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        SettingCategoryTitle(stringResource(R.string.layout_category_canvas))
        CanvasDisplaySettings(vm)
        Spacer(Modifier.height(8.dp))
        PanelScaleSettings(vm)
        Spacer(Modifier.height(8.dp))
        WorkspacePreferences(
            mode = vm.workspaceMode, scale = vm.floatingUiConfig.scale, smallScreen = isSmallScreen,
            onSelect = { mode ->
                when (mode) {
                    WorkspaceMode.ATTACHED -> vm.updateFloatingUiEnabled(false)
                    WorkspaceMode.FLOATING -> vm.updateFloatingUiEnabled(true)
                    WorkspaceMode.STUDIO -> vm.selectStudioWorkspace()
                }
            },
            onConfigure = { showFloatingLayoutDialog = true },
            onScale = vm::updateFloatingUiScale, onReset = vm::resetFloatingUiEdges,
        )
        Spacer(Modifier.height(8.dp))
        PaintingPreferenceGroup(
            vm.layerRowHeightDp, vm::updateLayerRowHeight,
            vm.leftHandMode, vm::updateLeftHandMode,
            vm.selectionMaskOpacity, vm::updateSelectionMaskOpacity,
        )
    }

    if (showFloatingLayoutDialog) {
        FloatingLayoutConfigDialog(vm = vm, onDismiss = { showFloatingLayoutDialog = false })
    }
}

@Composable
private fun CanvasDisplaySettings(vm: PaintViewModel) {
    CanvasGridSettings(
        CanvasDisplay(vm.fitCanvasToEdges, vm.canvasGridEnabled, vm.canvasGridOpacity, vm.canvasGridSizeDp),
        vm::updateFitCanvasToEdges, vm::updateCanvasGridEnabled, vm::updateCanvasGridOpacity,
        vm::updateCanvasGridSizeDp,
    )
}

@Composable
private fun PanelScaleSettings(vm: PaintViewModel) {
    val panels = PaintingPanelDisplay(
        vm.uiOpacity, vm.popupPanelOpacity, vm.paintingUiScale, vm.quickSliderHeightDp, vm.quickSliderStyle,
    )
    PaintingScaleSettings(
        vm.appUiScale, vm.appFontScale, vm.uiCornerScale,
        vm::updateAppUiScale, vm::updateAppFontScale, vm::updateUiCornerScale, panels,
    ) { next ->
        if (next.mainOpacity != panels.mainOpacity) vm.updateUiOpacity(next.mainOpacity)
        if (next.floatingOpacity != panels.floatingOpacity) vm.updatePopupPanelOpacity(next.floatingOpacity)
        if (next.scale != panels.scale) vm.updatePaintingUiScale(next.scale)
        if (next.sliderHeight != panels.sliderHeight) vm.updateQuickSliderHeight(next.sliderHeight)
        if (next.sliderStyle != panels.sliderStyle) vm.updateQuickSliderStyle(next.sliderStyle)
    }
}
