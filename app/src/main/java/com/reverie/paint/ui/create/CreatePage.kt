/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.create

import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.LargeBitmapTilingPolicy
import com.reverie.paint.ui.components.ReConfirmDialog
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTextInput
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.optimalTextColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.ui.res.pluralStringResource


@Composable
fun CreatePage(vm: PaintViewModel) {
    val colors = Theme.current
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    // Wide landscape check: only large screens in landscape use 2-column split view
    val isWideLandscape = configuration.screenWidthDp >= 720 &&
            configuration.screenHeightDp >= 500 &&
            configuration.screenWidthDp > configuration.screenHeightDp

    // 导入图片的整条链路 (openInputStream -> ContentProvider binder -> 解码 -> 写临时 PNG)
    // 全是阻塞 IO, 绝不能在主线程跑: 线上 ANR (Hanvon Ugee DP1311 / Android 16) 的栈就是
    // CreatePage -> decodeUriSafely -> openAssetFileDescriptor -> BinderProxy.transact 卡住 5s+。
    // 这里挪到 Dispatchers.IO, 回到主线程才碰 Compose 状态。
    val importScope = rememberCoroutineScope()
    // 解码期间忽略新的选择, 避免慢速 provider 上连点导入两次
    var importingImage by remember { mutableStateOf(false) }
    var pigmentMixing by rememberSaveable { mutableStateOf(false) }
    val imagePickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri: android.net.Uri? ->
        if (uri != null && !importingImage) {
            importingImage = true
            importScope.launch {
                val imported = try {
                    withContext(Dispatchers.IO) {
                        val bmp = ImageImportHelper.decodeUriSafely(context, uri) ?: return@withContext null
                        val name = ImageImportHelper.getFileName(context, uri)
                            ?: context.getString(R.string.canvas_action_import_image)
                        bmp to name
                    }
                } finally {
                    importingImage = false
                }
                if (imported != null) {
                    vm.startPainting(
                        w = imported.first.width,
                        h = imported.first.height,
                        name = imported.second,
                        initialBitmap = imported.first,
                        initialPigmentMixing = pigmentMixing,
                    )
                    if (vm.collab.pendingCreateMode) {
                        vm.hostRoomOnCreatedCanvas(imported.first.width, imported.first.height)
                    }
                } else {
                    android.widget.Toast.makeText(context, context.getString(R.string.create_toast_image_failed), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Dynamic Device Screen Resolution
    val (deviceW, deviceH) = remember { getDeviceScreenResolution(context) }

    // Canvas States - default to device screen resolution
    var selectedUnit by remember { mutableStateOf(CanvasUnit.PX) }
    var customW by remember { mutableStateOf(deviceW.toString()) }
    var customH by remember { mutableStateOf(deviceH.toString()) }
    var customPpi by remember { mutableStateOf("300") }
    // 动画画布: 勾选后新建的文档自带时间轴 (后端走 startPainting(animation = true))
    var animationCanvas by remember { mutableStateOf(false) }

    val ppiVal = customPpi.toIntOrNull()?.coerceIn(MIN_CANVAS_DPI, MAX_CANVAS_DPI) ?: 300

    val widthVal = remember(customW, selectedUnit, ppiVal) {
        if (selectedUnit == CanvasUnit.PX) {
            customW.toIntOrNull()?.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE) ?: deviceW
        } else {
            val num = customW.toDoubleOrNull() ?: 0.0
            unitToPx(num, selectedUnit, ppiVal).coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE)
        }
    }
    val heightVal = remember(customH, selectedUnit, ppiVal) {
        if (selectedUnit == CanvasUnit.PX) {
            customH.toIntOrNull()?.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE) ?: deviceH
        } else {
            val num = customH.toDoubleOrNull() ?: 0.0
            unitToPx(num, selectedUnit, ppiVal).coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE)
        }
    }

    val convertedHint = remember(selectedUnit, widthVal, heightVal, ppiVal) {
        if (selectedUnit == CanvasUnit.PX) {
            val mmW = pxToUnit(widthVal.toDouble(), CanvasUnit.MM, ppiVal)
            val mmH = pxToUnit(heightVal.toDouble(), CanvasUnit.MM, ppiVal)
            context.getString(R.string.create_print_size_format, "${formatUnitValue(mmW, CanvasUnit.MM)} × ${formatUnitValue(mmH, CanvasUnit.MM)} mm")
        } else {
            context.getString(R.string.create_pixel_size_format, widthVal, heightVal)
        }
    }

    val applyPreset: (CanvasPresetItem) -> Unit = { item ->
        customPpi = item.defaultPpi.toString()
        if (selectedUnit == CanvasUnit.PX) {
            customW = item.width.toString()
            customH = item.height.toString()
        } else {
            val wInUnit = pxToUnit(item.width.toDouble(), selectedUnit, item.defaultPpi)
            val hInUnit = pxToUnit(item.height.toDouble(), selectedUnit, item.defaultPpi)
            customW = formatUnitValue(wInUnit, selectedUnit)
            customH = formatUnitValue(hInUnit, selectedUnit)
        }
    }

    val onUnitChange: (CanvasUnit) -> Unit = { newUnit ->
        if (newUnit != selectedUnit) {
            val curWInPx = widthVal.toDouble()
            val curHInPx = heightVal.toDouble()
            val newW = pxToUnit(curWInPx, newUnit, ppiVal)
            val newH = pxToUnit(curHInPx, newUnit, ppiVal)
            selectedUnit = newUnit
            customW = formatUnitValue(newW, newUnit)
            customH = formatUnitValue(newH, newUnit)
        }
    }

    // Tab state:
    // Mode Switcher: (0 = 尺寸预设, 1 = 模板工程)
    // In Wide Landscape: presetTab (0 = 系统预设, 1 = 我的预设)
    // In Portrait / Phone: portraitTab (0 = 常用预设, 1 = 自定义尺寸)
    var createMode by remember {
        mutableIntStateOf(vm.createInitialMode.coerceIn(0, 1)).also {
            vm.createInitialMode = 0
        }
    }
    var presetTab by remember { mutableIntStateOf(0) }
    var portraitTab by remember { mutableIntStateOf(0) }

    // Custom Presets List loaded from SharedPreferences
    val customPresets = remember {
        mutableStateListOf<CanvasPresetItem>().apply {
            addAll(CustomPresetManager.loadPresets(context))
        }
    }

    // System Presets
    val systemPresets = remember(deviceW, deviceH) {
        getSystemPresets(context)
    }

    // Real RAM Layer Calculation
    val maxLayers = remember(widthVal, heightVal) {
        calculateRealMaxLayers(context, widthVal, heightVal)
    }

    // Large canvas performance warning calculation
    val isLargeCanvas = remember(widthVal, heightVal) {
        LargeBitmapTilingPolicy.isLargeCanvas(widthVal, heightVal)
    }
    val singleLayerMb = remember(widthVal, heightVal) {
        LargeBitmapTilingPolicy.singleLayerMegabytes(widthVal, heightVal)
    }

    val createPrefs = remember {
        context.getSharedPreferences("reverie_create_prefs", Context.MODE_PRIVATE)
    }
    var ignoreLargeCanvasWarning by remember {
        mutableStateOf(createPrefs.getBoolean("ignore_large_canvas_warning", false))
    }
    var showLargeCanvasConfirmDialog by remember { mutableStateOf(false) }
    var dontRemindAgainChecked by remember { mutableStateOf(false) }

    // Save Preset Dialog State
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    // Delete Preset Confirm Dialog State
    var presetToDelete by remember { mutableStateOf<CanvasPresetItem?>(null) }

    var showCollabConfigDialog by remember { mutableStateOf(false) }

    BackHandler {
        if (!isWideLandscape && portraitTab != 0) {
            portraitTab = 0
        } else {
            vm.collab.pendingCreateMode = false
            vm.goHome()
        }
    }

    if (showCollabConfigDialog) {
        com.reverie.paint.ui.painting.collab.CollabCreateConfigDialog(
            vm = vm,
            onDismiss = { showCollabConfigDialog = false },
        )
    }

    // Save Preset Dialog
    if (showSavePresetDialog) {
        ReDialogSurface(
            onDismissRequest = { showSavePresetDialog = false },
            shape = RoundedCornerShape(Theme.corners.dialog),
            modifier = Modifier.widthIn(max = 380.dp),
        ) {
            Text(
                text = stringResource(R.string.create_preset_save_title),
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.create_preset_name_hint),
                color = colors.subText,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            ReTextInput(
                value = newPresetName,
                onValueChange = { newPresetName = it },
                placeholder = "${widthVal}×${heightVal}",
            )
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = { showSavePresetDialog = false },
                    textColor = colors.subText,
                )
                Spacer(Modifier.width(8.dp))
                ReTextButton(
                    text = stringResource(R.string.common_save),
                    onClick = {
                        val pName = newPresetName.ifBlank { context.getString(R.string.create_preset_default_title_format, widthVal, heightVal) }
                        val newItem = CanvasPresetItem(
                            name = pName,
                            width = widthVal,
                            height = heightVal,
                            defaultPpi = ppiVal,
                            description = context.getString(R.string.create_custom_preset_desc_format, pName),
                            isCustom = true
                        )
                        customPresets.add(0, newItem)
                        CustomPresetManager.savePresets(context, customPresets)
                        showSavePresetDialog = false
                        presetTab = 1
                    },
                    primary = true,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    // Delete Preset Dialog
    if (presetToDelete != null) {
        val target = presetToDelete!!
        ReConfirmDialog(
            title = stringResource(R.string.create_preset_delete_title),
            message = context.getString(R.string.create_preset_delete_confirm, target.name),
            confirmText = stringResource(R.string.common_delete),
            cancelText = stringResource(R.string.common_cancel),
            isDestructive = true,
            onDismiss = { presetToDelete = null },
            onConfirm = {
                customPresets.removeAll { it.id == target.id }
                CustomPresetManager.savePresets(context, customPresets)
                presetToDelete = null
            },
        )
    }

    val executeStartPainting = {
        val finalW = widthVal.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE)
        val finalH = heightVal.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE)
        val perform = {
            vm.startPainting(
                w = finalW,
                h = finalH,
                dpi = ppiVal,
                animation = animationCanvas,
                animationFps = DEFAULT_ANIMATION_FPS,
                initialPigmentMixing = pigmentMixing,
            )
            if (vm.collab.pendingCreateMode) {
                vm.hostRoomOnCreatedCanvas(finalW, finalH)
            }
        }
        val host = vm.waveTransitionHost
        val handled = host?.tryCreateCanvas(focusPx = null, performCreate = perform) == true
        if (!handled) {
            perform()
        }
    }

    val onStartPainting = {
        if (isLargeCanvas && !ignoreLargeCanvasWarning) {
            dontRemindAgainChecked = false
            showLargeCanvasConfirmDialog = true
        } else {
            executeStartPainting()
        }
    }

    // Large Canvas Confirmation Dialog
    if (showLargeCanvasConfirmDialog) {
        ReDialogSurface(
            onDismissRequest = { showLargeCanvasConfirmDialog = false },
            shape = RoundedCornerShape(Theme.corners.dialog),
            modifier = Modifier.widthIn(max = 400.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.warning.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_alert_triangle),
                        contentDescription = null,
                        tint = colors.warning,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.create_large_canvas_dialog_title),
                    color = colors.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.create_large_canvas_dialog_desc, widthVal, heightVal, singleLayerMb),
                color = colors.subText,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .clickable { dontRemindAgainChecked = !dontRemindAgainChecked }
                    .padding(vertical = 4.dp),
            ) {
                Checkbox(
                    checked = dontRemindAgainChecked,
                    onCheckedChange = { dontRemindAgainChecked = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accent,
                        uncheckedColor = colors.subText,
                        checkmarkColor = colors.onAccent,
                    ),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.create_large_canvas_dialog_dont_remind),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReTextButton(
                    text = stringResource(R.string.create_large_canvas_dialog_adjust),
                    onClick = { showLargeCanvasConfirmDialog = false },
                    textColor = colors.subText,
                )
                Spacer(Modifier.width(8.dp))
                ReTextButton(
                    text = stringResource(R.string.create_large_canvas_dialog_continue),
                    onClick = {
                        if (dontRemindAgainChecked) {
                            ignoreLargeCanvasWarning = true
                            createPrefs.edit().putBoolean("ignore_large_canvas_warning", true).apply()
                        }
                        showLargeCanvasConfirmDialog = false
                        executeStartPainting()
                    },
                    primary = true,
                    containerColor = colors.warning,
                    contentColor = colors.warning.optimalTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    val onSwapDimensions = {
        val tmp = customW
        customW = customH
        customH = tmp
    }

    val onOrientationChange: (Boolean) -> Unit = { toLandscape ->
        val curLandscape = widthVal >= heightVal
        if (toLandscape != curLandscape) {
            onSwapDimensions()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
    ) {
        // Minimalist Top Bar (Borderless)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.panelHi)
                    .clickable {
                        if (!isWideLandscape && portraitTab != 0) {
                            portraitTab = 0
                        } else {
                            vm.collab.pendingCreateMode = false
                            vm.goHome()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_arrow_left),
                    contentDescription = stringResource(R.string.common_back),
                    tint = colors.text,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.width(16.dp))

            Text(
                text = stringResource(R.string.create_title),
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )

            val currentFolder = vm.currentFolder
            if (currentFolder != null && currentFolder.isFolder) {
                Spacer(Modifier.width(12.dp))
                val folderChipShape = Theme.cornerShape(14.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(folderChipShape)
                        .background(colors.panelHi)
                        .border(1.dp, colors.hairline, folderChipShape)
                        .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder_symlink),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.create_target_folder_chip, currentFolder.name),
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable { vm.currentFolder = null },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = stringResource(R.string.create_target_folder_detach),
                            tint = colors.subText,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }

            if (isWideLandscape) {
                Spacer(Modifier.width(18.dp))

                // 顶层模式切换: [尺寸预设, 模板工程] (宽屏模式下内嵌在顶栏)
                SegmentedTabSwitcher(
                    tabs = listOf(stringResource(R.string.create_mode_preset_size), stringResource(R.string.create_mode_templates)),
                    selectedIndex = createMode,
                    onTabSelected = { createMode = it },
                    modifier = Modifier.width(220.dp),
                )
            }

            Spacer(Modifier.weight(1f))

            val collabOn = vm.collab.pendingCreateMode
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(Theme.cornerShape(19.dp))
                    .background(if (collabOn) colors.accent else colors.panelHi)
                    .clickable { vm.collab.pendingCreateMode = !collabOn }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_cloud),
                        contentDescription = stringResource(R.string.collab_title),
                        tint = if (collabOn) colors.onAccent else colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.collab_title),
                        color = if (collabOn) colors.onAccent else colors.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                    com.reverie.paint.ui.painting.collab.CollabBetaBadge(onAccent = collabOn)
                }
            }

            Spacer(Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(Theme.cornerShape(19.dp))
                    .background(colors.panelHi)
                    .clickable { imagePickerLauncher.launch("image/*") }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        painterResource(R.drawable.ic_image),
                        contentDescription = stringResource(R.string.create_from_image),
                        tint = colors.accent,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = stringResource(R.string.create_from_image),
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = vm.collab.pendingCreateMode,
            enter = Motion.expandEnter(),
            exit = Motion.collapseExit(),
        ) {
            val collabBannerShape = Theme.cornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 10.dp)
                    .clip(collabBannerShape)
                    .background(colors.panelHi)
                    .border(1.dp, colors.accent.copy(alpha = 0.45f), collabBannerShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_cloud),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.collab_create_toggle_title),
                            color = colors.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val publicSummary = if (vm.collab.pendingCreateIsPublic && vm.collab.pendingCreateTitle.isNotBlank()) {
                            stringResource(R.string.collab_create_public_summary, vm.collab.pendingCreateTitle)
                        } else {
                            stringResource(R.string.collab_create_toggle_desc)
                        }
                        Text(
                            text = publicSummary,
                            color = colors.subText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ReTextButton(
                    text = stringResource(R.string.collab_room_settings_btn),
                    onClick = { showCollabConfigDialog = true },
                    fontSize = 12.sp,
                )
            }
        }

        if (!isWideLandscape) {
            // 手机/竖屏模式下：顶层模式切换独占一行整行自适应排布，完整保留所有选项文案与交互
            SegmentedTabSwitcher(
                tabs = listOf(stringResource(R.string.create_mode_preset_size), stringResource(R.string.create_mode_templates)),
                selectedIndex = createMode,
                onTabSelected = { createMode = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
            )
        }

        if (createMode == 1) {
            TemplateStudioSection(
                vm = vm,
                isWide = isWideLandscape,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        } else if (isWideLandscape) {
            // Tablet Wide Landscape 2-Column Split View
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // Left Column: Presets List
                Column(
                    modifier = Modifier
                        .weight(1.15f)
                        .fillMaxHeight()
                ) {
                    SegmentedTabSwitcher(
                        tabs = listOf(stringResource(R.string.create_tab_system_presets), stringResource(R.string.create_tab_my_presets)),
                        selectedIndex = presetTab.coerceIn(0, 1),
                        onTabSelected = { presetTab = it },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(14.dp))

                    if (presetTab == 0) {
                        // System Presets
                        val systemListState = rememberLazyListState()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            LazyColumn(
                                state = systemListState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(
                                    bottom = 20.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                                )
                            ) {
                                items(systemPresets, key = { it.id }) { item ->
                                    val isSelected = (widthVal == item.width && heightVal == item.height)
                                    val itemLayers = remember(item.width, item.height) {
                                        calculateRealMaxLayers(context, item.width, item.height)
                                    }
                                    CanvasPresetCard(
                                        item = item,
                                        isSelected = isSelected,
                                        maxLayers = itemLayers,
                                        onClick = { applyPreset(item) }
                                    )
                                }
                            }
                            ReTopRightScrollIndicator(listState = systemListState)
                        }
                    } else {
                        // Saved Presets
                        if (customPresets.isEmpty()) {
                            SavedPresetsEmptyState(modifier = Modifier.weight(1f))
                        } else {
                            val customListState = rememberLazyListState()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                LazyColumn(
                                    state = customListState,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(
                                        bottom = 20.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                                    )
                                ) {
                                    items(customPresets, key = { it.id }) { item ->
                                        val isSelected = (widthVal == item.width && heightVal == item.height)
                                        val itemLayers = remember(item.width, item.height) {
                                            calculateRealMaxLayers(context, item.width, item.height)
                                        }
                                        CanvasPresetCard(
                                            item = item,
                                            isSelected = isSelected,
                                            maxLayers = itemLayers,
                                            onClick = { applyPreset(item) },
                                            onDelete = {
                                                presetToDelete = item
                                            }
                                        )
                                    }
                                }
                                ReTopRightScrollIndicator(listState = customListState)
                            }
                        }
                    }
                }

                // Right Column: Canvas Inspector
                Column(
                    modifier = Modifier
                        .weight(1.0f)
                        .fillMaxHeight()
                ) {
                    val inspectorScroll = rememberScrollState()
                    Box(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(inspectorScroll),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                        PaperCanvasPreview(
                            widthVal = widthVal,
                            heightVal = heightVal,
                            onOrientationChange = onOrientationChange
                        )

                        CanvasDimensionsCard(
                            unit = selectedUnit,
                            onUnitChange = onUnitChange,
                            width = customW,
                            onWidthChange = { customW = it },
                            height = customH,
                            onHeightChange = { customH = it },
                            ppi = customPpi,
                            onPpiChange = { customPpi = it },
                            convertedHint = convertedHint,
                            onSwap = onSwapDimensions
                        )

                        // Clean quiet layer stat line
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.create_expected_max_layers),
                                color = colors.subText,
                                fontSize = 12.sp
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = pluralStringResource(R.plurals.create_max_layers_desc, maxLayers, maxLayers),
                                    color = if (maxLayers < 10) colors.warning else colors.accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (maxLayers < 10) {
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.create_layer_warning_low),
                                        color = colors.warning,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = isLargeCanvas,
                            enter = Motion.expandEnter(),
                            exit = Motion.collapseExit(),
                        ) {
                            CanvasPerformanceWarningBanner(
                                singleLayerMb = singleLayerMb,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        }
                        ReTopRightScrollIndicator(scrollState = inspectorScroll)
                    }

                    Spacer(Modifier.height(12.dp))

                    CreatePigmentMixingOption(pigmentMixing) { pigmentMixing = it }
                    Spacer(Modifier.height(10.dp))
                    CreateCanvasActions(
                        onSavePreset = {
                            newPresetName = context.getString(R.string.create_preset_default_title_format, widthVal, heightVal)
                            showSavePresetDialog = true
                        },
                        onCreate = onStartPainting,
                        animationCanvas = animationCanvas,
                        onAnimationCanvasChange = { animationCanvas = it },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(bottom = 12.dp)
                    )
                }
            }
        } else {
            // Dedicated Portrait Layout (Phones & Tablets in Portrait)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                // Top Segmented Switcher: [ 常用预设 | 自定义尺寸 ]
                SegmentedTabSwitcher(
                    tabs = listOf(stringResource(R.string.create_tab_common_presets), stringResource(R.string.create_tab_custom_size)),
                    selectedIndex = portraitTab,
                    onTabSelected = { portraitTab = it },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(12.dp))

                if (portraitTab == 0) {
                    // Portrait Presets View
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        // Sub-switcher between System and Saved presets
                        SegmentedTabSwitcher(
                            tabs = listOf(stringResource(R.string.create_tab_system_presets), stringResource(R.string.create_tab_my_presets)),
                            selectedIndex = presetTab.coerceIn(0, 1),
                            onTabSelected = { presetTab = it },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(10.dp))

                        if (presetTab == 0) {
                            val portraitSystemListState = rememberLazyListState()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                LazyColumn(
                                    state = portraitSystemListState,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(bottom = 12.dp)
                                ) {
                                    items(systemPresets, key = { it.id }) { item ->
                                        val isSelected = (widthVal == item.width && heightVal == item.height)
                                        val itemLayers = remember(item.width, item.height) {
                                            calculateRealMaxLayers(context, item.width, item.height)
                                        }
                                        CanvasPresetCard(
                                            item = item,
                                            isSelected = isSelected,
                                            maxLayers = itemLayers,
                                            onClick = { applyPreset(item) }
                                        )
                                    }
                                }
                                ReTopRightScrollIndicator(listState = portraitSystemListState)
                            }
                        } else {
                            if (customPresets.isEmpty()) {
                                SavedPresetsEmptyState(modifier = Modifier.weight(1f))
                            } else {
                                val portraitCustomListState = rememberLazyListState()
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                ) {
                                    LazyColumn(
                                        state = portraitCustomListState,
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        contentPadding = PaddingValues(bottom = 12.dp)
                                    ) {
                                        items(customPresets, key = { it.id }) { item ->
                                            val isSelected = (widthVal == item.width && heightVal == item.height)
                                            val itemLayers = remember(item.width, item.height) {
                                                calculateRealMaxLayers(context, item.width, item.height)
                                            }
                                            CanvasPresetCard(
                                                item = item,
                                                isSelected = isSelected,
                                                maxLayers = itemLayers,
                                                onClick = { applyPreset(item) },
                                                onDelete = {
                                                    presetToDelete = item
                                                }
                                            )
                                        }
                                    }
                                    ReTopRightScrollIndicator(listState = portraitCustomListState)
                                }
                            }
                        }

                        CreatePigmentMixingOption(pigmentMixing) { pigmentMixing = it }
                        // Bottom Floating Quick Creation Dock in Portrait Presets Mode (Borderless)
                        PortraitPresetBottomBar(
                            widthVal = widthVal,
                            heightVal = heightVal,
                            ppiVal = ppiVal,
                            maxLayers = maxLayers,
                            isLargeCanvas = isLargeCanvas,
                            onSwap = onSwapDimensions,
                            onCustomize = { portraitTab = 1 },
                            onCreate = onStartPainting,
                            animationCanvas = animationCanvas,
                            onAnimationCanvasChange = { animationCanvas = it },
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(vertical = 10.dp)
                        )
                    }
                } else {
                    // Portrait Custom Dimensions View
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        val portraitInspectorScroll = rememberScrollState()
                        Box(modifier = Modifier.weight(1f)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(portraitInspectorScroll),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                            PaperCanvasPreview(
                                widthVal = widthVal,
                                heightVal = heightVal,
                                onOrientationChange = onOrientationChange
                            )

                            CanvasDimensionsCard(
                                unit = selectedUnit,
                                onUnitChange = onUnitChange,
                                width = customW,
                                onWidthChange = { customW = it },
                                height = customH,
                                onHeightChange = { customH = it },
                                ppi = customPpi,
                                onPpiChange = { customPpi = it },
                                convertedHint = convertedHint,
                                onSwap = onSwapDimensions
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.create_expected_max_layers),
                                    color = colors.subText,
                                    fontSize = 12.sp
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = pluralStringResource(R.plurals.create_max_layers_desc, maxLayers, maxLayers),
                                        color = if (maxLayers < 10) colors.warning else colors.accent,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (maxLayers < 10) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.create_layer_warning_low),
                                            color = colors.warning,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = isLargeCanvas,
                                enter = Motion.expandEnter(),
                                exit = Motion.collapseExit(),
                            ) {
                                CanvasPerformanceWarningBanner(
                                    singleLayerMb = singleLayerMb,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }

                            Spacer(Modifier.height(8.dp))
                        }
                        ReTopRightScrollIndicator(scrollState = portraitInspectorScroll)
                        }

                        CreatePigmentMixingOption(pigmentMixing) { pigmentMixing = it }
                        CreateCanvasActions(
                            onSavePreset = {
                                newPresetName = context.getString(R.string.create_preset_default_title_format, widthVal, heightVal)
                                showSavePresetDialog = true
                            },
                            onCreate = onStartPainting,
                            animationCanvas = animationCanvas,
                            onAnimationCanvasChange = { animationCanvas = it },
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PaperCanvasPreview(
    widthVal: Int,
    heightVal: Int,
    onOrientationChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    val context = LocalContext.current
    val isLandscape = widthVal >= heightVal
    val ratioLabel = remember(widthVal, heightVal) { getAspectRatioLabel(widthVal, heightVal, context) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.lg))
            .background(colors.panel)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = ratioLabel,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )

            OrientationToggle(
                isLandscape = isLandscape,
                onToggle = onOrientationChange
            )
        }

        Spacer(Modifier.height(14.dp))

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi.copy(alpha = 0.5f))
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            val availW = maxWidth - 24.dp
            val availH = maxHeight - 24.dp
            val aspect = (widthVal.toFloat() / heightVal.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.0f)

            val (targetW, targetH) = if (aspect >= (availW / availH)) {
                val w = availW
                val h = (w / aspect).coerceAtMost(availH)
                Pair(w, h)
            } else {
                val h = availH
                val w = (h * aspect).coerceAtMost(availW)
                Pair(w, h)
            }

            val animW by animateDpAsState(
                targetValue = targetW,
                animationSpec = Motion.enterSpring(),
                label = "previewAnimW"
            )
            val animH by animateDpAsState(
                targetValue = targetH,
                animationSpec = Motion.enterSpring(),
                label = "previewAnimH"
            )

            val fitsInside = animW >= 96.dp && animH >= 34.dp
            val isNarrowTall = animW < 96.dp && animH >= 34.dp

            // 恒定居中画布预览框：中心点固定在容器中央，绝不使用外层 Row/Column 破坏其绝对居中位置
            Box(
                modifier = Modifier
                    .size(animW, animH)
                    .border(1.5.dp, colors.accent, RoundedCornerShape(Theme.corners.xs))
                    .background(colors.accent.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center
            ) {
                if (fitsInside) {
                    Text(
                        text = "${widthVal} × ${heightVal}",
                        color = colors.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            // 当画布框过窄无法在框内完整展示文字时，将分辨率尺寸标注依附在框体右侧；框体自身始终保持绝对居中
            if (isNarrowTall) {
                Text(
                    text = "${widthVal} × ${heightVal}",
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(x = (animW / 2) + 44.dp)
                )
            } else if (!fitsInside) {
                // 当画布框过扁时，将分辨率尺寸标注居中对齐在框体下方
                Text(
                    text = "${widthVal} × ${heightVal}",
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(y = (animH / 2) + 16.dp)
                )
            }
        }
    }
}

@Composable
private fun OrientationToggle(
    isLandscape: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    val pillOptionShape = Theme.cornerShape(15.dp)
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(Theme.cornerShape(17.dp))
            .background(colors.panelHi)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .clip(pillOptionShape)
                .background(if (isLandscape) colors.accent else Color.Transparent)
                .clickable { onToggle(true) }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_flip_horizontal),
                    contentDescription = null,
                    tint = if (isLandscape) colors.onAccent else colors.subText,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = stringResource(R.string.create_orientation_landscape),
                    color = if (isLandscape) colors.onAccent else colors.subText,
                    fontSize = 12.sp,
                    fontWeight = if (isLandscape) FontWeight.Bold else FontWeight.Medium
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .clip(pillOptionShape)
                .background(if (!isLandscape) colors.accent else Color.Transparent)
                .clickable { onToggle(false) }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_flip_vertical),
                    contentDescription = null,
                    tint = if (!isLandscape) colors.onAccent else colors.subText,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = stringResource(R.string.create_orientation_portrait),
                    color = if (!isLandscape) colors.onAccent else colors.subText,
                    fontSize = 12.sp,
                    fontWeight = if (!isLandscape) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun CanvasDimensionsCard(
    unit: CanvasUnit,
    onUnitChange: (CanvasUnit) -> Unit,
    width: String,
    onWidthChange: (String) -> Unit,
    height: String,
    onHeightChange: (String) -> Unit,
    ppi: String,
    onPpiChange: (String) -> Unit,
    convertedHint: String,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.lg))
            .background(colors.panel)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.create_size_and_res),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Unit switcher segmented pills
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(colors.panelHi)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    CanvasUnit.values().forEach { u ->
                        val isSelected = unit == u
                        Box(
                            modifier = Modifier
                                .clip(Theme.cornerShape(6.dp))
                                .background(if (isSelected) colors.accent else Color.Transparent)
                                .clickable { onUnitChange(u) }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = u.symbol,
                                color = if (isSelected) colors.onAccent else colors.subText,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                // Swap dimensions button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(colors.panelHi)
                        .clickable { onSwap() }
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flip_horizontal),
                        contentDescription = stringResource(R.string.create_swap_dimensions),
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = stringResource(R.string.create_swap_dimensions),
                        color = colors.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SizeInputField(
                label = stringResource(R.string.create_width),
                unit = unit.symbol,
                value = width,
                onValueChange = onWidthChange,
                allowDecimal = (unit != CanvasUnit.PX),
                modifier = Modifier.weight(1f)
            )
            SizeInputField(
                label = stringResource(R.string.create_height),
                unit = unit.symbol,
                value = height,
                onValueChange = onHeightChange,
                allowDecimal = (unit != CanvasUnit.PX),
                modifier = Modifier.weight(1f)
            )
        }

        if (convertedHint.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = convertedHint,
                color = colors.subText,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        Spacer(Modifier.height(12.dp))

        // DPI Row: Label & Direct Number Input Field
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.create_dpi_label), color = colors.subText, fontSize = 12.sp)

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(colors.panelHi)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BasicTextField(
                    value = ppi,
                    onValueChange = { v ->
                        val filtered = v.filter { it.isDigit() }.take(4)
                        onPpiChange(filtered)
                    },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.width(46.dp)
                )
                Text(
                    text = "DPI",
                    color = colors.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // DPI Quick Preset Chips: 72, 150, 300, 350, 600
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(72, 150, 300, 350, 600).forEach { ppiOption ->
                val isSelected = ppi == ppiOption.toString()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(if (isSelected) colors.accent else colors.panelHi)
                        .clickable { onPpiChange(ppiOption.toString()) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "$ppiOption",
                        color = if (isSelected) colors.onAccent else colors.text,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun PortraitPresetBottomBar(
    widthVal: Int,
    heightVal: Int,
    ppiVal: Int,
    maxLayers: Int,
    isLargeCanvas: Boolean = false,
    onSwap: () -> Unit,
    onCustomize: () -> Unit,
    onCreate: () -> Unit,
    animationCanvas: Boolean = false,
    onAnimationCanvasChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    val barShape = RoundedCornerShape(Theme.corners.card)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .shadow(6.dp, barShape)
            .clip(barShape)
            .background(colors.panel)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        val isCompact = maxWidth < 480.dp

        val infoContent: @Composable (Modifier) -> Unit = { mod ->
            Column(modifier = mod) {
                Text(
                    text = "${widthVal} × ${heightVal} px · ${ppiVal} DPI",
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val orientationText = if (widthVal >= heightVal) stringResource(R.string.create_orientation_landscape) else stringResource(R.string.create_orientation_portrait)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$orientationText · " + pluralStringResource(R.plurals.create_max_layers_desc, maxLayers, maxLayers),
                        color = colors.subText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isLargeCanvas) {
                        Spacer(Modifier.width(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Theme.corners.xs))
                                .background(colors.warning.copy(alpha = 0.15f))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_alert_triangle),
                                contentDescription = null,
                                tint = colors.warning,
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(
                                text = stringResource(R.string.create_large_canvas_tag),
                                color = colors.warning,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        val actionsContent: @Composable (Modifier) -> Unit = { mod ->
            Row(
                modifier = mod,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(Theme.corners.card))
                        .background(if (animationCanvas) colors.accent else colors.panelHi)
                        .clickable { onAnimationCanvasChange(!animationCanvas) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painterResource(R.drawable.ic_clock),
                            contentDescription = stringResource(R.string.create_anim_canvas),
                            tint = if (animationCanvas) colors.onAccent else colors.text,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (animationCanvas) stringResource(R.string.create_anim_tag) else stringResource(R.string.create_static_canvas),
                            color = if (animationCanvas) colors.onAccent else colors.text,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        // Beta 标记: 动画画布功能尚在测试阶段
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "Beta",
                            color = if (animationCanvas) colors.onAccent else colors.accent,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.panelHi)
                        .clickable { onSwap() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_flip_horizontal),
                        contentDescription = stringResource(R.string.create_swap_dimensions),
                        tint = colors.text,
                        modifier = Modifier.size(15.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(Theme.corners.card))
                        .background(colors.panelHi)
                        .clickable { onCustomize() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.create_adjust),
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                val createSource = remember { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .pressScale(createSource, pressedScale = Motion.cardPressScale)
                        .height(38.dp)
                        .clip(Theme.cornerShape(19.dp))
                        .background(colors.accent)
                        .clickable(interactionSource = createSource, indication = LocalIndication.current) { onCreate() }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.create_title),
                        color = colors.onAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (isCompact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                infoContent(Modifier.fillMaxWidth())
                actionsContent(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                infoContent(Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                actionsContent(Modifier)
            }
        }
    }
}

@Composable
private fun CreateCanvasActions(
    onSavePreset: () -> Unit,
    onCreate: () -> Unit,
    animationCanvas: Boolean = false,
    onAnimationCanvasChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    Column(modifier = modifier.fillMaxWidth()) {
        // 动画画布开关: 勾选后新建的文档自带时间轴面板
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(14.dp))
                .background(colors.panelHi)
                .clickable { onAnimationCanvasChange(!animationCanvas) }
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.create_anim_canvas_title),
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                // Beta 标记: 动画画布功能尚在测试阶段
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(Theme.cornerShape(5.dp))
                        .background(colors.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "Beta",
                        color = colors.accent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Text(
                text = if (animationCanvas) stringResource(R.string.create_anim_timeline_active) else stringResource(R.string.create_anim_single_frame),
                color = colors.subText,
                fontSize = 11.sp
            )
            Spacer(Modifier.width(10.dp))
            ReSwitch(
                checked = animationCanvas,
                onChecked = onAnimationCanvasChange,
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(
            modifier = Modifier
                .weight(0.38f)
                .height(50.dp)
                .clip(RoundedCornerShape(Theme.corners.lg))
                .background(colors.panelHi)
                .clickable { onSavePreset() },
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_bookmark_plus),
                    contentDescription = null,
                    tint = colors.text,
                    modifier = Modifier.size(16.dp)
                )
                Text(stringResource(R.string.create_save_preset_btn), color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        val createSource = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .weight(0.62f)
                .pressScale(createSource, pressedScale = Motion.cardPressScale)
                .height(50.dp)
                .clip(RoundedCornerShape(Theme.corners.lg))
                .background(colors.accent)
                .clickable(interactionSource = createSource, indication = LocalIndication.current) { onCreate() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.create_title),
                color = colors.onAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
        }
    }
}

@Composable
private fun CanvasPerformanceWarningBanner(
    singleLayerMb: Int,
    modifier: Modifier = Modifier
) {
    val warnColor = Theme.current.warning
    val bannerShape = RoundedCornerShape(Theme.corners.md)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(bannerShape)
            .background(warnColor.copy(alpha = 0.08f))
            .border(1.dp, warnColor.copy(alpha = 0.25f), bannerShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_alert_triangle),
            contentDescription = null,
            tint = warnColor,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(16.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.create_large_canvas_warning_title),
                color = warnColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.create_large_canvas_warning_desc, singleLayerMb),
                color = Theme.current.subText,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun CanvasPresetCard(
    item: CanvasPresetItem,
    isSelected: Boolean,
    maxLayers: Int,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    val itemSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(itemSource, pressedScale = 0.98f)
            .clip(Theme.cornerShape(14.dp))
            .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else colors.panel)
            .clickable(interactionSource = itemSource, indication = LocalIndication.current) { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Subtle left accent bar indicator on select
        if (isSelected) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(26.dp)
                    .clip(Theme.cornerShape(1.5.dp))
                    .background(colors.accent)
            )
            Spacer(Modifier.width(10.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.name,
                    color = if (isSelected) colors.accent else colors.text,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                )
                if (item.isCustom) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(Theme.corners.xs))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        Text(stringResource(R.string.create_custom_badge), color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
                val isLargePreset = remember(item.width, item.height) {
                    LargeBitmapTilingPolicy.isLargeCanvas(item.width, item.height)
                }
                if (isLargePreset) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(Theme.corners.xs))
                            .background(colors.warning.copy(alpha = 0.15f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        Text(
                            stringResource(R.string.create_large_canvas_tag),
                            color = colors.warning,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            if (item.description.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.description,
                    color = colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "${item.width} × ${item.height}",
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = pluralStringResource(R.plurals.create_preset_stat_format, maxLayers, item.defaultPpi, maxLayers),
                color = colors.subText,
                fontSize = 11.sp
            )
        }

        if (onDelete != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.panelHi)
                    .clickable { onDelete() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_trash),
                    contentDescription = stringResource(R.string.create_preset_delete_title),
                    tint = colors.subText,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}



@Composable
private fun SavedPresetsEmptyState(
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.panelHi),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_bookmark_plus),
                    contentDescription = null,
                    tint = colors.subText,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = stringResource(R.string.create_no_saved_presets_title),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.create_no_saved_presets_desc),
                color = colors.subText,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SegmentedTabSwitcher(
    tabs: List<String>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    com.reverie.paint.ui.components.LiquidSegmentedBar(
        count = tabs.size,
        selectedIndex = selectedIndex,
        onSelect = onTabSelected,
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp),
        trackColor = colors.panelHi,
        pillColor = colors.accent,
        trackCornerRadius = Theme.corners.card,
        pillCornerRadius = Theme.corners.lg,
        trackPadding = 3.dp,
    ) { index, isActive ->
        Text(
            text = tabs[index],
            color = if (isActive) colors.onAccent else colors.subText,
            fontSize = 12.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SizeInputField(
    label: String,
    unit: String,
    value: String,
    onValueChange: (String) -> Unit,
    allowDecimal: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = Theme.current
    Column(modifier = modifier) {
        Text(label, color = colors.subText, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
        Spacer(Modifier.height(4.dp))
        TextField(
            value = value,
            onValueChange = { v ->
                val filtered = if (allowDecimal) {
                    var hasDot = false
                    val sb = StringBuilder()
                    for (ch in v) {
                        if (ch.isDigit()) {
                            sb.append(ch)
                        } else if (ch == '.' && !hasDot) {
                            hasDot = true
                            sb.append(ch)
                        }
                    }
                    sb.toString().take(7)
                } else {
                    v.filter { it.isDigit() }.take(5)
                }
                onValueChange(filtered)
            },
            keyboardOptions = KeyboardOptions(keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number),
            singleLine = true,
            trailingIcon = {
                Text(unit, color = colors.subText, fontSize = 11.sp, modifier = Modifier.padding(end = 12.dp))
            },
            textStyle = androidx.compose.ui.text.TextStyle(color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            shape = RoundedCornerShape(Theme.corners.md),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = colors.panelHi,
                unfocusedContainerColor = colors.panelHi,
                disabledContainerColor = colors.panelHi,
                cursorColor = colors.accent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            ),
            modifier = Modifier.fillMaxWidth().height(52.dp)
        )
    }
}
