/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.stylus.StylusHardwareInspector
import com.reverie.paint.core.stylus.StylusHardwareSnapshot
import com.reverie.paint.core.updateGenericDoubleTapAction
import com.reverie.paint.core.updateGenericHapticsEnabled
import com.reverie.paint.core.updateGenericLongPressAction
import com.reverie.paint.core.updateGenericPrimaryButtonAction
import com.reverie.paint.core.updateGenericSecondaryButtonAction
import com.reverie.paint.core.updateGenericSideButtonErase
import com.reverie.paint.core.updateGenericStylusEnabled
import com.reverie.paint.core.updateGenericTertiaryButtonAction
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme

@Composable
private fun genericActionLabel(
    options: List<Pair<String, Int>>,
    labels: List<String>,
    actionId: String,
    fallbackIdx: Int,
): String = options.indexOfFirst { it.first == actionId }
    .takeIf { it >= 0 }
    ?.let { labels[it] }
    ?: labels[fallbackIdx]

@Composable
private fun GenericTelemetryRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    val colors = Theme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = colors.subText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = if (highlight) colors.accent else colors.text,
            fontSize = 12.5.sp,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun formatDeclaredAxes(hw: StylusHardwareSnapshot): String {
    val parts = buildList {
        if (hw.hasPressure) add(stringResource(R.string.stylus_generic_hw_axis_pressure))
        if (hw.hasTilt) add(stringResource(R.string.stylus_generic_hw_axis_tilt))
        if (hw.hasOrientation) add(stringResource(R.string.stylus_generic_hw_axis_orientation))
        if (hw.hasBarrelRotation) add(stringResource(R.string.stylus_generic_hw_axis_rotation))
        if (hw.hasHoverDistance) add(stringResource(R.string.stylus_generic_hw_axis_distance))
    }
    return if (parts.isEmpty()) stringResource(R.string.stylus_generic_hw_battery_unknown) else parts.joinToString(" · ")
}

@Composable
internal fun GenericStylusConfigDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val context = LocalContext.current
    val hw = remember(vm.genericStylusEnabled) { StylusHardwareInspector.inspect(context) }
    val options = stylusActionOptions()
    val optionLabels = options.map { stringResource(it.second) }
    val noneIdx = options.lastIndex

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                StylusDialogHeader(
                    badgeText = "Android",
                    title = stringResource(R.string.stylus_generic_title),
                    onClose = onDismiss,
                )

                Spacer(Modifier.height(8.dp))

                // 通用协议按键映射主开关
                StylusDialogCard {
                    StylusDialogSwitchItem(
                        title = stringResource(R.string.stylus_generic_enable_protocol),
                        summary = stringResource(R.string.stylus_generic_enable_protocol_desc),
                        checked = vm.genericStylusEnabled,
                        onCheckedChange = { vm.updateGenericStylusEnabled(it) },
                    )
                }

                // 官方标准硬件能力与电池遥测 (Android 12/14+ InputDevice)
                StylusDialogSectionTitle(stringResource(R.string.stylus_generic_hw_status))
                StylusDialogCard {
                    if (!hw.connected) {
                        Text(
                            text = stringResource(R.string.stylus_generic_hw_not_connected),
                            color = colors.subText,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    } else {
                        GenericTelemetryRow(
                            label = stringResource(R.string.stylus_generic_hw_device),
                            value = hw.deviceName ?: "Stylus",
                            highlight = true,
                        )
                        StylusDialogDivider()
                        val batteryText = when (val pct = hw.batteryPercent) {
                            null -> stringResource(R.string.stylus_generic_hw_battery_unknown)
                            else -> if (hw.isCharging) {
                                stringResource(R.string.stylus_generic_hw_battery_charging, pct)
                            } else {
                                stringResource(R.string.stylus_generic_hw_battery_pct, pct)
                            }
                        }
                        GenericTelemetryRow(
                            label = stringResource(R.string.stylus_generic_hw_battery),
                            value = batteryText,
                            highlight = hw.batteryPercent != null,
                        )
                        StylusDialogDivider()
                        GenericTelemetryRow(
                            label = stringResource(R.string.stylus_generic_hw_axes),
                            value = formatDeclaredAxes(hw),
                        )
                    }
                }

                if (vm.genericStylusEnabled) {
                    // 侧键行为与反馈
                    StylusDialogSectionTitle(stringResource(R.string.stylus_generic_side_key))
                    StylusDialogCard {
                        StylusDialogSwitchItem(
                            title = stringResource(R.string.stylus_generic_hold_eraser),
                            summary = stringResource(R.string.stylus_generic_hold_eraser_desc),
                            checked = vm.genericSideButtonErase,
                            onCheckedChange = { vm.updateGenericSideButtonErase(it) },
                        )
                        StylusDialogDivider()
                        StylusDialogSwitchItem(
                            title = stringResource(R.string.stylus_generic_haptics),
                            summary = stringResource(R.string.stylus_generic_haptics_desc),
                            checked = vm.genericHapticsEnabled,
                            onCheckedChange = { vm.updateGenericHapticsEnabled(it) },
                        )
                    }

                    // 三侧键、尾键、双击与长按映射
                    StylusDialogSectionTitle(stringResource(R.string.stylus_generic_key_mapping))
                    StylusDialogCard {
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.stylus_generic_primary_action),
                            currentText = genericActionLabel(options, optionLabels, vm.genericPrimaryButtonAction, 0),
                            options = optionLabels,
                            onSelect = { idx -> vm.updateGenericPrimaryButtonAction(options[idx].first) },
                        )
                        StylusDialogDivider()
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.stylus_generic_secondary_action),
                            currentText = genericActionLabel(options, optionLabels, vm.genericSecondaryButtonAction, 2),
                            options = optionLabels,
                            onSelect = { idx -> vm.updateGenericSecondaryButtonAction(options[idx].first) },
                        )
                        StylusDialogDivider()
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.stylus_generic_tertiary_action),
                            currentText = genericActionLabel(options, optionLabels, vm.genericTertiaryButtonAction, 4),
                            options = optionLabels,
                            onSelect = { idx -> vm.updateGenericTertiaryButtonAction(options[idx].first) },
                        )
                        StylusDialogDivider()
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.stylus_generic_double_tap_action),
                            currentText = genericActionLabel(options, optionLabels, vm.genericDoubleTapAction, noneIdx),
                            options = optionLabels,
                            onSelect = { idx -> vm.updateGenericDoubleTapAction(options[idx].first) },
                        )
                        StylusDialogDivider()
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.stylus_generic_long_press_action),
                            currentText = genericActionLabel(options, optionLabels, vm.genericLongPressAction, noneIdx),
                            options = optionLabels,
                            onSelect = { idx -> vm.updateGenericLongPressAction(options[idx].first) },
                        )
                    }
                }

                // 物理橡皮尾说明卡片
                StylusDialogSectionTitle(stringResource(R.string.stylus_generic_physical_eraser))
                StylusDialogCard {
                    StylusDialogSwitchItem(
                        title = stringResource(R.string.stylus_generic_physical_eraser),
                        summary = stringResource(R.string.stylus_generic_physical_eraser_desc),
                        checked = true,
                        onCheckedChange = {},
                        enabled = false,
                    )
                }

                Spacer(Modifier.height(14.dp))

                // 提示卡片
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
                        text = stringResource(R.string.stylus_generic_hint),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }

                Spacer(Modifier.height(18.dp))

                StylusDialogDoneButton(onClick = onDismiss)
            }
        }
    }
}
