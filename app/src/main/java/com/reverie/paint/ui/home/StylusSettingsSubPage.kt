/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.hardware.input.InputManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Adjust
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ControlCamera
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getOrCreateTabletManager
import com.reverie.paint.core.stylus.StylusBrand
import com.reverie.paint.core.stylus.StylusDeviceDetected
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.home.stylus.VolumeKeysDialog
import com.reverie.paint.ui.home.stylus.CompactPressureCurveCard
import com.reverie.paint.ui.home.stylus.GraphicsTabletConfigDialog
import com.reverie.paint.ui.home.stylus.HonorStylusConfigDialog
import com.reverie.paint.ui.home.stylus.HuaweiStylusConfigDialog
import com.reverie.paint.ui.home.stylus.OppoStylusConfigDialog
import com.reverie.paint.ui.home.stylus.PressureCurveDetailDialog
import com.reverie.paint.ui.home.stylus.PressureCurveHelpDialog
import com.reverie.paint.ui.home.stylus.SamsungStylusConfigDialog
import com.reverie.paint.ui.home.stylus.StylusTipCalibrationDialog
import com.reverie.paint.ui.home.stylus.VivoStylusConfigDialog
import com.reverie.paint.ui.home.stylus.XiaomiStylusConfigDialog
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.home.stylus.GenericStylusConfigDialog
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.core.updateBrushCursorMode
import com.reverie.paint.core.updateCursorOutlineReflectsActualSize
import com.reverie.paint.core.updateCursorStyleMode
import com.reverie.paint.core.updateEraserCursorMode
import com.reverie.paint.core.stylusTipOffsetForDisplay
import com.reverie.paint.core.getOrCreateStylusDriver
import com.reverie.paint.core.updateCustomPressureCurve
import com.reverie.paint.core.updatePenModeSingleFingerPan
import com.reverie.paint.core.updatePenOnlyMode
import com.reverie.paint.core.updatePressureCurvePreset
import com.reverie.paint.core.updatePressureSmoothing
import kotlin.math.roundToInt
import com.reverie.paint.core.updateStylusAudioEnabled
import com.reverie.paint.core.updateStylusAudioType
import com.reverie.paint.core.updateStylusAudioVolume
import com.reverie.paint.core.updateStylusPredictionMaster
import com.reverie.paint.core.stylusPredictionMasterEnabled
import com.reverie.paint.core.updateSpeedSimulatedPressureEnabled
import com.reverie.paint.core.updateSpeedPressureInfluence
import com.reverie.paint.core.updateSpeedPressureFingerOnly

@Composable
internal fun StylusSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    val colors = Theme.current
    val context = LocalContext.current

    var showHelpDialog by remember { mutableStateOf(false) }
    var showPressureCurveDialog by remember { mutableStateOf(false) }
    var showTipCalibrationDialog by remember { mutableStateOf(false) }
    var activeConfigBrand by remember { mutableStateOf<StylusBrand?>(null) }
    var showVolumeKeys by remember { mutableStateOf(false) }
    var showTabletConfigDialog by remember { mutableStateOf(false) }

    // 笔尖落点校准的读数与微调都按当前屏幕朝向展示 (存储仍是设备自然方向, 见 model/StylusTipOffset.kt)
    // 以 configuration 为 key: 旋转后徽章读数要按新朝向重算, 不能沿用旧朝向的换算结果
    val settingsHostView = LocalView.current
    val settingsConfiguration = LocalConfiguration.current
    val displayRotation = remember(settingsHostView, settingsConfiguration) {
        settingsHostView.display?.rotation ?: 0
    }

    val stylusDriver = remember { vm.getOrCreateStylusDriver(context) }
    val tabletManager = remember { vm.getOrCreateTabletManager(context) }
    val inputRevision = rememberInputDeviceRevision()
    val detectedDevices = remember(
        inputRevision,
        vm.genericStylusEnabled,
        vm.oppoPencilModelMode,
        vm.huaweiPencilModelMode,
        vm.honorPencilModelMode,
        vm.xiaomiPencilModelMode,
        vm.vivoPencilModelMode,
        settingsConfiguration,
    ) {
        stylusDriver.detectDevices(context)
    }
    val tabletSnapshot = remember(
        inputRevision,
        vm.tabletStatusRevision,
        vm.tabletUsbStreaming,
        vm.tabletAdapterEnabled,
        vm.tabletDriverMode,
    ) {
        tabletManager.refreshSnapshot()
    }

    val cursorModeOptions = listOf(
        stringResource(R.string.stylus_cursor_mode_none),
        stringResource(R.string.stylus_cursor_mode_drawing),
        stringResource(R.string.stylus_cursor_mode_hover),
        stringResource(R.string.stylus_cursor_mode_both),
    )
    val cursorStyleOptions = listOf(
        stringResource(R.string.stylus_cursor_shape_circle),
        stringResource(R.string.stylus_cursor_shape_crosshair),
        stringResource(R.string.stylus_cursor_shape_dot),
        stringResource(R.string.stylus_cursor_shape_none),
        stringResource(R.string.stylus_cursor_shape_system),
        stringResource(R.string.stylus_cursor_shape_circle_crosshair),
        stringResource(R.string.stylus_cursor_shape_brush_outline),
    )

    SettingsScrollContainer(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = LocalSettingsContentMaxWidth.current)
                .padding(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 12.dp else 20.dp),
        ) {
            SettingSubPageHeader(
                title = stringResource(R.string.settings_stylus),
                subtitle = stringResource(R.string.stylus_settings_desc),
                showBackButton = showBackButton,
                compact = compact,
                onBack = onBack,
            )

            StylusDeviceList(
                devices = detectedDevices,
                volumeEnabled = vm.physicalButtons.volume(true).enabled || vm.physicalButtons.volume(false).enabled,
                tabletConnected = tabletSnapshot.connected,
                tabletEnabled = vm.tabletAdapterEnabled,
                tabletSummary = if (tabletSnapshot.connected) {
                    stringResource(
                        R.string.tablet_row_connected,
                        tabletSnapshot.displayName ?: tabletSnapshot.vendorFamily.displayName,
                    )
                } else {
                    stringResource(R.string.tablet_row_summary)
                },
                onDevice = { activeConfigBrand = it },
                onTablet = { showTabletConfigDialog = true },
                onVolume = { showVolumeKeys = true },
            )

            // 1. 触控与笔画预测
            SettingCategoryTitle(stringResource(R.string.stylus_category_touch_prediction))
            SettingGroup {
                val isPredictionOn = vm.stylusPredictionMasterEnabled
                val touchTotal = 3
                SettingSwitchGroupItem(
                    icon = Icons.Rounded.Edit,
                    title = stringResource(R.string.settings_pen_mode),
                    summary = stringResource(R.string.stylus_pen_mode_desc),
                    checked = vm.penOnlyMode,
                    shape = settingGroupShape(0, touchTotal),
                    onCheckedChange = { vm.updatePenOnlyMode(it) },
                )
                SettingSwitchGroupItem(
                    icon = R.drawable.ic_hand,
                    title = stringResource(R.string.settings_pen_mode_single_finger_pan_title),
                    summary = stringResource(R.string.settings_pen_mode_single_finger_pan_desc),
                    checked = vm.penModeSingleFingerPanEnabled,
                    shape = settingGroupShape(1, touchTotal),
                    onCheckedChange = { vm.updatePenModeSingleFingerPan(it) },
                )
                SettingSwitchGroupItem(
                    icon = Icons.Rounded.Speed,
                    title = stringResource(R.string.stylus_prediction_title),
                    summary = stringResource(R.string.stylus_prediction_desc),
                    checked = isPredictionOn,
                    shape = settingGroupShape(2, touchTotal),
                    onCheckedChange = { vm.updateStylusPredictionMaster(it) },
                )
            }

            // 2. 速度模拟压感
            SettingCategoryTitle(stringResource(R.string.setting_speed_simulated_pressure_title))
            SettingGroup {
                val speedPressureTotal = if (vm.speedSimulatedPressureEnabled) 3 else 1
                SettingSwitchGroupItem(
                    icon = Icons.Rounded.Speed,
                    title = stringResource(R.string.setting_speed_simulated_pressure_title),
                    summary = stringResource(R.string.setting_speed_simulated_pressure_desc),
                    checked = vm.speedSimulatedPressureEnabled,
                    shape = settingGroupShape(0, speedPressureTotal),
                    onCheckedChange = { vm.updateSpeedSimulatedPressureEnabled(it) },
                )
                AnimatedVisibility(
                    visible = vm.speedSimulatedPressureEnabled,
                    enter = Motion.expandEnter(),
                    exit = Motion.collapseExit(),
                ) {
                    SettingGroup {
                        SettingSliderGroupItem(
                            icon = Icons.Rounded.Speed,
                            title = stringResource(R.string.setting_speed_pressure_influence_title),
                            summary = stringResource(R.string.setting_speed_pressure_influence_desc),
                            valueText = "${(vm.speedPressureInfluence * 100).toInt()}%",
                            sliderFraction = (vm.speedPressureInfluence - 0.05f) / (1.0f - 0.05f),
                            shape = settingGroupShape(1, 3),
                            onValueChange = { fraction ->
                                val value = 0.05f + fraction * (1.0f - 0.05f)
                                vm.updateSpeedPressureInfluence(value)
                            },
                        )
                        SettingSwitchGroupItem(
                            icon = R.drawable.ic_hand,
                            title = stringResource(R.string.setting_speed_pressure_finger_only_title),
                            summary = stringResource(R.string.setting_speed_pressure_finger_only_desc),
                            checked = vm.speedPressureFingerOnly,
                            shape = settingGroupShape(2, 3),
                            onCheckedChange = { vm.updateSpeedPressureFingerOnly(it) },
                        )
                    }
                }
            }

            // 2. 光标与准星指示
            SettingCategoryTitle(stringResource(R.string.stylus_category_cursor))
            SettingGroup {
                val cursorTotal = 5
                SettingDropdownGroupItem(
                    icon = Icons.Rounded.Brush,
                    title = stringResource(R.string.stylus_brush_cursor),
                    summary = stringResource(R.string.stylus_brush_cursor_desc),
                    currentText = cursorModeOptions.getOrElse(vm.brushCursorMode) { cursorModeOptions[0] },
                    options = cursorModeOptions,
                    shape = settingGroupShape(0, cursorTotal),
                    onSelect = { vm.updateBrushCursorMode(it) },
                )
                SettingDropdownGroupItem(
                    icon = Icons.Rounded.AutoFixHigh,
                    title = stringResource(R.string.stylus_eraser_cursor),
                    summary = stringResource(R.string.stylus_eraser_cursor_desc),
                    currentText = cursorModeOptions.getOrElse(vm.eraserCursorMode) { cursorModeOptions.last() },
                    options = cursorModeOptions,
                    shape = settingGroupShape(1, cursorTotal),
                    onSelect = { vm.updateEraserCursorMode(it) },
                )
                SettingDropdownGroupItem(
                    icon = Icons.Rounded.ControlCamera,
                    title = stringResource(R.string.stylus_cursor_style),
                    summary = stringResource(R.string.stylus_cursor_style_desc),
                    currentText = cursorStyleOptions.getOrElse(vm.cursorStyleMode) { cursorStyleOptions[0] },
                    options = cursorStyleOptions,
                    shape = settingGroupShape(2, cursorTotal),
                    onSelect = { vm.updateCursorStyleMode(it) },
                )
                SettingSwitchGroupItem(
                    icon = Icons.Rounded.RadioButtonUnchecked,
                    title = stringResource(R.string.stylus_cursor_outline_actual_size),
                    summary = stringResource(R.string.stylus_cursor_outline_actual_size_desc),
                    checked = vm.cursorOutlineReflectsActualSize,
                    shape = settingGroupShape(3, cursorTotal),
                    onCheckedChange = { vm.updateCursorOutlineReflectsActualSize(it) },
                )
                // 笔尖落点校准: 磁吸壳 / 磁化笔造成的固定偏差补偿 (非零时把当前修正量直接挂在徽章上)
                val tipOffsetNow = vm.stylusTipOffsetForDisplay(displayRotation)
                SettingNavGroupItem(
                    icon = Icons.Rounded.Adjust,
                    title = stringResource(R.string.stylus_tip_offset_row_title),
                    summary = stringResource(R.string.stylus_tip_offset_row_summary),
                    badge = if (tipOffsetNow.isZero) null else tipOffsetNow.formatPair(),
                    shape = settingGroupShape(4, cursorTotal),
                    onClick = { showTipCalibrationDialog = true },
                )
            }

            // 2. 真实书写音效
            val audioTypeOptions = listOf(
                stringResource(R.string.stylus_audio_type_pencil),
                stringResource(R.string.stylus_audio_type_ink),
                stringResource(R.string.stylus_audio_type_tick),
            )
            SettingCategoryTitle(stringResource(R.string.stylus_sound_title))
            SettingGroup {
                val audioTotal = if (vm.stylusAudioEnabled) 3 else 1
                SettingSwitchGroupItem(
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    title = stringResource(R.string.stylus_sound_paper),
                    summary = stringResource(R.string.stylus_sound_paper_desc),
                    checked = vm.stylusAudioEnabled,
                    shape = settingGroupShape(0, audioTotal),
                    onCheckedChange = { vm.updateStylusAudioEnabled(it) },
                )
                AnimatedVisibility(
                    visible = vm.stylusAudioEnabled,
                    enter = Motion.expandEnter(),
                    exit = Motion.collapseExit(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SettingDropdownGroupItem(
                            icon = Icons.Rounded.Edit,
                            title = stringResource(R.string.stylus_sound_type),
                            summary = stringResource(R.string.stylus_sound_type_desc),
                            currentText = audioTypeOptions.getOrElse(vm.stylusAudioType.ordinal) { audioTypeOptions[0] },
                            options = audioTypeOptions,
                            shape = settingGroupShape(1, 3),
                            onSelect = { vm.updateStylusAudioType(com.reverie.paint.core.stylus.StylusAudioType.fromOrdinal(it)) },
                        )
                        SettingSliderGroupItem(
                            icon = Icons.AutoMirrored.Rounded.VolumeDown,
                            title = stringResource(R.string.stylus_sound_volume),
                            summary = stringResource(R.string.stylus_sound_volume_desc),
                            valueText = "${(vm.stylusAudioVolume * 100).toInt()}%",
                            sliderFraction = vm.stylusAudioVolume,
                            shape = settingGroupShape(2, 3),
                            onValueChange = { vm.updateStylusAudioVolume(it) },
                        )
                    }
                }
            }

            // 3. 全局压力曲线
            SettingCategoryTitle(stringResource(R.string.stylus_curve_title))
            SettingGroup {
                SettingCardBox(shape = settingGroupShape(0, 2)) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SettingIcon(icon = Icons.Rounded.Timeline, tint = colors.icon)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.stylus_curve_mapping),
                                    color = colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.stylus_curve_mapping_desc),
                                    color = colors.subText,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        // 紧凑只读曲线卡片 (零垂直滚动冲突，点击唤起微调弹窗)
                        CompactPressureCurveCard(
                            points = vm.pressureControlPoints,
                            presetIndex = vm.pressureCurvePreset,
                            onSelectPreset = { vm.updatePressureCurvePreset(it) },
                            onOpenEditDialog = { showPressureCurveDialog = true },
                            onOpenHelpDialog = { showHelpDialog = true },
                        )
                    }
                }
                SettingSliderGroupItem(
                    icon = Icons.Rounded.Timeline,
                    title = stringResource(R.string.stylus_pressure_smoothing_title),
                    summary = stringResource(R.string.stylus_pressure_smoothing_desc),
                    valueText = "${(vm.pressureSmoothing * 100).roundToInt()}%",
                    sliderFraction = vm.pressureSmoothing,
                    shape = settingGroupShape(1, 2),
                    onValueChange = { vm.updatePressureSmoothing(it) },
                )
            }

            Spacer(Modifier.height(80.dp))
        }
    }

    if (showVolumeKeys) VolumeKeysDialog(vm) { showVolumeKeys = false }

    if (showHelpDialog) {
        PressureCurveHelpDialog(onDismiss = { showHelpDialog = false })
    }

    if (showPressureCurveDialog) {
        PressureCurveDetailDialog(
            points = vm.pressureControlPoints,
            presetIndex = vm.pressureCurvePreset,
            onPointsChanged = { newPoints ->
                vm.updateCustomPressureCurve(newPoints)
            },
            onSelectPreset = { vm.updatePressureCurvePreset(it) },
            onDismiss = { showPressureCurveDialog = false },
        )
    }

    if (showTipCalibrationDialog) {
        StylusTipCalibrationDialog(
            vm = vm,
            onDismiss = { showTipCalibrationDialog = false },
        )
    }

    when (activeConfigBrand) {
        StylusBrand.OPPO_ONEPLUS -> {
            OppoStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        StylusBrand.HUAWEI_MPENCIL -> {
            HuaweiStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        StylusBrand.HONOR_MAGIC_PENCIL -> {
            HonorStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        StylusBrand.SAMSUNG_SPEN -> {
            SamsungStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        StylusBrand.XIAOMI_STYLUS -> {
            XiaomiStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        StylusBrand.VIVO_PENCIL -> {
            VivoStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        StylusBrand.GENERIC -> {
            GenericStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
        }
        else -> {}
    }

    if (showTabletConfigDialog) {
        GraphicsTabletConfigDialog(
            vm = vm,
            onDismiss = { showTabletConfigDialog = false },
        )
    }
}

@Composable
internal fun StylusDeviceList(
    devices: List<StylusDeviceDetected>,
    volumeEnabled: Boolean,
    tabletConnected: Boolean,
    tabletEnabled: Boolean,
    tabletSummary: String,
    onDevice: (StylusBrand) -> Unit,
    onTablet: () -> Unit,
    onVolume: () -> Unit,
) {
    SettingCategoryTitle(stringResource(R.string.physical_keys))
    SettingGroup {
        SettingNavGroupItem(
            icon = R.drawable.ic_pen_generic,
            selected = devices.any { it.brand == StylusBrand.GENERIC && it.isConnected },
            title = stringResource(R.string.stylus_generic_title),
            summary = stringResource(R.string.stylus_generic_features),
            shape = settingGroupShape(0, 2),
            onClick = { onDevice(StylusBrand.GENERIC) },
        )
        SettingNavGroupItem(
            icon = R.drawable.ic_pen_volume,
            selected = volumeEnabled,
            title = stringResource(R.string.volume_keys),
            summary = stringResource(R.string.volume_keys_desc),
            shape = settingGroupShape(1, 2),
            onClick = onVolume,
        )
    }
    val tablet = DeviceEntry(
        title = stringResource(R.string.tablet_row_title),
        icon = R.drawable.ic_pen_tablet,
        summary = tabletSummary,
        connected = tabletConnected,
        enabled = tabletEnabled,
        onClick = onTablet,
    )
    val entries = buildList {
        if (tabletConnected) add(tablet)
        for (device in devices) {
            if (device.brand != StylusBrand.GENERIC) add(penEntry(device, onDevice))
        }
        if (!tabletConnected) add(tablet)
    }
    val (visible, others) = entries.partition { it.connected || it.supported || it.enabled }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            SettingCategoryTitle(stringResource(R.string.stylus_brand_devices))
        }
        if (others.isNotEmpty()) {
            OtherDevicesMenu(others, hasVisibleDevices = visible.isNotEmpty())
        }
    }
    SettingGroup {
        visible.forEachIndexed { index, item ->
            SettingStylusDeviceRow(
                title = item.title,
                iconRes = item.icon,
                summary = item.summary,
                isCurrentDevice = item.supported,
                isConnected = item.connected,
                isEnabled = item.enabled,
                shape = settingGroupShape(index, visible.size),
                onClick = item.onClick,
            )
        }
    }
}

private data class DeviceEntry(
    val title: String,
    val icon: Int,
    val summary: String,
    val connected: Boolean,
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun penEntry(device: StylusDeviceDetected, onDevice: (StylusBrand) -> Unit): DeviceEntry {
    val (icon, features) = when (device.brand) {
        StylusBrand.OPPO_ONEPLUS -> R.drawable.ic_pen_oppo to R.string.stylus_oppo_features
        StylusBrand.HUAWEI_MPENCIL -> R.drawable.ic_pen_huawei to R.string.stylus_huawei_features
        StylusBrand.HONOR_MAGIC_PENCIL -> R.drawable.ic_pen_honor to R.string.stylus_honor_features
        StylusBrand.SAMSUNG_SPEN -> R.drawable.ic_pen_samsung to R.string.stylus_samsung_features
        StylusBrand.XIAOMI_STYLUS -> R.drawable.ic_pen_xiaomi to R.string.stylus_xiaomi_features
        StylusBrand.VIVO_PENCIL -> R.drawable.ic_pen_vivo to R.string.stylus_vivo_features
        StylusBrand.GENERIC -> R.drawable.ic_pen_generic to R.string.stylus_generic_features
    }
    return DeviceEntry(
        title = device.deviceName,
        icon = icon,
        summary = stringResource(features),
        connected = device.isConnected,
        supported = device.isCurrentDeviceSupported,
        onClick = { onDevice(device.brand) },
    )
}

@Composable
private fun OtherDevicesMenu(devices: List<DeviceEntry>, hasVisibleDevices: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 10.dp, bottom = 4.dp)) {
        ReTextButton(
            text = stringResource(if (hasVisibleDevices) R.string.stylus_other_devices else R.string.stylus_all_devices),
            icon = R.drawable.ic_chevron_down,
            onClick = { expanded = true },
            fontSize = 12.sp,
        )
        ReDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            maxWidth = 340.dp,
        ) {
            for (device in devices) {
                ReDropdownMenuItem(
                    text = device.title,
                    icon = device.icon,
                    onClick = {
                        expanded = false
                        device.onClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun rememberInputDeviceRevision(): Int {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val manager = context.getSystemService(InputManager::class.java)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) { revision++ }
            override fun onInputDeviceRemoved(deviceId: Int) { revision++ }
            override fun onInputDeviceChanged(deviceId: Int) { revision++ }
        }
        manager?.registerInputDeviceListener(listener, null)
        onDispose { manager?.unregisterInputDeviceListener(listener) }
    }
    return revision
}
