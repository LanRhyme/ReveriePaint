/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.create

import com.reverie.paint.ui.components.NumberInputSpec
import com.reverie.paint.ui.components.PaintNumberField
import com.reverie.paint.ui.components.paintNumberPad
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.LargeBitmapTilingPolicy
import com.reverie.paint.ui.theme.PaintRevoTheme
import com.reverie.paint.ui.theme.optimalTextColor
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.RevoCheckbox
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoEmptyState
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import top.reverienook.revo.ui.pressScale


@Composable
fun CreatePage(vm: PaintViewModel) {
    PaintRevoTheme {
        // 以应用缩放后的可用宽度分栏，软键盘弹出时不改变当前的编辑模式。
        BoxWithConstraints(Modifier.fillMaxSize().background(RevoTheme.colors.bg).safeDrawingPadding()) {
            CreatePageContent(
                vm = vm,
                wide = maxWidth >= 640.dp,
                showActionLabels = maxWidth >= 1020.dp * LocalDensity.current.fontScale.coerceAtLeast(1f),
            )
        }
    }
}

private enum class CreateSection(val title: Int) {
    System(R.string.create_tab_system_presets),
    Saved(R.string.create_tab_my_presets),
    Custom(R.string.create_custom_badge),
    Templates(R.string.create_mode_templates),
}

@Composable
private fun CreatePageContent(vm: PaintViewModel, wide: Boolean, showActionLabels: Boolean) {
    val colors = RevoTheme.colors
    val context = LocalContext.current

    // 导入图片的整条链路 (openInputStream -> ContentProvider binder -> 解码 -> 写临时 PNG)
    // 全是阻塞 IO, 绝不能在主线程跑: 线上 ANR (Hanvon Ugee DP1311 / Android 16) 的栈就是
    // CreatePage -> decodeUriSafely -> openAssetFileDescriptor -> BinderProxy.transact 卡住 5s+。
    // 这里挪到 Dispatchers.IO, 回到主线程才碰 Compose 状态。
    val importScope = rememberCoroutineScope()
    val importedImageName = stringResource(R.string.canvas_action_import_image)
    val importFailure = stringResource(R.string.create_toast_image_failed)
    // 解码期间忽略新的选择, 避免慢速 provider 上连点导入两次
    var importingImage by remember { mutableStateOf(false) }
    var canvasMode by rememberSaveable { mutableStateOf(CreateCanvasMode.Fixed) }
    var pigmentMixing by rememberSaveable { mutableStateOf(false) }
    val animationCanvas = canvasMode == CreateCanvasMode.Animation
    val onAnimationChange: (Boolean) -> Unit = { enabled ->
        canvasMode = if (enabled) CreateCanvasMode.Animation else CreateCanvasMode.Fixed
    }
    var section by rememberSaveable {
        val initial = if (vm.createInitialMode == 1) CreateSection.Templates else CreateSection.System
        vm.createInitialMode = 0
        mutableStateOf(initial)
    }
    var lastPresetSection by rememberSaveable { mutableStateOf(CreateSection.System) }
    val current = if (wide && section == CreateSection.Custom) lastPresetSection else section
    val useInfiniteCanvas = current != CreateSection.Templates && canvasMode == CreateCanvasMode.Infinite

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
                            ?: importedImageName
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
                        infiniteCanvas = useInfiniteCanvas,
                        initialBitmap = imported.first,
                        initialPigmentMixing = pigmentMixing,
                    )
                    if (vm.collab.pendingCreateMode) {
                        vm.hostRoomOnCreatedCanvas(imported.first.width, imported.first.height)
                    }
                } else {
                    android.widget.Toast.makeText(context, importFailure, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // 旋转或调整分屏时刷新全屏预设，保留正在编辑的宽高。
    val configuration = LocalConfiguration.current
    val (deviceW, deviceH) = remember(configuration) { getDeviceScreenResolution(context) }

    // Canvas States - default to device screen resolution
    var selectedUnit by rememberSaveable { mutableStateOf(CanvasUnit.PX) }
    var customW by rememberSaveable { mutableStateOf(deviceW.toString()) }
    var customH by rememberSaveable { mutableStateOf(deviceH.toString()) }
    var customPpi by rememberSaveable { mutableStateOf("300") }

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

    val convertedHint = if (selectedUnit == CanvasUnit.PX) {
        val mmW = pxToUnit(widthVal.toDouble(), CanvasUnit.MM, ppiVal)
        val mmH = pxToUnit(heightVal.toDouble(), CanvasUnit.MM, ppiVal)
        stringResource(
            R.string.create_print_size_format,
            "${formatUnitValue(mmW, CanvasUnit.MM)} × ${formatUnitValue(mmH, CanvasUnit.MM)} mm",
        )
    } else {
        stringResource(R.string.create_pixel_size_format, widthVal, heightVal)
    }

    val applyPreset: (CanvasPresetItem) -> Unit = { item ->
        canvasMode = canvasMode.select(item)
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

    val systemScroll = rememberLazyListState()
    val savedScroll = rememberLazyListState()
    val inspectorScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    // Custom Presets List loaded from SharedPreferences
    val customPresets = remember {
        mutableStateListOf<CanvasPresetItem>().apply {
            addAll(CustomPresetManager.loadPresets(context))
        }
    }

    // System Presets
    val systemPresets = remember(configuration) { getSystemPresets(context) }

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

    val defaultPresetName = stringResource(R.string.create_preset_default_title_format, widthVal, heightVal)

    // Save Preset Dialog State
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    // Delete Preset Confirm Dialog State
    var presetToDelete by remember { mutableStateOf<CanvasPresetItem?>(null) }

    var showCollabConfigDialog by remember { mutableStateOf(false) }

    val goBack = {
        if (current == CreateSection.Custom) {
            section = lastPresetSection
        } else {
            vm.collab.pendingCreateMode = false
            vm.goHome()
        }
    }
    BackHandler(onBack = goBack)

    if (showCollabConfigDialog) {
        com.reverie.paint.ui.painting.collab.CollabCreateConfigDialog(
            vm = vm,
            onDismiss = { showCollabConfigDialog = false },
        )
    }

    // Save Preset Dialog
    if (showSavePresetDialog) {
        val presetName = newPresetName.ifBlank { defaultPresetName }
        val description = stringResource(R.string.create_custom_preset_desc_format, presetName)
        RevoDialogSurface(
            onDismissRequest = { showSavePresetDialog = false },
            containerColor = colors.panel,
            maxWidth = 380.dp,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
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
                RevoTextInput(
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
                    RevoTextButton(
                        onClick = { showSavePresetDialog = false },
                        contentColor = colors.subText,
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    RevoTextButton(
                        onClick = {
                            val newItem = CanvasPresetItem(
                                name = presetName,
                                width = widthVal,
                                height = heightVal,
                                defaultPpi = ppiVal,
                                description = description,
                                isCustom = true,
                                isInfinite = useInfiniteCanvas,
                            )
                            customPresets.add(0, newItem)
                            CustomPresetManager.savePresets(context, customPresets)
                            showSavePresetDialog = false
                            lastPresetSection = CreateSection.Saved
                            section = CreateSection.Saved
                            scope.launch { savedScroll.scrollToItem(0) }
                        },
                        primary = true,
                    ) {
                        Text(stringResource(R.string.common_save), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    // Delete Preset Dialog
    if (presetToDelete != null) {
        val target = presetToDelete!!
        RevoConfirmDialog(
            title = stringResource(R.string.create_preset_delete_title),
            message = stringResource(R.string.create_preset_delete_confirm, target.name),
            confirmText = stringResource(R.string.common_delete),
            cancelText = stringResource(R.string.common_cancel),
            isDestructive = true,
            icon = { Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
            onDismissRequest = { presetToDelete = null },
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
                infiniteCanvas = useInfiniteCanvas,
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
        RevoDialogSurface(
            onDismissRequest = { showLargeCanvasConfirmDialog = false },
            maxWidth = 400.dp,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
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
                        .clip(RoundedCornerShape(RevoTheme.corners.sm))
                        .toggleable(dontRemindAgainChecked, role = Role.Checkbox) { dontRemindAgainChecked = it }
                        .padding(vertical = 4.dp),
                ) {
                    RevoCheckbox(
                        checked = dontRemindAgainChecked,
                        onCheckedChange = null,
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
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    RevoTextButton(
                        onClick = { showLargeCanvasConfirmDialog = false },
                        contentColor = colors.subText,
                    ) {
                        Text(stringResource(R.string.create_large_canvas_dialog_adjust))
                    }
                    RevoTextButton(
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
                    ) {
                        Text(
                            stringResource(R.string.create_large_canvas_dialog_continue),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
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

    val sidePadding = if (wide) 22.dp else 16.dp
    val tabs = CreateSection.entries.filter { !wide || it != CreateSection.Custom }
    val sectionBar: @Composable (Modifier) -> Unit = { modifier ->
        SegmentedTabSwitcher(
            tabs = tabs.map { stringResource(it.title) },
            selectedIndex = tabs.indexOf(current),
            onTabSelected = { index ->
                val destination = tabs[index]
                if (destination == CreateSection.System || destination == CreateSection.Saved) {
                    lastPresetSection = destination
                }
                if (destination == CreateSection.Templates && useInfiniteCanvas) canvasMode = CreateCanvasMode.Fixed
                section = destination
            },
            modifier = modifier,
        )
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = sidePadding).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CreateIconAction(R.drawable.ic_arrow_left, R.string.common_back, goBack)
                Text(
                    stringResource(R.string.create_title),
                    color = colors.text,
                    fontSize = if (wide && !showActionLabels) 17.sp else 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (wide) sectionBar(Modifier.width(if (showActionLabels) 332.dp else 268.dp))
            Row(
                modifier = if (wide) Modifier.weight(1f) else Modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            ) {
                val collab = vm.collab.pendingCreateMode
                val toggleCollab = { vm.collab.pendingCreateMode = !collab }
                val importImage = { imagePickerLauncher.launch("image/*") }
                if (showActionLabels) {
                    RevoTextButton(
                        onClick = toggleCollab,
                        primary = collab,
                        contentColor = if (collab) colors.onAccent else colors.text,
                    ) {
                        Icon(painterResource(R.drawable.ic_cloud), null, Modifier.size(16.dp))
                        Text(stringResource(R.string.collab_title), fontSize = 13.sp)
                        com.reverie.paint.ui.painting.collab.CollabBetaBadge(onAccent = collab)
                    }
                    RevoTextButton(onClick = importImage, enabled = !importingImage, contentColor = colors.text) {
                        Icon(painterResource(R.drawable.ic_image), null, Modifier.size(17.dp))
                        Text(stringResource(R.string.create_from_image), fontSize = 13.sp)
                    }
                } else {
                    CreateIconAction(R.drawable.ic_cloud, R.string.collab_title, toggleCollab, selected = collab)
                    CreateIconAction(
                        R.drawable.ic_image, R.string.create_from_image, importImage, enabled = !importingImage,
                    )
                }
            }
        }
        if (!wide) sectionBar(Modifier.fillMaxWidth())

        vm.currentFolder?.takeIf { it.isFolder }?.let { folder ->
            Row(
                modifier = Modifier.background(colors.panel, RoundedCornerShape(RevoTheme.corners.md))
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(16.dp), colors.accent)
                Text(
                    stringResource(R.string.create_target_folder_chip, folder.name),
                    modifier = Modifier.weight(1f, fill = false),
                    color = colors.text,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CreateIconAction(R.drawable.ic_x, R.string.create_target_folder_detach, { vm.currentFolder = null })
            }
        }

        AnimatedVisibility(
            visible = vm.collab.pendingCreateMode,
            enter = RevoTheme.motion.expandEnter(),
            exit = RevoTheme.motion.collapseExit(),
        ) {
            val collabBannerShape = RoundedCornerShape(RevoTheme.corners.lg)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(collabBannerShape)
                    .background(colors.panel)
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
                        val roomTitle = vm.collab.pendingCreateTitle.takeIf {
                            vm.collab.pendingCreateIsPublic && it.isNotBlank()
                        }
                        if (roomTitle != null || !useInfiniteCanvas) {
                            Text(
                                text = if (roomTitle != null) {
                                    stringResource(R.string.collab_create_public_summary, roomTitle)
                                } else {
                                    stringResource(R.string.collab_create_toggle_desc)
                                },
                                color = colors.subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (useInfiniteCanvas) {
                            Text(
                                text = stringResource(R.string.collab_infinite_hint),
                                color = colors.subText,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                RevoTextButton(onClick = { showCollabConfigDialog = true }) {
                    Text(stringResource(R.string.collab_room_settings_btn), fontSize = 12.sp)
                }
            }
        }

        if (current == CreateSection.Templates) {
            TemplateStudioSection(vm, modifier = Modifier.weight(1f), isWide = wide)
        } else {
            val showInspector = wide || current == CreateSection.Custom
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (wide || !showInspector) {
                    val saved = current == CreateSection.Saved
                    CanvasPresetList(
                        presets = if (saved) customPresets else systemPresets,
                        state = if (saved) savedScroll else systemScroll,
                        width = widthVal,
                        height = heightVal,
                        ppi = ppiVal,
                        infinite = useInfiniteCanvas,
                        onSelect = applyPreset,
                        onDelete = { presetToDelete = it },
                        modifier = Modifier.weight(0.92f),
                    )
                }
                if (showInspector) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            Column(
                                modifier = Modifier.fillMaxSize().verticalScroll(inspectorScroll),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                PaperCanvasPreview(
                                    widthVal, heightVal, maxLayers, onOrientationChange, useInfiniteCanvas,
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
                                    onSwap = onSwapDimensions,
                                )
                                AnimatedVisibility(
                                    visible = isLargeCanvas,
                                    enter = RevoTheme.motion.expandEnter(),
                                    exit = RevoTheme.motion.collapseExit(),
                                ) {
                                    CanvasPerformanceWarningBanner(singleLayerMb)
                                }
                                CanvasOptions(
                                    pigmentMixing, { pigmentMixing = it },
                                    animationCanvas, onAnimationChange,
                                )
                            }
                            RevoTopRightScrollIndicator(scrollState = inspectorScroll)
                        }
                        CreateCanvasActions(
                            onSavePreset = {
                                newPresetName = defaultPresetName
                                showSavePresetDialog = true
                            },
                            onCreate = onStartPainting,
                        )
                    }
                }
            }
            if (!showInspector) {
                CanvasOptions(
                    pigmentMixing, { pigmentMixing = it },
                    animationCanvas, onAnimationChange,
                    compact = true,
                )
                PresetActions(
                    widthVal, heightVal, ppiVal, maxLayers, isLargeCanvas, useInfiniteCanvas,
                    onSwap = onSwapDimensions,
                    onCustomize = { section = CreateSection.Custom },
                    onCreate = onStartPainting,
                )
            }
        }
    }
}

@Composable
private fun CanvasPresetList(
    presets: List<CanvasPresetItem>,
    state: LazyListState,
    width: Int,
    height: Int,
    ppi: Int,
    infinite: Boolean,
    onSelect: (CanvasPresetItem) -> Unit,
    onDelete: (CanvasPresetItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (presets.isEmpty()) {
        SavedPresetsEmptyState(modifier.fillMaxHeight())
        return
    }
    val context = LocalContext.current
    Box(modifier.fillMaxHeight()) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(presets, key = { it.id }) { item ->
                val selected = item.matches(width, height, ppi, infinite)
                CanvasPresetCard(
                    item = item,
                    isSelected = selected,
                    frameWidth = if (selected) width else item.width,
                    frameHeight = if (selected) height else item.height,
                    maxLayers = remember(item.width, item.height) {
                        calculateRealMaxLayers(context, item.width, item.height)
                    },
                    onClick = { onSelect(item) },
                    onDelete = if (item.isCustom) ({ onDelete(item) }) else null,
                )
            }
        }
        RevoTopRightScrollIndicator(listState = state)
    }
}

@Composable
internal fun CreateIconAction(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val colors = RevoTheme.colors
    RevoIconButton(
        description = stringResource(label),
        onClick = onClick,
        modifier = Modifier.background(if (selected == true) colors.accent else colors.panel, CircleShape),
        selected = selected,
        enabled = enabled,
        size = 40.dp,
        iconSize = 18.dp,
        tint = if (selected == true) colors.onAccent else colors.text,
    ) { tint, size ->
        Icon(painterResource(icon), null, Modifier.size(size), tint)
    }
}

@Composable
private fun PaperCanvasPreview(
    widthVal: Int,
    heightVal: Int,
    maxLayers: Int,
    onOrientationChange: (Boolean) -> Unit,
    infinite: Boolean,
) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    val ratioLabel = remember(widthVal, heightVal, context) { getAspectRatioLabel(widthVal, heightVal, context) }
    Row(
        Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(RevoTheme.corners.card))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PaperThumbnail(
            widthVal, heightVal,
            modifier = Modifier.weight(0.38f).height(110.dp)
                .background(colors.panelHi, RoundedCornerShape(RevoTheme.corners.md)).padding(14.dp),
            highlighted = true,
            infinite = infinite,
        )
        Column(Modifier.weight(0.62f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (infinite) stringResource(R.string.infinite_canvas_name) else ratioLabel,
                color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$widthVal × $heightVal px",
                color = colors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp,
            )
            Text(
                if (infinite) stringResource(R.string.create_initial_frame)
                else pluralStringResource(R.plurals.create_max_layers_desc, maxLayers, maxLayers),
                color = if (!infinite && maxLayers < 10) colors.warning else colors.subText,
                fontSize = 12.sp,
            )
            if (!infinite && maxLayers < 10) {
                Text(stringResource(R.string.create_layer_warning_low), color = colors.warning, fontSize = 11.sp)
            }
            RevoSegmentedBar(
                count = 2,
                selectedIndex = if (widthVal >= heightVal) 0 else 1,
                onSelect = { onOrientationChange(it == 0) },
                modifier = Modifier.fillMaxWidth().height(34.dp),
                trackCornerRadius = RevoTheme.corners.card,
                pillCornerRadius = RevoTheme.corners.lg,
                trackPadding = 2.dp,
            ) { index, active ->
                val label = if (index == 0) {
                    R.string.create_orientation_landscape
                } else {
                    R.string.create_orientation_portrait
                }
                Text(
                    stringResource(label),
                    color = if (active) colors.onAccent else colors.subText,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PaperThumbnail(width: Int, height: Int, modifier: Modifier, highlighted: Boolean, infinite: Boolean) {
    val colors = RevoTheme.colors
    val ink = if (highlighted) colors.accent else colors.subText
    if (infinite) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_infinity), null, Modifier.fillMaxSize(), tint = ink)
        }
        return
    }
    val ratio = width.coerceAtLeast(1).toFloat() / height.coerceAtLeast(1)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val paperWidth by animateDpAsState(
            minOf(maxWidth, maxHeight * ratio), RevoTheme.motion.enterSpring(), label = "paperWidth",
        )
        val paperHeight by animateDpAsState(
            minOf(maxHeight, maxWidth / ratio), RevoTheme.motion.enterSpring(), label = "paperHeight",
        )
        val shape = RoundedCornerShape(RevoTheme.corners.xs)
        Box(
            Modifier.size(paperWidth.coerceAtLeast(2.dp), paperHeight.coerceAtLeast(2.dp))
                .background(ink.copy(alpha = if (highlighted) 0.18f else 0.08f), shape)
                .border(1.dp, ink.copy(alpha = if (highlighted) 0.9f else 0.5f), shape),
        )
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
    val colors = RevoTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(colors.panel)
            .padding(16.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.create_size_and_res),
                modifier = Modifier.padding(end = 8.dp),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
            RevoSegmentedBar(
                count = CanvasUnit.entries.size,
                selectedIndex = unit.ordinal,
                onSelect = { onUnitChange(CanvasUnit.entries[it]) },
                modifier = Modifier.width(144.dp).height(32.dp),
                trackPadding = 2.dp,
            ) { index, active ->
                Text(
                    CanvasUnit.entries[index].symbol,
                    color = if (active) colors.onAccent else colors.subText,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SizeInputField(
                label = stringResource(R.string.create_width),
                unit = unit,
                dpi = ppi.toIntOrNull() ?: 300,
                value = width,
                onValueChange = onWidthChange,
                modifier = Modifier.weight(1f)
            )
            RevoIconButton(
                description = stringResource(R.string.create_swap_dimensions),
                onClick = onSwap,
                modifier = Modifier.align(Alignment.Bottom).padding(bottom = 7.dp),
                size = 36.dp,
                iconSize = 18.dp,
                tint = colors.accent,
            ) { tint, size ->
                Icon(painterResource(R.drawable.ic_flip_horizontal), null, Modifier.size(size), tint)
            }
            SizeInputField(
                label = stringResource(R.string.create_height),
                unit = unit,
                dpi = ppi.toIntOrNull() ?: 300,
                value = height,
                onValueChange = onHeightChange,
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
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .background(colors.panelHi)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (paintNumberPad != null) {
                    PaintNumberField(
                        NumberInputSpec(ppi, MIN_CANVAS_DPI.toDouble()..MAX_CANVAS_DPI.toDouble(), unit = "DPI"),
                        Modifier.width(46.dp).heightIn(min = 24.dp),
                    ) { onPpiChange(it.toInt().toString()) }
                } else BasicTextField(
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
                        .clip(RoundedCornerShape(RevoTheme.corners.sm))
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
private fun PresetActions(
    width: Int,
    height: Int,
    ppi: Int,
    maxLayers: Int,
    large: Boolean,
    infinite: Boolean,
    onSwap: () -> Unit,
    onCustomize: () -> Unit,
    onCreate: () -> Unit,
) {
    val colors = RevoTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val separateAction = maxWidth < 380.dp || LocalDensity.current.fontScale > 1.1f
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (infinite) stringResource(R.string.infinite_canvas_name) else "$width × $height",
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (infinite) "$width × $height px"
                        else pluralStringResource(R.plurals.create_preset_stat_format, maxLayers, ppi, maxLayers),
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                    if (large) {
                        Text(stringResource(R.string.create_large_canvas_tag), color = colors.warning, fontSize = 11.sp)
                    }
                }
                CreateIconAction(R.drawable.ic_flip_horizontal, R.string.create_swap_dimensions, onSwap)
                RevoTextButton(onClick = onCustomize, contentColor = colors.text) {
                    Text(stringResource(R.string.create_adjust), fontSize = 13.sp)
                }
                if (!separateAction) CreateButton(onCreate)
            }
            if (separateAction) CreateButton(onCreate, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CreateButton(onCreate: () -> Unit, modifier: Modifier = Modifier) {
    RevoTextButton(onClick = onCreate, modifier = modifier.heightIn(min = 48.dp), primary = true) {
        Text(stringResource(R.string.create_title), fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CreateCanvasActions(onSavePreset: () -> Unit, onCreate: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoTextButton(
            onClick = onSavePreset,
            modifier = Modifier.weight(0.45f).heightIn(min = 48.dp),
            contentColor = RevoTheme.colors.text,
        ) {
            Icon(painterResource(R.drawable.ic_bookmark_plus), null, Modifier.size(16.dp))
            Text(stringResource(R.string.create_save_preset_btn), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        CreateButton(onCreate, Modifier.weight(0.55f))
    }
}

@Composable
private fun CanvasPerformanceWarningBanner(
    singleLayerMb: Int,
    modifier: Modifier = Modifier
) {
    val warnColor = RevoTheme.colors.warning
    val bannerShape = RoundedCornerShape(RevoTheme.corners.md)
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
                color = RevoTheme.colors.subText,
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
    frameWidth: Int,
    frameHeight: Int,
    maxLayers: Int,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = RevoTheme.colors
    val itemSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics { selected = isSelected }
            .pressScale(itemSource, pressedScale = 0.98f)
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else colors.panel)
            .clickable(interactionSource = itemSource, indication = LocalIndication.current) { onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PaperThumbnail(
            item.width, item.height,
            modifier = Modifier.size(44.dp)
                .background(colors.panelHi, RoundedCornerShape(RevoTheme.corners.md)).padding(8.dp),
            highlighted = isSelected,
            infinite = item.isInfinite,
        )
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.name,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isSelected) colors.accent else colors.text,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                )
                val isLargePreset = remember(item.width, item.height) {
                    LargeBitmapTilingPolicy.isLargeCanvas(item.width, item.height)
                }
                if (item.isInfinite) {
                    RevoBadge(text = stringResource(R.string.beta_badge), dense = true)
                } else if (isLargePreset) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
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
                    overflow = TextOverflow.Ellipsis,
                    color = colors.subText,
                    fontSize = 12.sp,
                    maxLines = if (item.isInfinite) 2 else 1,
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "$frameWidth × $frameHeight",
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (item.isInfinite) stringResource(R.string.create_initial_frame)
                else pluralStringResource(R.plurals.create_preset_stat_format, maxLayers, item.defaultPpi, maxLayers),
                color = colors.subText,
                fontSize = 11.sp
            )
        }

        if (onDelete != null) {
            Spacer(Modifier.width(6.dp))
            RevoIconButton(
                description = stringResource(R.string.create_preset_delete_title),
                onClick = onDelete,
                size = 32.dp,
                iconSize = 16.dp,
                tint = colors.subText,
            ) { tint, size ->
                Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(size), tint)
            }
        }
    }
}

@Composable
private fun SavedPresetsEmptyState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        RevoEmptyState(
            title = stringResource(R.string.create_no_saved_presets_title),
            description = stringResource(R.string.create_no_saved_presets_desc),
            icon = { Icon(painterResource(R.drawable.ic_bookmark_plus), null, Modifier.size(24.dp)) },
        )
    }
}

@Composable
private fun SegmentedTabSwitcher(
    tabs: List<String>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RevoTheme.colors
    RevoSegmentedBar(
        count = tabs.size,
        selectedIndex = selectedIndex,
        onSelect = onTabSelected,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp),
        trackColor = if (RevoTheme.current.dark) colors.panelHi else colors.panel,
        pillColor = colors.accent,
        trackCornerRadius = RevoTheme.corners.card,
        pillCornerRadius = RevoTheme.corners.lg,
        trackPadding = 3.dp,
    ) { index, isActive ->
        Text(
            text = tabs[index],
            overflow = TextOverflow.Ellipsis,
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
    unit: CanvasUnit,
    dpi: Int,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val allowDecimal = unit != CanvasUnit.PX
    val colors = RevoTheme.colors
    Column(modifier = modifier) {
        Text(
            "$label · ${unit.symbol}", color = colors.subText, fontSize = 11.sp,
            modifier = Modifier.padding(start = 4.dp),
        )
        Spacer(Modifier.height(4.dp))
        if (paintNumberPad != null) {
            val min = pxToUnit(MIN_CANVAS_SIZE.toDouble(), unit, dpi)
            val max = pxToUnit(MAX_CANVAS_SIZE.toDouble(), unit, dpi)
            PaintNumberField(
                NumberInputSpec(value, min..max, if (allowDecimal) 5 else 0, unit.symbol),
                Modifier.fillMaxWidth().heightIn(min = 52.dp),
                fontSize = 16.sp,
                filled = true,
            ) { onValueChange(it.toBigDecimal().stripTrailingZeros().toPlainString()) }
        } else RevoTextInput(
            value = value,
            placeholder = "",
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
            keyboardOptions = KeyboardOptions(
                keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
    }
}
