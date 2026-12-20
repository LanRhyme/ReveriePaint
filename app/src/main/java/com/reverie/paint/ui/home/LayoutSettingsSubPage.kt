/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.resetFloatingUiEdges
import com.reverie.paint.core.updateAppFontScale
import com.reverie.paint.core.updateAppUiScale
import com.reverie.paint.core.updateCanvasGridEnabled
import com.reverie.paint.core.updateCanvasGridOpacity
import com.reverie.paint.core.updateCanvasGridSizeDp
import com.reverie.paint.core.updateFitCanvasToEdges
import com.reverie.paint.core.updateFloatingUiEnabled
import com.reverie.paint.core.updateFloatingUiScale
import com.reverie.paint.core.updateLayerRowHeight
import com.reverie.paint.core.updateLeftHandMode
import com.reverie.paint.core.updatePaintingUiScale
import com.reverie.paint.core.updatePopupPanelOpacity
import com.reverie.paint.core.updateQuickSliderHeight
import com.reverie.paint.core.updateQuickSliderStyle
import com.reverie.paint.core.updateSelectionMaskOpacity
import com.reverie.paint.core.updateUiCornerScale
import com.reverie.paint.core.updateUiOpacity
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.ui.components.ReConfirmDialog
import com.reverie.paint.ui.theme.Motion
import kotlin.math.roundToInt

/**
 * 界面与布局: 画布网格、面板透明度与缩放、工作区停靠/浮动、图层行高与选区遮罩。
 */
@Composable
internal fun LayoutSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    var showFloatingLayoutDialog by remember { mutableStateOf(false) }
    var showSmallScreenWarningDialog by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val isSmallScreen = configuration.smallestScreenWidthDp < 600 || configuration.screenWidthDp < 600

    SettingsScrollContainer(
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = LocalSettingsContentMaxWidth.current)
                .padding(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 12.dp else 20.dp),
        ) {
            SettingSubPageHeader(
                title = stringResource(R.string.settings_layout),
                subtitle = stringResource(R.string.settings_layout_sub),
                showBackButton = showBackButton,
                compact = compact,
                onBack = onBack,
            )

            // Section 1: 画布显示
            SettingCategoryTitle(stringResource(R.string.layout_category_canvas))
            SettingGroup {
                val canvasItems = if (vm.canvasGridEnabled) 4 else 2
                SettingSwitchGroupItem(
                    icon = Icons.Rounded.FitScreen,
                    title = stringResource(R.string.settings_fit_canvas_to_edges),
                    summary = stringResource(R.string.settings_fit_canvas_to_edges_desc),
                    checked = vm.fitCanvasToEdges,
                    onCheckedChange = { vm.updateFitCanvasToEdges(it) },
                    shape = settingGroupShape(0, canvasItems),
                )
                SettingSwitchGroupItem(
                    icon = Icons.Rounded.GridOn,
                    title = stringResource(R.string.theme_canvas_grid_title),
                    summary = stringResource(R.string.theme_canvas_grid_desc),
                    checked = vm.canvasGridEnabled,
                    onCheckedChange = { vm.updateCanvasGridEnabled(it) },
                    shape = settingGroupShape(1, canvasItems),
                )

                AnimatedVisibility(
                    visible = vm.canvasGridEnabled,
                    enter = Motion.expandEnter(),
                    exit = Motion.collapseExit(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SettingSliderGroupItem(
                            icon = Icons.Rounded.Opacity,
                            title = stringResource(R.string.theme_canvas_grid_opacity),
                            summary = stringResource(R.string.theme_canvas_grid_opacity_desc),
                            valueText = "${(vm.canvasGridOpacity * 100).roundToInt()}%",
                            sliderFraction = (vm.canvasGridOpacity - 0.05f) / 0.55f,
                            shape = settingGroupShape(2, canvasItems),
                            onValueChange = { fraction ->
                                vm.updateCanvasGridOpacity(0.05f + fraction * 0.55f)
                            },
                        )

                        SettingSliderGroupItem(
                            icon = Icons.Rounded.AspectRatio,
                            title = stringResource(R.string.theme_canvas_grid_size),
                            summary = stringResource(R.string.theme_canvas_grid_size_desc),
                            valueText = "${vm.canvasGridSizeDp} dp",
                            sliderFraction = (vm.canvasGridSizeDp - 12f) / (48f - 12f),
                            shape = settingGroupShape(3, canvasItems),
                            onValueChange = { fraction ->
                                vm.updateCanvasGridSizeDp((12f + fraction * 36f).roundToInt())
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Section 2: 面板与尺寸
            SettingCategoryTitle(stringResource(R.string.theme_category_panels_scale))
            SettingGroup {
                val uiMin = com.reverie.paint.model.AppScaleConfig.UI_MIN
                val uiMax = com.reverie.paint.model.AppScaleConfig.UI_MAX
                val fontMin = com.reverie.paint.model.AppScaleConfig.FONT_MIN
                val fontMax = com.reverie.paint.model.AppScaleConfig.FONT_MAX

                var pendingUiScale by remember(vm.appUiScale) { mutableFloatStateOf(vm.appUiScale) }
                var pendingFontScale by remember(vm.appFontScale) { mutableFloatStateOf(vm.appFontScale) }

                SettingSliderGroupItem(
                    icon = Icons.Rounded.ZoomOutMap,
                    title = stringResource(R.string.layout_app_ui_scale_title),
                    summary = stringResource(R.string.layout_app_ui_scale_desc),
                    valueText = "${(pendingUiScale * 100).roundToInt()}%",
                    sliderFraction = ((pendingUiScale - uiMin) / (uiMax - uiMin)).coerceIn(0f, 1f),
                    shape = settingGroupShape(0, 8),
                    onValueChange = { fraction ->
                        pendingUiScale = com.reverie.paint.model.AppScaleConfig.sanitizeUiScale(
                            uiMin + fraction * (uiMax - uiMin),
                        )
                    },
                    onValueChangeFinished = {
                        vm.updateAppUiScale(pendingUiScale)
                    },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.FormatSize,
                    title = stringResource(R.string.layout_app_font_scale_title),
                    summary = stringResource(R.string.layout_app_font_scale_desc),
                    valueText = "${(pendingFontScale * 100).roundToInt()}%",
                    sliderFraction = ((pendingFontScale - fontMin) / (fontMax - fontMin)).coerceIn(0f, 1f),
                    shape = settingGroupShape(1, 8),
                    onValueChange = { fraction ->
                        pendingFontScale = com.reverie.paint.model.AppScaleConfig.sanitizeFontScale(
                            fontMin + fraction * (fontMax - fontMin),
                        )
                    },
                    onValueChangeFinished = {
                        vm.updateAppFontScale(pendingFontScale)
                    },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.Opacity,
                    title = stringResource(R.string.theme_opacity_main_panel),
                    summary = stringResource(R.string.theme_opacity_main_panel_desc),
                    valueText = "${(vm.uiOpacity * 100).toInt()}%",
                    sliderFraction = ((vm.uiOpacity - 0.2f) / 0.8f).coerceIn(0f, 1f),
                    shape = settingGroupShape(2, 8),
                    onValueChange = { vm.updateUiOpacity((0.2f + it * 0.8f).coerceIn(0.2f, 1f)) },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.Layers,
                    title = stringResource(R.string.theme_opacity_floating_panel),
                    summary = stringResource(R.string.theme_opacity_floating_panel_desc),
                    valueText = "${(vm.popupPanelOpacity * 100).toInt()}%",
                    sliderFraction = ((vm.popupPanelOpacity - 0.2f) / 0.8f).coerceIn(0f, 1f),
                    shape = settingGroupShape(3, 8),
                    onValueChange = { vm.updatePopupPanelOpacity((0.2f + it * 0.8f).coerceIn(0.2f, 1f)) },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.AspectRatio,
                    title = stringResource(R.string.theme_ui_scale_title),
                    summary = stringResource(R.string.theme_ui_scale_desc),
                    valueText = "${(vm.paintingUiScale * 100).toInt()}%",
                    sliderFraction = ((vm.paintingUiScale - 0.75f) / (1.35f - 0.75f)).coerceIn(0f, 1f),
                    shape = settingGroupShape(4, 8),
                    onValueChange = { fraction ->
                        val newScale = 0.75f + fraction * (1.35f - 0.75f)
                        vm.updatePaintingUiScale(newScale)
                    },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.Height,
                    title = stringResource(R.string.theme_quick_slider_height_title),
                    summary = stringResource(R.string.theme_quick_slider_height_desc),
                    valueText = "${vm.quickSliderHeightDp} dp",
                    sliderFraction = ((vm.quickSliderHeightDp - 100f) / (260f - 100f)).coerceIn(0f, 1f),
                    shape = settingGroupShape(5, 8),
                    onValueChange = { fraction ->
                        val newHeight = (100f + fraction * 160f).roundToInt()
                        vm.updateQuickSliderHeight(newHeight)
                    },
                )

                SettingSegmentGroupItem(
                    icon = Icons.Rounded.RoundedCorner,
                    title = stringResource(R.string.layout_quick_slider_style_title),
                    summary = stringResource(R.string.layout_quick_slider_style_desc),
                    options = listOf(
                        QuickSliderStyle.CLASSIC to stringResource(R.string.layout_quick_slider_style_classic),
                        QuickSliderStyle.PILL_KNOB to stringResource(R.string.layout_quick_slider_style_pill),
                        QuickSliderStyle.PILL_FILL to stringResource(R.string.layout_quick_slider_style_pill_fill),
                        QuickSliderStyle.CAPY to stringResource(R.string.layout_quick_slider_style_capy),
                    ),
                    selected = vm.quickSliderStyle,
                    shape = settingGroupShape(6, 8),
                    onSelect = { vm.updateQuickSliderStyle(it) },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.RoundedCorner,
                    title = stringResource(R.string.theme_corner_scale_title),
                    summary = stringResource(R.string.theme_corner_scale_desc),
                    valueText = "${(vm.uiCornerScale * 100).roundToInt()}%",
                    sliderFraction = (vm.uiCornerScale / 1.5f).coerceIn(0f, 1f),
                    shape = settingGroupShape(7, 8),
                    onValueChange = { fraction ->
                        val stepped = ((fraction * 30f).roundToInt() / 20f).coerceIn(0f, 1.5f)
                        vm.updateUiCornerScale(stepped)
                    },
                )
            }

            Spacer(Modifier.height(8.dp))

            // Section 3: 工作区与布局
            SettingCategoryTitle(stringResource(R.string.theme_category_workspace_layout))
            SettingGroup {
                val layoutCount = if (vm.floatingUiConfig.enabled) 5 else 2
                SettingRadioGroupItem(
                    title = stringResource(R.string.theme_layout_docked),
                    summary = stringResource(R.string.theme_layout_docked_desc),
                    selected = !vm.floatingUiConfig.enabled,
                    shape = settingGroupShape(0, layoutCount),
                    indentStart = 16.dp,
                    onClick = { vm.updateFloatingUiEnabled(false) },
                )

                SettingRadioGroupItem(
                    title = stringResource(R.string.theme_layout_floating),
                    summary = stringResource(R.string.theme_layout_floating_desc),
                    selected = vm.floatingUiConfig.enabled,
                    shape = settingGroupShape(1, layoutCount),
                    indentStart = 16.dp,
                    onClick = {
                        if (!vm.floatingUiConfig.enabled) {
                            if (isSmallScreen) {
                                showSmallScreenWarningDialog = true
                            } else {
                                vm.updateFloatingUiEnabled(true)
                            }
                        }
                    },
                )

                AnimatedVisibility(
                    visible = vm.floatingUiConfig.enabled,
                    enter = Motion.expandEnter(),
                    exit = Motion.collapseExit(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SettingNavGroupItem(
                            icon = Icons.AutoMirrored.Rounded.ViewSidebar,
                            title = stringResource(R.string.panel_dock_dialog_title),
                            summary = stringResource(R.string.panel_dock_dialog_tip),
                            shape = settingGroupShape(2, layoutCount),
                            onClick = { showFloatingLayoutDialog = true },
                        )

                        SettingSliderGroupItem(
                            icon = Icons.Rounded.AspectRatio,
                            title = stringResource(R.string.panel_dock_scale_title),
                            summary = stringResource(R.string.panel_dock_scale_desc),
                            valueText = "${(vm.floatingUiConfig.scale * 100).roundToInt()}%",
                            sliderFraction = ((vm.floatingUiConfig.scale - 0.70f) / (1.40f - 0.70f)).coerceIn(0f, 1f),
                            shape = settingGroupShape(3, layoutCount),
                            onValueChange = { fraction ->
                                val newScale = 0.70f + fraction * 0.70f
                                vm.updateFloatingUiScale(newScale)
                            },
                        )

                        SettingNavGroupItem(
                            icon = R.drawable.ic_undo,
                            title = stringResource(R.string.panel_dock_reset),
                            shape = settingGroupShape(4, layoutCount),
                            onClick = { vm.resetFloatingUiEdges() },
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // 图层、手势偏好与选区遮罩
            SettingGroup {
                SettingSegmentGroupItem(
                    icon = R.drawable.ic_layers,
                    title = stringResource(R.string.settings_layer_row_height),
                    summary = "${vm.layerRowHeightDp} dp",
                    options = listOf(
                        44 to stringResource(R.string.settings_layer_height_compact),
                        52 to stringResource(R.string.settings_layer_height_standard),
                        64 to stringResource(R.string.settings_layer_height_spacious),
                    ),
                    selected = vm.layerRowHeightDp,
                    shape = settingGroupShape(0, 3),
                    onSelect = { vm.updateLayerRowHeight(it) },
                )

                SettingSwitchGroupItem(
                    icon = Icons.AutoMirrored.Rounded.ViewSidebar,
                    title = stringResource(R.string.theme_left_hand_mode_title),
                    summary = stringResource(R.string.theme_left_hand_mode_desc),
                    checked = vm.leftHandMode,
                    shape = settingGroupShape(1, 3),
                    onCheckedChange = { vm.updateLeftHandMode(it) },
                )

                SettingSliderGroupItem(
                    icon = Icons.Rounded.Opacity,
                    title = stringResource(R.string.theme_selection_mask_opacity_title),
                    summary = stringResource(R.string.theme_selection_mask_opacity_desc),
                    valueText = "${(vm.selectionMaskOpacity * 100).roundToInt()}%",
                    sliderFraction = ((vm.selectionMaskOpacity - 0.10f) / (0.90f - 0.10f)).coerceIn(0f, 1f),
                    shape = settingGroupShape(2, 3),
                    onValueChange = { fraction ->
                        val newOpacity = (0.10f + fraction * 0.80f).coerceIn(0.10f, 0.90f)
                        vm.updateSelectionMaskOpacity(newOpacity)
                    },
                )
            }

            Spacer(Modifier.height(80.dp))
        }
    }

    if (showFloatingLayoutDialog) {
        com.reverie.paint.ui.painting.FloatingLayoutConfigDialog(
            vm = vm,
            onDismiss = { showFloatingLayoutDialog = false },
        )
    }

    if (showSmallScreenWarningDialog) {
        ReConfirmDialog(
            title = stringResource(R.string.theme_floating_small_screen_title),
            message = stringResource(R.string.theme_floating_small_screen_msg),
            confirmText = stringResource(R.string.common_confirm_enable),
            cancelText = stringResource(R.string.common_cancel),
            onConfirm = {
                showSmallScreenWarningDialog = false
                vm.updateFloatingUiEnabled(true)
            },
            onDismiss = { showSmallScreenWarningDialog = false },
        )
    }
}
