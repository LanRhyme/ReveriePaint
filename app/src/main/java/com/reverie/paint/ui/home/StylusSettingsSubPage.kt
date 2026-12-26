/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.hardware.input.InputManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getOrCreateStylusDriver
import com.reverie.paint.core.getOrCreateTabletManager
import com.reverie.paint.core.stylus.StylusAudioType
import com.reverie.paint.core.stylus.StylusBrand
import com.reverie.paint.core.stylus.StylusDeviceDetected
import com.reverie.paint.core.stylusPredictionMasterEnabled
import com.reverie.paint.core.stylusTipOffsetForDisplay
import com.reverie.paint.core.updateBrushCursorMode
import com.reverie.paint.core.updateCursorOutlineReflectsActualSize
import com.reverie.paint.core.updateCursorStyleMode
import com.reverie.paint.core.updateCustomPressureCurve
import com.reverie.paint.core.updateEraserCursorMode
import com.reverie.paint.core.updatePenModeSingleFingerPan
import com.reverie.paint.core.updatePenOnlyMode
import com.reverie.paint.core.updatePressureCurvePreset
import com.reverie.paint.core.updatePressureSmoothing
import com.reverie.paint.core.updateSpeedPressureFingerOnly
import com.reverie.paint.core.updateSpeedPressureInfluence
import com.reverie.paint.core.updateSpeedSimulatedPressureEnabled
import com.reverie.paint.core.updateStylusAudioEnabled
import com.reverie.paint.core.updateStylusAudioType
import com.reverie.paint.core.updateStylusAudioVolume
import com.reverie.paint.core.updateStylusPredictionMaster
import com.reverie.paint.ui.home.stylus.CompactPressureCurveCard
import com.reverie.paint.ui.home.stylus.GenericStylusConfigDialog
import com.reverie.paint.ui.home.stylus.GraphicsTabletConfigDialog
import com.reverie.paint.ui.home.stylus.HonorStylusConfigDialog
import com.reverie.paint.ui.home.stylus.HuaweiStylusConfigDialog
import com.reverie.paint.ui.home.stylus.LenovoStylusConfigDialog
import com.reverie.paint.ui.home.stylus.OppoStylusConfigDialog
import com.reverie.paint.ui.home.stylus.PressureCurveDetailDialog
import com.reverie.paint.ui.home.stylus.PressureCurveHelpDialog
import com.reverie.paint.ui.home.stylus.SamsungStylusConfigDialog
import com.reverie.paint.ui.home.stylus.StylusTipCalibrationDialog
import com.reverie.paint.ui.home.stylus.VivoStylusConfigDialog
import com.reverie.paint.ui.home.stylus.VolumeKeysDialog
import com.reverie.paint.ui.home.stylus.XiaomiStylusConfigDialog
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoChevronIcon
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSettingDropdown
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingItem
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingSlider
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTextButton

@Composable
internal fun StylusSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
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

    PaintSettingsPage(
        title = R.string.settings_stylus,
        subtitle = R.string.stylus_settings_desc,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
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
        val pen = stringResource(R.string.settings_pen_mode)
        val pan = stringResource(R.string.settings_pen_mode_single_finger_pan_title)
        val prediction = stringResource(R.string.stylus_prediction_title)
        RevoSettingGroup {
            searchItem(pen) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(Icons.Rounded.Edit, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_pen_mode_desc),
                    checked = vm.penOnlyMode,
                    onCheckedChange = { vm.updatePenOnlyMode(it) },
                )
            }
            searchItem(pan) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(R.drawable.ic_hand, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.settings_pen_mode_single_finger_pan_desc),
                    checked = vm.penModeSingleFingerPanEnabled,
                    onCheckedChange = { vm.updatePenModeSingleFingerPan(it) },
                )
            }
            searchItem(prediction) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(Icons.Rounded.Speed, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_prediction_desc),
                    checked = vm.stylusPredictionMasterEnabled,
                    onCheckedChange = { vm.updateStylusPredictionMaster(it) },
                )
            }
        }

        // 2. 速度模拟压感
        SettingCategoryTitle(stringResource(R.string.setting_speed_simulated_pressure_title))
        SettingGroup {
            PaintSettingCard(
                R.string.setting_speed_simulated_pressure_title,
                first = true,
                last = !vm.speedSimulatedPressureEnabled,
            ) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(Icons.Rounded.Speed, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.setting_speed_simulated_pressure_desc),
                    checked = vm.speedSimulatedPressureEnabled,
                    onCheckedChange = { vm.updateSpeedSimulatedPressureEnabled(it) },
                )
            }
            PaintSettingDetails(vm.speedSimulatedPressureEnabled) {
                PaintSettingCard(R.string.setting_speed_pressure_influence_title) { title ->
                    RevoSettingSlider(
                        icon = { SettingIcon(Icons.Rounded.Speed, tint = LocalContentColor.current) },
                        title = title,
                        summary = stringResource(R.string.setting_speed_pressure_influence_desc),
                        valueText = stringResource(
                            R.string.theme_value_percent,
                            (vm.speedPressureInfluence * 100).roundToInt(),
                        ),
                        value = vm.speedPressureInfluence,
                        valueRange = 0.05f..1f,
                        onValueChange = vm::updateSpeedPressureInfluence,
                    )
                }
                PaintSettingCard(R.string.setting_speed_pressure_finger_only_title, last = true) { title ->
                    RevoSettingSwitch(
                        icon = { SettingIcon(R.drawable.ic_hand, tint = LocalContentColor.current) },
                        title = title,
                        summary = stringResource(R.string.setting_speed_pressure_finger_only_desc),
                        checked = vm.speedPressureFingerOnly,
                        onCheckedChange = { vm.updateSpeedPressureFingerOnly(it) },
                    )
                }
            }
        }

        // 2. 光标与准星指示
        SettingCategoryTitle(stringResource(R.string.stylus_category_cursor))
        val brush = stringResource(R.string.stylus_brush_cursor)
        val eraser = stringResource(R.string.stylus_eraser_cursor)
        val style = stringResource(R.string.stylus_cursor_style)
        val outline = stringResource(R.string.stylus_cursor_outline_actual_size)
        // 笔尖落点校准: 磁吸壳 / 磁化笔造成的固定偏差补偿 (非零时把当前修正量直接挂在徽章上)
        val tipOffsetNow = vm.stylusTipOffsetForDisplay(displayRotation)
        val calibrate = stringResource(R.string.stylus_tip_offset_row_title)
        RevoSettingGroup {
            searchItem(brush) { title ->
                RevoSettingDropdown(
                    icon = { SettingIcon(Icons.Rounded.Brush, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_brush_cursor_desc),
                    selectedIndex = vm.brushCursorMode,
                    placeholder = cursorModeOptions.first(),
                    options = cursorModeOptions,
                    onSelect = { vm.updateBrushCursorMode(it) },
                )
            }
            searchItem(eraser) { title ->
                RevoSettingDropdown(
                    icon = { SettingIcon(Icons.Rounded.AutoFixHigh, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_eraser_cursor_desc),
                    selectedIndex = vm.eraserCursorMode,
                    placeholder = cursorModeOptions.last(),
                    options = cursorModeOptions,
                    onSelect = { vm.updateEraserCursorMode(it) },
                )
            }
            searchItem(style) { title ->
                RevoSettingDropdown(
                    icon = { SettingIcon(Icons.Rounded.ControlCamera, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_cursor_style_desc),
                    selectedIndex = vm.cursorStyleMode,
                    placeholder = cursorStyleOptions.first(),
                    options = cursorStyleOptions,
                    onSelect = { vm.updateCursorStyleMode(it) },
                )
            }
            searchItem(outline) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(Icons.Rounded.RadioButtonUnchecked, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_cursor_outline_actual_size_desc),
                    checked = vm.cursorOutlineReflectsActualSize,
                    onCheckedChange = { vm.updateCursorOutlineReflectsActualSize(it) },
                )
            }
            searchItem(calibrate) { title ->
                RevoSettingNavigation(
                    icon = { SettingIcon(Icons.Rounded.Adjust, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_tip_offset_row_summary),
                    badge = if (tipOffsetNow.isZero) null else tipOffsetNow.formatPair(),
                    onClick = { showTipCalibrationDialog = true },
                )
            }
        }

        // 2. 真实书写音效
        val audioTypeOptions = listOf(
            stringResource(R.string.stylus_audio_type_pencil),
            stringResource(R.string.stylus_audio_type_ink),
            stringResource(R.string.stylus_audio_type_tick),
        )
        SettingCategoryTitle(stringResource(R.string.stylus_sound_title))
        SettingGroup {
            PaintSettingCard(R.string.stylus_sound_paper, first = true, last = !vm.stylusAudioEnabled) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(Icons.AutoMirrored.Rounded.VolumeUp, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.stylus_sound_paper_desc),
                    checked = vm.stylusAudioEnabled,
                    onCheckedChange = { vm.updateStylusAudioEnabled(it) },
                )
            }
            PaintSettingDetails(vm.stylusAudioEnabled) {
                PaintSettingCard(R.string.stylus_sound_type) { title ->
                    RevoSettingDropdown(
                        icon = { SettingIcon(Icons.Rounded.Edit, tint = LocalContentColor.current) },
                        title = title,
                        summary = stringResource(R.string.stylus_sound_type_desc),
                        selectedIndex = vm.stylusAudioType.ordinal,
                        placeholder = audioTypeOptions.first(),
                        options = audioTypeOptions,
                        onSelect = { vm.updateStylusAudioType(StylusAudioType.fromOrdinal(it)) },
                    )
                }
                PaintSettingCard(R.string.stylus_sound_volume, last = true) { title ->
                    RevoSettingSlider(
                        icon = { SettingIcon(Icons.AutoMirrored.Rounded.VolumeDown, tint = LocalContentColor.current) },
                        title = title,
                        summary = stringResource(R.string.stylus_sound_volume_desc),
                        valueText = stringResource(
                            R.string.theme_value_percent,
                            (vm.stylusAudioVolume * 100).roundToInt(),
                        ),
                        value = vm.stylusAudioVolume,
                        onValueChange = { vm.updateStylusAudioVolume(it) },
                    )
                }
            }
        }

        // 3. 全局压力曲线
        SettingCategoryTitle(stringResource(R.string.stylus_curve_title))
        val curve = stringResource(R.string.stylus_curve_mapping)
        val smoothing = stringResource(R.string.stylus_pressure_smoothing_title)
        RevoSettingGroup {
            searchItem(curve) { title ->
                RevoSettingItem(
                    title = title,
                    icon = { Icon(Icons.Rounded.Timeline, null) },
                    summary = stringResource(R.string.stylus_curve_mapping_desc),
                    below = {
                        CompactPressureCurveCard(
                            points = vm.pressureControlPoints,
                            presetIndex = vm.pressureCurvePreset,
                            onSelectPreset = vm::updatePressureCurvePreset,
                            onOpenEditDialog = { showPressureCurveDialog = true },
                            onOpenHelpDialog = { showHelpDialog = true },
                        )
                    },
                )
            }
            searchItem(smoothing) { title ->
                RevoSettingSlider(
                    title = title,
                    icon = { Icon(Icons.Rounded.Timeline, null) },
                    summary = stringResource(R.string.stylus_pressure_smoothing_desc),
                    valueText = stringResource(
                        R.string.theme_value_percent,
                        (vm.pressureSmoothing * 100).roundToInt(),
                    ),
                    value = vm.pressureSmoothing,
                    onValueChange = vm::updatePressureSmoothing,
                )
            }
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
        StylusBrand.LENOVO -> {
            LenovoStylusConfigDialog(vm = vm, onDismiss = { activeConfigBrand = null })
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
    val generic = stringResource(R.string.stylus_generic_title)
    val volume = stringResource(R.string.volume_keys)
    RevoSettingGroup {
        searchItem(generic) { title ->
            RevoSettingNavigation(
                icon = { SettingIcon(R.drawable.ic_pen_generic, tint = LocalContentColor.current) },
                selected = devices.any { it.brand == StylusBrand.GENERIC && it.isConnected },
                title = title,
                summary = stringResource(R.string.stylus_generic_features),
                onClick = { onDevice(StylusBrand.GENERIC) },
            )
        }
        searchItem(volume) { title ->
            RevoSettingNavigation(
                icon = { SettingIcon(R.drawable.ic_pen_volume, tint = LocalContentColor.current) },
                selected = volumeEnabled,
                title = title,
                summary = stringResource(R.string.volume_keys_desc),
                onClick = onVolume,
            )
        }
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
    RevoSettingGroup {
        visible.forEach { device ->
            searchItem(device.title) { title ->
                RevoSettingNavigation(
                    title = title,
                    icon = { Icon(painterResource(device.icon), null) },
                    summary = device.summary,
                    badge = when {
                        device.connected -> stringResource(R.string.stylus_connected)
                        device.enabled -> stringResource(R.string.stylus_device_enabled)
                        device.supported -> stringResource(R.string.stylus_model_supported)
                        else -> null
                    },
                    onClick = device.onClick,
                )
            }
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
        StylusBrand.LENOVO -> R.drawable.ic_pen_lenovo to R.string.stylus_lenovo_features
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
        RevoTextButton(onClick = { expanded = true }) {
            val label = if (hasVisibleDevices) R.string.stylus_other_devices else R.string.stylus_all_devices
            Text(stringResource(label), fontSize = 12.sp)
            RevoChevronIcon(expanded)
        }
        RevoDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            maxWidth = 340.dp,
        ) {
            for (device in devices) {
                RevoDropdownMenuItem(
                    text = device.title,
                    leadingIcon = { Icon(painterResource(device.icon), null) },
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
