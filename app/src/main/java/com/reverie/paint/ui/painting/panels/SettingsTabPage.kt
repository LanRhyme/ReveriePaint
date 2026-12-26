/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.ui.components.SliderReadout
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.BackKeyAction
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.RotationSnap
import com.reverie.paint.model.descRes
import com.reverie.paint.model.iconRes
import com.reverie.paint.model.labelRes
import com.reverie.paint.ui.components.QuickSliderStyleSelector
import com.reverie.paint.ui.painting.CanvasEditMenuCustomizeDialog
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.paintShape
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoRadioButton
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.revoHover
import top.reverienook.revo.ui.verticalFeatherEdge

@Composable
internal fun SettingsTabPage(
    vm: PaintViewModel,
    onClose: () -> Unit,
) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    var currentSubPage by remember { mutableStateOf<String?>(null) }
    var canvasEditMenuCustomizeOpen by remember { mutableStateOf(false) }
    var selectingTriggerForAction by remember { mutableStateOf<GestureTrigger?>(null) }

    AnimatedVisibility(
        visible = canvasEditMenuCustomizeOpen,
        enter = fadeIn(motion.enterSpring()),
        exit = fadeOut(motion.exitTween(150)),
    ) {
        CanvasEditMenuCustomizeDialog(vm, onDismiss = { canvasEditMenuCustomizeOpen = false })
    }

    selectingTriggerForAction?.let { trigger ->
        ActionPickerSheet(
            trigger = trigger,
            currentAction = vm.gestureConfig.getActionForTrigger(trigger) ?: GestureAction.NONE,
            vm = vm,
            onDismiss = { selectingTriggerForAction = null },
        )
    }

    AnimatedContent(
        targetState = currentSubPage,
        transitionSpec = {
            fadeIn(motion.enterSpring())
                .togetherWith(fadeOut(motion.exitTween(100)))
        },
        label = "SettingsSubPageTransition",
    ) { subPage ->
        when (subPage) {
            // ---- 1. 视图显示 ----
            "VIEW" -> {
                val viewScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalFeatherEdge(viewScroll)
                        .verticalScroll(viewScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubPageHeader(
                        title = stringResource(R.string.settings_view_display),
                        onBack = { currentSubPage = null },
                    )

                    // 控件与交互设置卡片
                    SettingsCard {
                        // 快捷滑块: 单选 流量 vs 不透明度
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                stringResource(R.string.settings_quick_slider),
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                color = colors.text,
                                fontSize = 13.sp,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // 流量 (Flow)
                                val isFlow = vm.quickSliderMode == 1
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { vm.updateQuickSliderMode(1) },
                                ) {
                                    RevoRadioButton(selected = isFlow, onClick = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(R.string.settings_quick_slider_flow),
                                        color = if (isFlow) colors.text else colors.subText,
                                        fontSize = 12.sp,
                                    )
                                }

                                // 不透明度 (Opacity)
                                val isOpacity = vm.quickSliderMode == 0
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { vm.updateQuickSliderMode(0) },
                                ) {
                                    RevoRadioButton(selected = isOpacity, onClick = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(R.string.settings_quick_slider_opacity),
                                        color = if (isOpacity) colors.text else colors.subText,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }

                        SettingsInnerDivider()

                        // 侧边滑块外观样式
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.layout_quick_slider_style_title),
                                color = colors.text,
                                fontSize = 13.sp,
                            )
                            Text(
                                text = stringResource(R.string.layout_quick_slider_style_desc),
                                color = colors.subText,
                                fontSize = 11.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            QuickSliderStyleSelector(
                                selected = vm.quickSliderStyle,
                                onSelect = { vm.updateQuickSliderStyle(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 面板固定与自由平移 (画笔与图层面板)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_panel_pinning_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_panel_pinning_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.panelPinningEnabled,
                                onCheckedChange = { vm.updatePanelPinningEnabled(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 运笔靠近面板时半透明避让（50% 内容/背景 + 100% 边框/阴影）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.auto_hide_panels_on_stroke_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.auto_hide_panels_on_stroke_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.autoHidePanelsOnStroke,
                                onCheckedChange = { vm.updateAutoHidePanelsOnStroke(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // ABR 导入混合模式策略 (柔和容错 vs 严格精准)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_abr_blend_policy_title),
                                color = colors.text,
                                fontSize = 13.sp,
                            )
                            Text(
                                text = stringResource(R.string.settings_abr_blend_policy_desc),
                                color = colors.subText,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val isCompat = vm.abrBlendPolicy == AbrBlendModes.Policy.COMPAT_SAFE
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { vm.abrBlendPolicy = AbrBlendModes.Policy.COMPAT_SAFE },
                                ) {
                                    RevoRadioButton(selected = isCompat, onClick = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(R.string.settings_abr_blend_policy_compat),
                                        color = if (isCompat) colors.text else colors.subText,
                                        fontSize = 12.sp,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { vm.abrBlendPolicy = AbrBlendModes.Policy.PRECISION },
                                ) {
                                    RevoRadioButton(selected = !isCompat, onClick = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(R.string.settings_abr_blend_policy_precision),
                                        color = if (!isCompat) colors.text else colors.subText,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }

                        SettingsInnerDivider()

                        // 图层面板顶部按钮行为 (默认关闭为剪切蒙版，开启为继承透明度)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_layer_header_inherit_alpha_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_layer_header_inherit_alpha_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.layerHeaderInheritAlpha,
                                onCheckedChange = { vm.updateLayerHeaderInheritAlpha(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 大笔刷性能保护
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_large_brush_guard_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_large_brush_guard_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.largeBrushGuardEnabled,
                                onCheckedChange = { vm.updateLargeBrushGuardEnabled(it) },
                            )
                        }
                    }

                    // 画布视口与辅助设置卡片
                    SettingsCard {
                        // 画布可旋转
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                stringResource(R.string.settings_canvas_rotation),
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                color = colors.text, fontSize = 13.sp,
                            )
                            RevoSwitch(
                                checked = vm.canvasRotationEnabled,
                                onCheckedChange = { vm.updateCanvasRotationEnabled(it) },
                            )
                        }

                        // 旋转吸附阈值 (仅在允许旋转时可配置; 0° 表示关闭吸附)
                        if (vm.canvasRotationEnabled) {
                            SettingsInnerDivider()

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        stringResource(R.string.settings_canvas_rotation_snap),
                                        color = colors.text,
                                        fontSize = 13.sp,
                                    )
                                    SliderReadout(
                                        if (vm.canvasRotationSnapDegrees <= 0f) {
                                            stringResource(R.string.settings_canvas_rotation_snap_off)
                                        } else {
                                            stringResource(
                                                R.string.settings_canvas_rotation_snap_format,
                                                vm.canvasRotationSnapDegrees.roundToInt(),
                                            )
                                        },
                                        vm.canvasRotationSnapDegrees,
                                        0f..RotationSnap.MAX_THRESHOLD_DEGREES, "°",
                                        onConfirm = vm::updateCanvasRotationSnapDegrees,
                                    )
                                }

                                Spacer(Modifier.height(8.dp))

                                // 0 ~ MAX 映射到 0~1; 拖到最左即关闭吸附
                                RevoSlider(
                                    modifier = Modifier.height(20.dp),
                                    value = (vm.canvasRotationSnapDegrees / RotationSnap.MAX_THRESHOLD_DEGREES)
                                        .coerceIn(0f, 1f),
                                    onValueChange = { frac ->
                                        vm.updateCanvasRotationSnapDegrees(frac * RotationSnap.MAX_THRESHOLD_DEGREES)
                                    },
                                )
                            }
                        }

                        SettingsInnerDivider()

                        // 放大插值
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                stringResource(R.string.settings_magnification_interpolation),
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                color = colors.text, fontSize = 13.sp,
                            )
                            RevoSwitch(
                                checked = vm.magnificationInterpolation,
                                onCheckedChange = { vm.updateMagnificationInterpolation(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 放大显示网格线
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                stringResource(R.string.settings_pixel_grid),
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                color = colors.text,
                                fontSize = 13.sp,
                            )
                            RevoSwitch(
                                checked = vm.pixelGridEnabled,
                                onCheckedChange = { vm.updatePixelGridEnabled(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 撤销操作提醒
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                stringResource(R.string.settings_undo_toast),
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                color = colors.text,
                                fontSize = 13.sp,
                            )
                            RevoSwitch(
                                checked = vm.undoToastEnabled,
                                onCheckedChange = { vm.updateUndoToastEnabled(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 画布缩放与旋转提示弹窗
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_transform_toast_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_transform_toast_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.transformToastEnabled,
                                onCheckedChange = { vm.updateTransformToastEnabled(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 滑动撤销条
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_undo_scrub_bar_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_undo_scrub_bar_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.undoBarEnabled,
                                onCheckedChange = { vm.updateUndoBarEnabled(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 图层切换内容闪现
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_layer_flash),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_layer_flash_sub),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.layerFlashEnabled,
                                onCheckedChange = { vm.updateLayerFlashEnabled(it) },
                            )
                        }

                        SettingsInnerDivider()

                        // 笔刷上限跟随画布
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_brush_size_scales_with_canvas_title),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_brush_size_scales_with_canvas_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.brushSizeScalesWithCanvas,
                                onCheckedChange = { vm.updateBrushSizeScalesWithCanvas(it) },
                            )
                        }
                    }
                }
            }

            // ---- 2. 快捷键设置 (独立页: 搜索/分类/多按键/方案/冲突) ----
            "SHORTCUTS" -> {
                ShortcutSettingsPage(vm = vm, onBack = { currentSubPage = null })
            }

            // ---- 3. 手势设置 ----
            "GESTURE" -> {
                val gestureScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalFeatherEdge(gestureScroll)
                        .verticalScroll(gestureScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubPageHeader(
                        title = stringResource(R.string.settings_gestures),
                        onBack = { currentSubPage = null },
                    )

                    // 卡片 1: 画笔触控调节 (独立的连续交互开关)
                    Text(
                        stringResource(R.string.gesture_brush_adjust_group),
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    )
                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    stringResource(R.string.brush_slide_adjust_title),
                                    color = colors.text, fontSize = 13.sp,
                                )
                                Text(
                                    stringResource(R.string.brush_slide_adjust_desc),
                                    color = colors.subText, fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.brushSlideAdjustEnabled,
                                onCheckedChange = { vm.updateBrushSlideAdjustEnabled(it) },
                            )
                        }
                    }

                    // 卡片 2: 快捷手势映射 (核心离散手势)
                    Text(
                        stringResource(R.string.gesture_mappings_title),
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                    )
                    SettingsCard {
                        for ((index, trigger) in GestureConfig.PRIMARY_TRIGGERS.withIndex()) {
                            if (index > 0) SettingsInnerDivider()
                            val isTwoFingerConflict = (trigger == GestureTrigger.TWO_FINGER_DOUBLE_TAP || trigger == GestureTrigger.TWO_FINGER_LONG_PRESS) &&
                                (vm.gestureConfig.getActionForTrigger(GestureTrigger.TWO_FINGER_TAP) ?: GestureAction.NONE) != GestureAction.NONE
                            val isThreeFingerConflict = (trigger == GestureTrigger.THREE_FINGER_DOUBLE_TAP || trigger == GestureTrigger.THREE_FINGER_LONG_PRESS) &&
                                (vm.gestureConfig.getActionForTrigger(GestureTrigger.THREE_FINGER_TAP) ?: GestureAction.NONE) != GestureAction.NONE
                            val isAutoDisabled = isTwoFingerConflict || isThreeFingerConflict

                            GestureTriggerRow(
                                trigger = trigger,
                                action = vm.gestureConfig.getActionForTrigger(trigger) ?: GestureAction.NONE,
                                disabled = isAutoDisabled,
                                disabledHint = if (isAutoDisabled) stringResource(R.string.gesture_disabled_due_to_tap) else null,
                                onClick = {
                                    if (isTwoFingerConflict) {
                                        vm.showActionToast(R.string.gesture_toast_disable_two_finger_tap)
                                    } else if (isThreeFingerConflict) {
                                        vm.showActionToast(R.string.gesture_toast_disable_three_finger_tap)
                                    } else {
                                        selectingTriggerForAction = trigger
                                    }
                                },
                            )
                            if (trigger == GestureTrigger.THREE_FINGER_SWIPE_DOWN && vm.brushSlideAdjustEnabled) {
                                Text(
                                    stringResource(R.string.gesture_three_finger_slide_priority_hint),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                            if (trigger == GestureTrigger.THREE_FINGER_SWIPE_DOWN &&
                                vm.gestureConfig.getActionForTrigger(GestureTrigger.THREE_FINGER_SWIPE_DOWN) == GestureAction.QUICK_MENU
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    RevoTextButton(
                                        onClick = { canvasEditMenuCustomizeOpen = true },
                                        contentColor = colors.accent,
                                    ) {
                                        Text(stringResource(R.string.canvas_edit_customize), fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        SettingsInnerDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            RevoTextButton(
                                onClick = { vm.resetGestureConfigToDefaults() },
                                contentColor = colors.accent,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.gesture_reset_defaults), fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // 系统截屏提示
                    if (vm.gestureConfig.getTrigger(GestureAction.QUICK_MENU) == GestureTrigger.THREE_FINGER_SWIPE_DOWN) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RevoTheme.corners.paintShape(10.dp))
                                .background(settingsPanelContainerColor())
                                .border(1.dp, colors.hairline, RevoTheme.corners.paintShape(10.dp))
                                .padding(10.dp),
                        ) {
                            Text(
                                stringResource(R.string.gesture_screenshot_tip),
                                color = colors.subText,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }

                    // 卡片 2: 辅助与画布控制
                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    stringResource(R.string.settings_pen_mode_single_finger_pan_title),
                                    color = colors.text, fontSize = 13.sp,
                                )
                                Text(
                                    stringResource(R.string.settings_pen_mode_single_finger_pan_desc),
                                    color = colors.subText, fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.penModeSingleFingerPanEnabled,
                                onCheckedChange = { vm.updatePenModeSingleFingerPan(it) },
                            )
                        }

                        SettingsInnerDivider()

                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(
                                stringResource(R.string.settings_back_key_title),
                                color = colors.text,
                                fontSize = 13.sp,
                            )
                            Text(
                                stringResource(R.string.settings_back_key_desc),
                                color = colors.subText,
                                fontSize = 11.sp,
                            )

                            Spacer(Modifier.height(8.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(32.dp)
                                    .clip(RevoTheme.corners.paintShape(8.dp))
                                    .background(colors.panel)
                                    .padding(2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                for (action in BackKeyAction.entries) {
                                    val isSelected = vm.backKeyAction == action
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(RevoTheme.corners.paintShape(6.dp))
                                            .background(if (isSelected) colors.accent else Color.Transparent)
                                            .clickable { vm.updateBackKeyAction(action) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            stringResource(action.labelRes()),
                                            color = if (isSelected) colors.onAccent else colors.subText,
                                            fontSize = 11.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }

                        SettingsInnerDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    stringResource(R.string.settings_allow_edge_back_title),
                                    color = colors.text, fontSize = 13.sp,
                                )
                                Text(
                                    stringResource(R.string.settings_allow_edge_back_desc),
                                    color = colors.subText, fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.allowEdgeBackGesture,
                                onCheckedChange = { vm.updateAllowEdgeBackGesture(it) },
                            )
                        }

                        SettingsInnerDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    stringResource(R.string.settings_gesture_continuous_undo_title),
                                    color = colors.text, fontSize = 13.sp,
                                )
                                Text(
                                    stringResource(R.string.settings_gesture_continuous_undo_desc),
                                    color = colors.subText, fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.gestureContinuousUndo,
                                onCheckedChange = { vm.updateGestureContinuousUndo(it) },
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RevoTheme.corners.paintShape(10.dp))
                            .background(settingsPanelContainerColor())
                            .border(1.dp, colors.hairline, RevoTheme.corners.paintShape(10.dp))
                            .padding(10.dp),
                    ) {
                        Text(
                            stringResource(R.string.settings_gesture_pen_hint),
                            color = colors.subText,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            // ---- 4. 颜色设置 ----
            "COLOR" -> {
                val colorScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalFeatherEdge(colorScroll)
                        .verticalScroll(colorScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubPageHeader(
                        title = stringResource(R.string.settings_color_title),
                        onBack = { currentSubPage = null },
                    )

                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    stringResource(R.string.settings_eyedropper_long_press_title),
                                    color = colors.text, fontSize = 13.sp,
                                )
                                Text(
                                    if (vm.penOnlyMode) stringResource(R.string.settings_eyedropper_long_press_stylus_desc)
                                    else stringResource(R.string.settings_eyedropper_long_press_finger_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.longPressEyedropperEnabled,
                                onCheckedChange = { vm.updateLongPressEyedropperEnabled(it) },
                            )
                        }

                        if (vm.longPressEyedropperEnabled) {
                            SettingsInnerDivider()

                            val sensitivityLabels = listOf(
                                stringResource(R.string.settings_eyedropper_speed_lowest),
                                stringResource(R.string.settings_eyedropper_speed_slow),
                                stringResource(R.string.settings_eyedropper_speed_normal),
                                stringResource(R.string.settings_eyedropper_speed_fast),
                                stringResource(R.string.settings_eyedropper_speed_highest),
                            )
                            val sensitivityTimes = listOf("600ms", "520ms", "450ms", "380ms", "320ms")
                            val curIdx = (vm.eyedropperSensitivity - 1).coerceIn(0, 4)

                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(R.string.settings_eyedropper_sensitivity),
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        color = colors.text, fontSize = 13.sp,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RevoTheme.corners.paintShape(4.dp))
                                            .background(colors.panel)
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            stringResource(
                                                R.string.settings_eyedropper_level_summary,
                                                vm.eyedropperSensitivity,
                                                sensitivityLabels[curIdx],
                                                sensitivityTimes[curIdx]
                                            ),
                                            color = colors.subText,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }

                                Spacer(Modifier.height(8.dp))

                                RevoSegmentedBar(
                                    count = 5,
                                    selectedIndex = (vm.eyedropperSensitivity - 1).coerceIn(0, 4),
                                    onSelect = { vm.updateEyedropperSensitivity(it + 1) },
                                    modifier = Modifier.fillMaxWidth().height(32.dp),
                                ) { index, active ->
                                    Text(
                                        stringResource(R.string.settings_eyedropper_level_suffix, index + 1),
                                        color = if (active) colors.onAccent else colors.subText,
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    )
                                }
                            }

                            SettingsInnerDivider()

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        stringResource(R.string.settings_eyedropper_stylus_in_pen_mode_title),
                                        color = colors.text, fontSize = 13.sp,
                                    )
                                    Text(
                                        stringResource(R.string.settings_eyedropper_stylus_in_pen_mode_desc),
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                    )
                                }
                                RevoSwitch(
                                    checked = vm.penModeStylusEyedropperEnabled,
                                    onCheckedChange = { vm.updatePenModeStylusEyedropperEnabled(it) },
                                )
                            }
                        }
                    }

                    SettingsCard {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(
                                stringResource(R.string.settings_eyedropper_style_title),
                                color = colors.text, fontSize = 13.sp,
                            )
                            Text(
                                text = if (vm.eyedropperLoupeStyle == EyedropperLoupeStyle.CENTERED) {
                                    stringResource(R.string.settings_eyedropper_style_centered_desc)
                                } else {
                                    stringResource(R.string.settings_eyedropper_style_classic_desc)
                                },
                                color = colors.subText,
                                fontSize = 11.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            val styleOptions = listOf(
                                EyedropperLoupeStyle.CENTERED to R.string.settings_eyedropper_style_centered,
                                EyedropperLoupeStyle.CLASSIC to R.string.settings_eyedropper_style_classic,
                            )
                            val styleIdx = styleOptions.indexOfFirst { it.first == vm.eyedropperLoupeStyle }.coerceAtLeast(0)
                            RevoSegmentedBar(
                                count = styleOptions.size,
                                selectedIndex = styleIdx,
                                onSelect = { idx ->
                                    styleOptions.getOrNull(idx)?.let { vm.updateEyedropperLoupeStyle(it.first) }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp),
                                trackColor = colors.panel,
                                pillColor = colors.accent,
                                trackCornerRadius = RevoTheme.corners.md,
                                pillCornerRadius = RevoTheme.corners.sm,
                            ) { idx, isActive ->
                                Text(
                                    text = stringResource(styleOptions[idx].second),
                                    color = if (isActive) colors.onAccent else colors.subText,
                                    fontSize = 11.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }

                        SettingsInnerDivider()

                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(
                                stringResource(R.string.settings_eyedropper_offset_title),
                                color = colors.text, fontSize = 13.sp,
                            )
                            Text(
                                text = stringResource(R.string.settings_eyedropper_offset_desc),
                                color = colors.subText,
                                fontSize = 11.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            val offsetOptions = listOf(
                                EyedropperOffsetDirection.NONE to R.string.settings_eyedropper_offset_none,
                                EyedropperOffsetDirection.TOP to R.string.settings_eyedropper_offset_top,
                                EyedropperOffsetDirection.TOP_LEFT to R.string.settings_eyedropper_offset_top_left,
                                EyedropperOffsetDirection.TOP_RIGHT to R.string.settings_eyedropper_offset_top_right,
                            )
                            val offsetIdx = offsetOptions.indexOfFirst { it.first == vm.eyedropperOffsetDirection }.coerceAtLeast(0)
                            RevoSegmentedBar(
                                count = offsetOptions.size,
                                selectedIndex = offsetIdx,
                                onSelect = { idx ->
                                    offsetOptions.getOrNull(idx)?.let { vm.updateEyedropperOffsetDirection(it.first) }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp),
                                trackColor = colors.panel,
                                pillColor = colors.accent,
                                trackCornerRadius = RevoTheme.corners.md,
                                pillCornerRadius = RevoTheme.corners.sm,
                            ) { idx, isActive ->
                                Text(
                                    text = stringResource(offsetOptions[idx].second),
                                    color = if (isActive) colors.onAccent else colors.subText,
                                    fontSize = 11.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    stringResource(R.string.settings_color_wheel_compare_title),
                                    color = colors.text, fontSize = 13.sp,
                                )
                                Text(
                                    stringResource(R.string.settings_color_wheel_compare_desc),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            RevoSwitch(
                                checked = vm.colorWheelCompareEnabled,
                                onCheckedChange = { vm.updateColorWheelCompareEnabled(it) },
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RevoTheme.corners.paintShape(10.dp))
                            .background(settingsPanelContainerColor())
                            .border(1.dp, colors.hairline, RevoTheme.corners.paintShape(10.dp))
                            .padding(10.dp),
                    ) {
                        Text(
                            stringResource(R.string.settings_eyedropper_footer_desc),
                            color = colors.subText,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            // ---- 主设置页 ----
            else -> {
                val mainScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalFeatherEdge(mainScroll)
                        .verticalScroll(mainScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 1. 触控与手写笔
                    SettingsGroupCard(title = stringResource(R.string.settings_group_touch_stylus)) {
                        PanelSettingRow(
                            title = stringResource(R.string.settings_pen_mode),
                            icon = R.drawable.ic_pencil,
                        ) {
                            RevoSwitch(
                                checked = vm.penOnlyMode,
                                onCheckedChange = { vm.updatePenOnlyMode(it) },
                            )
                        }

                        SettingsInnerDivider()

                        PanelSettingRow(
                            title = stringResource(R.string.setting_speed_simulated_pressure_title),
                            icon = R.drawable.ic_brush_quick,
                        ) {
                            RevoSwitch(
                                checked = vm.speedSimulatedPressureEnabled,
                                onCheckedChange = { vm.updateSpeedSimulatedPressureEnabled(it) },
                            )
                        }

                        if (vm.speedSimulatedPressureEnabled) {
                            SettingsInnerDivider()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(R.string.setting_speed_pressure_influence_title),
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        color = colors.subText,
                                        fontSize = 12.sp,
                                    )
                                    SliderReadout(
                                        "${(vm.speedPressureInfluence * 100).toInt()}%",
                                        vm.speedPressureInfluence, 0.05f..1f, "%",
                                        onConfirm = vm::updateSpeedPressureInfluence,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                RevoSlider(
                                    modifier = Modifier.height(20.dp),
                                    value = ((vm.speedPressureInfluence - 0.05f) / (1.0f - 0.05f)).coerceIn(0f, 1f),
                                    onValueChange = { frac ->
                                        vm.updateSpeedPressureInfluence(0.05f + frac * (1.0f - 0.05f))
                                    },
                                )
                            }
                        }

                        SettingsInnerDivider()

                        SettingNavRow(
                            title = stringResource(R.string.settings_gestures),
                            icon = R.drawable.ic_hand,
                        ) {
                            currentSubPage = "GESTURE"
                        }

                        SettingsInnerDivider()

                        SettingNavRow(
                            title = stringResource(R.string.settings_stylus),
                            icon = R.drawable.ic_pencil,
                        ) {
                            vm.openMoreSettings("STYLUS")
                            onClose()
                        }
                    }

                    // 2. 显示与色彩
                    SettingsGroupCard(title = stringResource(R.string.settings_group_canvas_display)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(stringResource(R.string.pigment_mixing), color = colors.text, fontSize = 13.sp)
                                Text(
                                    stringResource(R.string.pigment_mixing_hint),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                )
                            }
                            RevoSwitch(checked = vm.pigmentMixing, onCheckedChange = vm::updatePigmentMixing)
                        }
                        SettingsInnerDivider()

                        SettingNavRow(
                            title = stringResource(R.string.settings_view_display),
                            icon = R.drawable.ic_canvas_tab,
                        ) {
                            currentSubPage = "VIEW"
                        }

                        SettingsInnerDivider()

                        SettingNavRow(
                            title = stringResource(R.string.settings_color_title),
                            icon = R.drawable.ic_picker,
                        ) {
                            currentSubPage = "COLOR"
                        }
                    }

                    // 3. 效率与辅助
                    SettingsGroupCard(title = stringResource(R.string.settings_group_efficiency)) {
                        SettingNavRow(
                            title = stringResource(R.string.settings_shortcuts_title),
                            icon = R.drawable.ic_grid,
                        ) {
                            currentSubPage = "SHORTCUTS"
                        }

                        SettingsInnerDivider()

                        StrokeSmoothingSettings(vm)
                    }

                    // 4. 高级设置
                    SettingsGroupCard(title = stringResource(R.string.settings_group_advanced)) {
                        SettingNavRow(
                            title = stringResource(R.string.settings_replay_onboarding),
                            icon = R.drawable.ic_help_circle,
                        ) {
                            vm.startOnboarding()
                            onClose()
                        }

                        SettingsInnerDivider()

                        SettingNavRow(
                            title = stringResource(R.string.plugin_manager_entry),
                            icon = R.drawable.ic_plugin,
                        ) {
                            vm.pluginManagerOpen = true
                            onClose()
                        }

                        SettingsInnerDivider()

                        SettingNavRow(
                            title = stringResource(R.string.settings_more_settings),
                            icon = R.drawable.ic_settings,
                        ) {
                            vm.openMoreSettings("MAIN")
                            onClose()
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun SettingNavRow(
    title: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    PanelSettingRow(
        title = title,
        icon = icon,
        modifier = Modifier
            .clip(PaintCornerShape(RevoTheme.corners.sm))
            .revoHover()
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .pressScale(source, pressedScale = 0.985f),
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = RevoTheme.colors.subText.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp),
        )
    }
}

// 浮层宽度只有 350 dp，入口和开关共用同一列图标及文字，长标题向下换行
@Composable
private fun PanelSettingRow(
    title: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = colors.icon)
        Text(title, Modifier.weight(1f), color = colors.text, fontSize = 13.sp, lineHeight = 17.sp)
        trailing()
    }
}

@Composable
internal fun SettingInfoRow(
    label: String,
    value: String,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.subText, fontSize = 12.sp, modifier = Modifier.width(72.dp))
        Text(value, color = colors.text, fontSize = 12.sp)
    }
}

@Composable
private fun SettingsGroupCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = colors.subText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        SettingsCard(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), content = content)
    }
}

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    // 让下层的面板玻璃透出来，避免叠一层设置页的不透明底色
    Column(
        modifier = modifier.fillMaxWidth()
            .clip(RevoTheme.corners.paintShape(14.dp))
            .background(settingsPanelContainerColor())
            .padding(contentPadding),
        content = content,
    )
}

@Composable
private fun SettingsInnerDivider() {
    Spacer(Modifier.height(2.dp))
}

@Composable
private fun SubPageHeader(
    title: String,
    onBack: () -> Unit,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RevoTheme.corners.paintShape(8.dp))
                .clickable { onBack() }
                .padding(vertical = 4.dp, horizontal = 2.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_left),
                contentDescription = stringResource(R.string.common_back),
                tint = colors.text,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        action?.invoke()
    }
}

@Composable
private fun ActionPickerSheet(
    trigger: GestureTrigger,
    currentAction: GestureAction,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val allActions = GestureConfig.TRIGGER_SUPPORTED_ACTIONS[trigger] ?: listOf(GestureAction.NONE)
    val actionScroll = rememberScrollState()

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 420.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(
                    stringResource(R.string.gesture_select_action_title),
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(trigger.labelRes()),
                    color = colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalFeatherEdge(actionScroll, edgeHeight = 16.dp)
                    .verticalScroll(actionScroll),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                allActions.forEach { action ->
                    val isSelected = action == currentAction
                    val boundTrigger = if (action != GestureAction.NONE) {
                        vm.gestureConfig.getTrigger(action).takeIf { it != trigger && it != GestureTrigger.NONE }
                    } else null

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RevoTheme.corners.paintShape(8.dp))
                            .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable {
                                vm.updateTriggerAction(trigger, action)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RevoRadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            painterResource(action.iconRes()),
                            contentDescription = null,
                            tint = if (isSelected) colors.accent else colors.subText,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(action.labelRes()),
                                    color = if (isSelected) colors.accent else colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                )
                                if (boundTrigger != null) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "(${stringResource(boundTrigger.labelRes())})",
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            Text(
                                stringResource(action.descRes()),
                                color = colors.subText,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = onDismiss, contentColor = colors.accent) {
                    Text(stringResource(R.string.close), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun GestureTriggerRow(
    trigger: GestureTrigger,
    action: GestureAction,
    onClick: () -> Unit,
    disabled: Boolean = false,
    disabledHint: String? = null,
) {
    val colors = RevoTheme.colors
    val alpha = if (disabled) 0.5f else 1f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RevoTheme.corners.paintShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                stringResource(trigger.labelRes()),
                color = colors.text.copy(alpha = alpha),
                fontSize = 13.sp,
            )
            if (disabledHint != null) {
                Text(
                    disabledHint,
                    color = colors.subText.copy(alpha = 0.7f),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 1.dp),
                )
            } else if (trigger == GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE) {
                Text(
                    stringResource(R.string.gesture_trigger_single_finger_touch_slide_desc),
                    color = colors.subText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        val displayAction = if (disabled) GestureAction.NONE else action
        val inactive = displayAction == GestureAction.NONE
        val chipShape = PaintCornerShape(RevoTheme.corners.sm)
        Box(
            modifier = Modifier
                .clip(chipShape)
                .background(
                    if (inactive) colors.panelHi.copy(alpha = 0.4f) else colors.accent.copy(alpha = 0.15f),
                )
                .border(
                    1.dp,
                    if (inactive) colors.hairline else colors.accent.copy(alpha = 0.35f),
                    chipShape,
                ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!inactive) {
                    Icon(
                        painterResource(displayAction.iconRes()),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    stringResource(displayAction.labelRes()),
                    color = if (inactive) colors.subText.copy(alpha = 0.7f) else colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = if (inactive) colors.subText.copy(alpha = 0.4f) else colors.accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
