/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.create

import com.reverie.paint.studio.create.*
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.LargeBitmapTilingPolicy
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.PaintRevoTheme
import com.reverie.paint.ui.theme.optimalTextColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme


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
    var preferredPaper by rememberSaveable { mutableStateOf<String?>(null) }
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
        preferredPaper = item.id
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
    val systemPresets = systemCanvasPresets(deviceW, deviceH)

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

    // Save Preset Dialog State
    var showSavePresetDialog by remember { mutableStateOf(false) }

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

    if (showSavePresetDialog) {
        SaveCanvasPresetDialog(
            widthVal, heightVal, ppiVal, useInfiniteCanvas, onDismiss = { showSavePresetDialog = false },
        ) { item ->
            customPresets.add(0, item)
            preferredPaper = item.id
            CustomPresetManager.savePresets(context, customPresets)
            showSavePresetDialog = false
            lastPresetSection = CreateSection.Saved
            section = CreateSection.Saved
            scope.launch { savedScroll.scrollToItem(0) }
        }
    }

    presetToDelete?.let { item ->
        DeleteCanvasPresetDialog(item, onDismiss = { presetToDelete = null }) {
            customPresets.removeAll { it.id == item.id }
            if (preferredPaper == item.id) preferredPaper = null
            CustomPresetManager.savePresets(context, customPresets)
            presetToDelete = null
        }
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
            showLargeCanvasConfirmDialog = true
        } else {
            executeStartPainting()
        }
    }

    if (showLargeCanvasConfirmDialog) {
        LargeCanvasDialog(
            widthVal, heightVal, singleLayerMb,
            onDismiss = { showLargeCanvasConfirmDialog = false },
            actionColor = colors.warning.optimalTextColor(),
        ) { dontRemind ->
            if (dontRemind) {
                ignoreLargeCanvasWarning = true
                createPrefs.edit().putBoolean("ignore_large_canvas_warning", true).apply()
            }
            showLargeCanvasConfirmDialog = false
            executeStartPainting()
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
    val sectionBar: @Composable (Modifier) -> Unit = { modifier ->
        CanvasCreationTabs(wide, current, modifier) { destination ->
            if (destination == CreateSection.System || destination == CreateSection.Saved) {
                lastPresetSection = destination
            }
            if (destination == CreateSection.Templates && useInfiniteCanvas) canvasMode = CreateCanvasMode.Fixed
            section = destination
        }
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = sidePadding).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CanvasCreateHeader(wide, showActionLabels, goBack, sectionBar) {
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
            } else {
                CreateIconAction(
                    painterResource(R.drawable.ic_cloud), stringResource(R.string.collab_title),
                    toggleCollab, selected = collab,
                )
            }
            CanvasImageAction(showActionLabels, importImage, enabled = !importingImage)
        }

        vm.currentFolder?.takeIf { it.isFolder }?.let { folder ->
            CanvasTargetFolder(folder.name) { vm.currentFolder = null }
        }

        AnimatedVisibility(
            visible = vm.collab.pendingCreateMode,
            enter = RevoTheme.motion.expandEnter(),
            exit = RevoTheme.motion.collapseExit(),
        ) {
            val collabBannerShape = PaintCornerShape(RevoTheme.corners.lg)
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

        val collection = if (lastPresetSection == CreateSection.Saved) customPresets else systemPresets
        val paper = collection.paperForPreview(preferredPaper, widthVal, heightVal, ppiVal, useInfiniteCanvas)
        CanvasCreationBody(
            wide, current, lastPresetSection, inspectorScroll, hasSelectedPaper = paper != null,
            templates = { TemplateStudioSection(vm, modifier = it, isWide = wide) },
            presets = { tab, paperModifier ->
                val saved = tab == CreateSection.Saved
                CanvasPresetList(
                    maxLayersFor = { w, h -> calculateRealMaxLayers(context, w, h) },
                    large = LargeBitmapTilingPolicy::isLargeCanvas,
                    presets = if (saved) customPresets else systemPresets,
                    state = if (saved) savedScroll else systemScroll,
                    width = widthVal,
                    height = heightVal,
                    selectedPaper = paper,
                    paperModifier = paperModifier,
                    onSelect = applyPreset,
                    onDelete = { presetToDelete = it },
                    modifier = Modifier.fillMaxSize(),
                )
            },
            inspector = { paperModifier ->
                PaperCanvasPreview(
                    widthVal, heightVal, maxLayers, onOrientationChange, useInfiniteCanvas,
                    canvasRatioLabel(widthVal, heightVal), paperModifier = paperModifier,
                )
                CanvasDimensionsCard(
                    unit = selectedUnit.unit,
                    onUnitChange = { onUnitChange(CanvasUnit.entries[it.ordinal]) },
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
            },
            actions = {
                CreateCanvasActions(
                    onSavePreset = { showSavePresetDialog = true },
                    onCreate = onStartPainting,
                )
            },
            compactActions = {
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
            },
        )
    }
}
