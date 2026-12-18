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
import com.reverie.paint.core.updateGenericHapticsEnabled
import com.reverie.paint.core.updateGenericStylusEnabled
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme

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
                    iconRes = R.drawable.ic_pen_generic,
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

                if (vm.genericStylusEnabled) {
                    Spacer(Modifier.height(14.dp))
                    PenButtonPanel(vm)
                    Spacer(Modifier.height(14.dp))
                    StylusDialogCard {
                        StylusDialogSwitchItem(
                            title = stringResource(R.string.stylus_generic_haptics),
                            summary = stringResource(R.string.stylus_generic_haptics_desc),
                            checked = vm.genericHapticsEnabled,
                            onCheckedChange = { vm.updateGenericHapticsEnabled(it) },
                        )
                    }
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
