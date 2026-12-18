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
import com.reverie.paint.core.stylus.StylusBrand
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
                    iconRes = R.drawable.ic_pen_huawei,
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
                        StylusModelPicker(vm.huaweiPencilModelMode, modelOptions) {
                            vm.updateHuaweiPencilModelMode(it)
                        }
                        StylusDialogDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            StylusModelDetails {
                                Text(
                                    text = stringResource(vm.huaweiPencilModel.displayNameRes),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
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
                            StylusActionRow(
                                vm, R.string.stylus_huawei_squeeze_action, vm.huaweiSqueezeAction,
                            ) { vm.updateHuaweiSqueezeAction(it) }
                        }
                    }

                    // 3. 笔身双击手势
                    if (vm.huaweiPencilModel.hasDoubleTap) {
                        StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_double_tap))
                        StylusDialogCard {
                            StylusActionRow(
                                vm, R.string.stylus_huawei_double_tap_action, vm.huaweiDoubleTapAction,
                                system = true,
                            ) { vm.updateHuaweiDoubleTapAction(it) }
                        }
                    }

                    // 4. 物理侧键行为 (仅第一代 / M-Pen 具备物理实体按键)
                    if (!vm.huaweiPencilModel.hasDoubleTap) {
                        StylusDialogSectionTitle(stringResource(R.string.stylus_huawei_side_key))
                        StylusDialogCard {
                            BrandHoldRow(vm, StylusBrand.HUAWEI_MPENCIL)
                            StylusDialogDivider()
                            StylusActionRow(
                                vm, R.string.stylus_huawei_click_action, vm.huaweiSingleClickAction,
                            ) { vm.updateHuaweiSingleClickAction(it) }
                            StylusDialogDivider()
                            StylusActionRow(
                                vm, R.string.stylus_huawei_long_press_action, vm.huaweiLongPressAction,
                            ) { vm.updateHuaweiLongPressAction(it) }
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
