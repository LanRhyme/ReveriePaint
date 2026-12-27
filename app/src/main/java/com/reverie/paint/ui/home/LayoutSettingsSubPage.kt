/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.WorkspacePreferences
import com.reverie.paint.studio.home.InterfaceScaleSettings
import com.reverie.paint.studio.home.HandednessSetting
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.ui.painting.FloatingLayoutConfigDialog
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingSlider
import top.reverienook.revo.ui.RevoSettingSwitch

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
        PaintingPreferences(vm)
    }

    if (showFloatingLayoutDialog) {
        FloatingLayoutConfigDialog(vm = vm, onDismiss = { showFloatingLayoutDialog = false })
    }
}

@Composable
private fun CanvasDisplaySettings(vm: PaintViewModel) {
    val grid = vm.canvasGridEnabled
    SettingGroup {
        PaintSettingCard(R.string.settings_fit_canvas_to_edges, first = true) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.FitScreen, null) },
                summary = stringResource(R.string.settings_fit_canvas_to_edges_desc),
                checked = vm.fitCanvasToEdges,
                onCheckedChange = vm::updateFitCanvasToEdges,
            )
        }
        PaintSettingCard(R.string.theme_canvas_grid_title, last = !grid) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.GridOn, null) },
                summary = stringResource(R.string.theme_canvas_grid_desc),
                checked = grid,
                onCheckedChange = vm::updateCanvasGridEnabled,
            )
        }
        PaintSettingDetails(grid) {
            PaintSettingCard(R.string.theme_canvas_grid_opacity) { title ->
                PercentSettingSlider(
                    title = title,
                    icon = Icons.Rounded.Opacity,
                    summary = R.string.theme_canvas_grid_opacity_desc,
                    value = vm.canvasGridOpacity,
                    valueRange = 0.05f..0.60f,
                    onValueChange = vm::updateCanvasGridOpacity,
                )
            }
            PaintSettingCard(R.string.theme_canvas_grid_size, last = true) { title ->
                RevoSettingSlider(
                    title = title,
                    icon = { Icon(Icons.Rounded.AspectRatio, null) },
                    summary = stringResource(R.string.theme_canvas_grid_size_desc),
                    value = vm.canvasGridSizeDp.toFloat(),
                    valueText = stringResource(R.string.theme_value_dp, vm.canvasGridSizeDp),
                    valueRange = 12f..48f,
                    onValueChange = { vm.updateCanvasGridSizeDp(it.roundToInt()) },
                )
            }
        }
    }
}

@Composable
private fun PanelScaleSettings(vm: PaintViewModel) {
    val mainPanel = stringResource(R.string.theme_opacity_main_panel)
    val floatingPanel = stringResource(R.string.theme_opacity_floating_panel)
    val painting = stringResource(R.string.theme_ui_scale_title)
    val height = stringResource(R.string.theme_quick_slider_height_title)
    val style = stringResource(R.string.layout_quick_slider_style_title)
    InterfaceScaleSettings(
        vm.appUiScale, vm.appFontScale, vm.uiCornerScale,
        vm::updateAppUiScale, vm::updateAppFontScale, vm::updateUiCornerScale,
    ) {
        searchItem(mainPanel) { title ->
            PercentSettingSlider(
                title = title,
                icon = Icons.Rounded.Opacity,
                summary = R.string.theme_opacity_main_panel_desc,
                value = vm.uiOpacity,
                valueRange = 0.2f..1f,
                onValueChange = vm::updateUiOpacity,
            )
        }
        searchItem(floatingPanel) { title ->
            PercentSettingSlider(
                title = title,
                icon = Icons.Rounded.Layers,
                summary = R.string.theme_opacity_floating_panel_desc,
                value = vm.popupPanelOpacity,
                valueRange = 0.2f..1f,
                onValueChange = vm::updatePopupPanelOpacity,
            )
        }
        searchItem(painting) { title ->
            PercentSettingSlider(
                title = title,
                icon = Icons.Rounded.AspectRatio,
                summary = R.string.theme_ui_scale_desc,
                value = vm.paintingUiScale,
                valueRange = 0.75f..1.35f,
                onValueChange = vm::updatePaintingUiScale,
            )
        }
        searchItem(height) { title ->
            RevoSettingSlider(
                title = title,
                icon = { Icon(Icons.Rounded.Height, null) },
                summary = stringResource(R.string.theme_quick_slider_height_desc),
                value = vm.quickSliderHeightDp.toFloat(),
                valueText = stringResource(R.string.theme_value_dp, vm.quickSliderHeightDp),
                valueRange = 100f..260f,
                onValueChange = { vm.updateQuickSliderHeight(it.roundToInt()) },
            )
        }
        searchItem(style) { title ->
            PaintSettingSegment(
                title = title,
                icon = Icons.Rounded.RoundedCorner,
                summary = stringResource(R.string.layout_quick_slider_style_desc),
                options = listOf(
                    QuickSliderStyle.CLASSIC to stringResource(R.string.layout_quick_slider_style_classic),
                    QuickSliderStyle.PILL_KNOB to stringResource(R.string.layout_quick_slider_style_pill),
                    QuickSliderStyle.PILL_FILL to stringResource(R.string.layout_quick_slider_style_pill_fill),
                    QuickSliderStyle.CAPY to stringResource(R.string.layout_quick_slider_style_capy),
                ),
                selected = vm.quickSliderStyle,
                onSelect = vm::updateQuickSliderStyle,
            )
        }
    }
}

@Composable
private fun PaintingPreferences(vm: PaintViewModel) {
    val height = stringResource(R.string.settings_layer_row_height)
    val leftHand = stringResource(R.string.theme_left_hand_mode_title)
    val mask = stringResource(R.string.theme_selection_mask_opacity_title)
    RevoSettingGroup {
        searchItem(height) { title ->
            PaintSettingSegment(
                title = title,
                icon = R.drawable.ic_layers,
                summary = stringResource(R.string.theme_value_dp, vm.layerRowHeightDp),
                options = listOf(
                    44 to stringResource(R.string.settings_layer_height_compact),
                    52 to stringResource(R.string.settings_layer_height_standard),
                    64 to stringResource(R.string.settings_layer_height_spacious),
                ),
                selected = vm.layerRowHeightDp,
                onSelect = vm::updateLayerRowHeight,
            )
        }
        searchItem(leftHand) { title ->
            HandednessSetting(title, vm.leftHandMode, vm::updateLeftHandMode)
        }
        searchItem(mask) { title ->
            PercentSettingSlider(
                title = title,
                icon = Icons.Rounded.Opacity,
                summary = R.string.theme_selection_mask_opacity_desc,
                value = vm.selectionMaskOpacity,
                valueRange = 0.10f..0.90f,
                onValueChange = vm::updateSelectionMaskOpacity,
            )
        }
    }
}

@Composable
private fun PercentSettingSlider(
    title: String,
    icon: ImageVector,
    @StringRes summary: Int,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    RevoSettingSlider(
        title = title,
        icon = { Icon(icon, null) },
        summary = stringResource(summary),
        value = value,
        valueText = stringResource(R.string.theme_value_percent, (value * 100).roundToInt()),
        valueRange = valueRange,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
    )
}
