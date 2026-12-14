/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.core.updateHuaweiDoubleTapAction
import com.reverie.paint.core.updateHuaweiHapticsEnabled
import com.reverie.paint.core.updateHuaweiLongPressAction
import com.reverie.paint.core.updateHuaweiPencilModelMode
import com.reverie.paint.core.updateHuaweiSideButtonErase
import com.reverie.paint.core.updateHuaweiSingleClickAction
import com.reverie.paint.core.updateHuaweiSqueezeAction
import com.reverie.paint.core.detectedHuaweiPencilModel
import com.reverie.paint.core.huaweiPencilModel

@Composable
internal fun HuaweiStylusConfigDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val builtInActionOptions = listOf(
        stringResource(R.string.stylus_action_switch_brush_eraser) to "toggle_eraser",
        stringResource(R.string.stylus_action_eraser_mode) to "eraser_mode",
        stringResource(R.string.stylus_action_follow_system) to "system",
        stringResource(R.string.stylus_action_undo) to "undo",
        stringResource(R.string.stylus_action_redo) to "redo",
        stringResource(R.string.stylus_action_quick_menu) to "toggle_quick_menu",
        stringResource(R.string.stylus_action_eyedropper) to "tool_picker",
        stringResource(R.string.stylus_action_prev_tool) to "toggle_last_tool",
        stringResource(R.string.stylus_action_quick_palette) to "tool_color",
        stringResource(R.string.stylus_action_none) to "none",
    )
    val actionOptions = rememberStylusActionOptions(vm, builtInActionOptions)

    val detectedEditionName = stringResource(vm.detectedHuaweiPencilModel.editionNameRes)
    val modelOptions = listOf(
        "AUTO" to stringResource(R.string.stylus_huawei_auto_model, detectedEditionName),
        "PRO" to stringResource(R.string.stylus_huawei_model_pro),
        "GEN3_NEARLINK" to stringResource(R.string.stylus_huawei_model_gen3),
        "GEN2" to stringResource(R.string.stylus_huawei_model_gen2),
        "GEN1" to stringResource(R.string.stylus_huawei_model_gen1),
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp)
                .heightIn(max = 700.dp)
                .fillMaxWidth()
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                StylusDialogHeader(
                    badgeText = "HUAWEI",
                    title = stringResource(R.string.stylus_huawei_title),
                    onClose = onDismiss,
                )

                Spacer(Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    // 1. 设备硬件规格与型号选择
                    StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_model))
                    StylusDialogCard {
                        val currentModelText = when (vm.huaweiPencilModelMode) {
                            "PRO" -> stringResource(R.string.stylus_huawei_model_pro)
                            "GEN3_NEARLINK" -> stringResource(R.string.stylus_huawei_model_gen3)
                            "GEN2" -> stringResource(R.string.stylus_huawei_model_gen2)
                            "GEN1" -> stringResource(R.string.stylus_huawei_model_gen1)
                            else -> stringResource(R.string.stylus_huawei_auto_model, detectedEditionName)
                        }
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.stylus_huawei_model),
                            currentText = currentModelText,
                            options = modelOptions.map { it.second },
                            onSelect = { idx ->
                                vm.updateHuaweiPencilModelMode(modelOptions[idx].first)
                            },
                        )
                        StylusDialogDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(vm.huaweiPencilModel.displayNameRes),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(Theme.cornerShape(6.dp))
                                        .background(if (vm.huaweiPencilModel.isNearLink) colors.accent.copy(alpha = 0.2f) else colors.panel)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = if (vm.huaweiPencilModel.isNearLink) {
                                             stringResource(R.string.stylus_huawei_press_16k)
                                        } else {
                                             stringResource(R.string.stylus_huawei_press_4k)
                                        },
                                        color = if (vm.huaweiPencilModel.isNearLink) colors.accent else colors.subText,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(vm.huaweiPencilModel.descRes),
                                color = colors.subText,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                            )
                        }
                    }

                    // 2. 笔身轻捏/挤压手势 (M-Pencil Pro)
                    if (vm.huaweiPencilModel.hasSqueeze) {
                        StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_squeeze))
                        StylusDialogCard {
                            val squeezeTitle = actionOptions.find { it.second == vm.huaweiSqueezeAction }?.first ?: actionOptions.find { it.second == "tool_color" }?.first ?: actionOptions[0].first
                            StylusDialogDropdownItem(
                                title = stringResource(R.string.stylus_huawei_squeeze_action),
                                currentText = squeezeTitle,
                                options = actionOptions.map { it.first },
                                onSelect = { idx ->
                                    vm.updateHuaweiSqueezeAction(actionOptions[idx].second)
                                },
                            )
                        }
                    }

                    // 3. 笔身双击手势
                    if (vm.huaweiPencilModel.hasDoubleTap) {
                        StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_double_tap))
                        StylusDialogCard {
                            val doubleClickTitle = actionOptions.find { it.second == vm.huaweiDoubleTapAction }?.first ?: actionOptions[0].first
                            StylusDialogDropdownItem(
                                title = stringResource(R.string.stylus_huawei_double_tap_action),
                                currentText = doubleClickTitle,
                                options = actionOptions.map { it.first },
                                onSelect = { idx ->
                                    vm.updateHuaweiDoubleTapAction(actionOptions[idx].second)
                                },
                            )
                        }
                    }

                    // 4. 物理侧键行为 (仅第一代 / M-Pen 具备物理实体按键)
                    if (!vm.huaweiPencilModel.hasDoubleTap) {
                        StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_side_key))
                        StylusDialogCard {
                            StylusDialogSwitchItem(
                                title = stringResource(R.string.stylus_huawei_hold_eraser),
                                summary = stringResource(R.string.stylus_huawei_hold_eraser_desc),
                                checked = vm.huaweiSideButtonErase,
                                onCheckedChange = { vm.updateHuaweiSideButtonErase(it) },
                            )
                            StylusDialogDivider()
                            val singleClickTitle = actionOptions.find { it.second == vm.huaweiSingleClickAction }?.first ?: actionOptions.last().first
                            StylusDialogDropdownItem(
                                title = stringResource(R.string.stylus_huawei_click_action),
                                currentText = singleClickTitle,
                                options = actionOptions.map { it.first },
                                onSelect = { idx ->
                                    vm.updateHuaweiSingleClickAction(actionOptions[idx].second)
                                },
                            )
                            StylusDialogDivider()
                            val longPressTitle = actionOptions.find { it.second == vm.huaweiLongPressAction }?.first ?: actionOptions[5].first
                            StylusDialogDropdownItem(
                                title = stringResource(R.string.stylus_huawei_long_press_action),
                                currentText = longPressTitle,
                                options = actionOptions.map { it.first },
                                onSelect = { idx ->
                                    vm.updateHuaweiLongPressAction(actionOptions[idx].second)
                                },
                            )
                        }
                    }

                    // 4. 触觉反馈
                    StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_haptics))
                    StylusDialogCard {
                        StylusDialogSwitchItem(
                            title = stringResource(R.string.stylus_huawei_haptics_title),
                            summary = stringResource(R.string.stylus_huawei_haptics_desc),
                            checked = vm.huaweiHapticsEnabled,
                            onCheckedChange = { vm.updateHuaweiHapticsEnabled(it) },
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    // 5. 提示卡片
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Theme.corners.md))
                            .background(colors.accent.copy(alpha = 0.08f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_help_circle),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier
                                .size(16.dp)
                                .padding(top = 1.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.stylus_huawei_hint),
                            color = colors.subText,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                StylusDialogDoneButton(onClick = onDismiss)
            }
        }
    }
}
