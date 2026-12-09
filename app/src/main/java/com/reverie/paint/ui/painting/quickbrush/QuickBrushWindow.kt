/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickbrush

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.applyTool
import com.reverie.paint.core.selectBrushPreset
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.Tool
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.painting.brush.rememberPresetThumb
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import kotlin.math.roundToInt
import com.reverie.paint.core.clampQuickWindowsToSafeArea
import com.reverie.paint.core.getOrderedFavoriteBrushes
import com.reverie.paint.core.persistQuickBrushState
import com.reverie.paint.core.reapplyQuickBrushAnchor

/**
 * 悬浮快捷笔刷胶囊小窗 (QuickBrushWindow)
 * 1. 极简单行/单列胶囊模式，显示常用画笔缩略图
 * 2. 自由拖动、贴边防出界
 * 3. 一键折叠为半透明小球/展开
 * 4. 高斯毛玻璃背景与透明度
 * 5. 点击画笔即时切换 Tool.BRUSH 并选中对应预设，附带近身微型 Toast 气泡
 * 6. 齿轮管理面板支持快速星标分类画笔与上下拖拽排序
 */
@Composable
fun QuickBrushWindow(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.94f,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var showManageDialog by remember { mutableStateOf(false) }

    var toastText by remember { mutableStateOf<String?>(null) }
    var toastRevision by remember { mutableLongStateOf(0L) }

    LaunchedEffect(toastRevision) {
        if (toastRevision > 0L) {
            kotlinx.coroutines.delay(1200)
            toastText = null
        }
    }

    var windowSize by remember { mutableStateOf(IntSize.Zero) }
    var windowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var isDragging by remember { mutableStateOf(false) }

    val isCollapsed = vm.quickBrushCollapsed
    val isVertical = vm.quickBrushOrientation == "vertical"
    val uiScale = vm.quickBrushUiScale.coerceIn(0.7f, 1.35f)
    val favoritePresets = remember(vm.brushPresets, vm.favoriteBrushIds, vm.quickBrushOrder) {
        vm.getOrderedFavoriteBrushes()
    }
    val maxListLengthDp = remember(vm.quickBrushMaxLength, uiScale) {
        ((vm.quickBrushMaxLength * 43 - 1).coerceAtLeast(42) * uiScale).dp
    }

    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    val marginPx = with(density) { 8.dp.toPx() }
    val defaultW = with(density) {
        if (isCollapsed) 64.dp.toPx()
        else if (isVertical) (54f * uiScale).dp.toPx()
        else (240f * uiScale).dp.toPx()
    }
    val defaultH = with(density) {
        if (isCollapsed) 44.dp.toPx()
        else if (isVertical) (260f * uiScale).dp.toPx()
        else (54f * uiScale).dp.toPx()
    }

    val corners = Theme.corners
    val windowShape = remember(isCollapsed, corners) {
        if (isCollapsed) corners.shape(22.dp) else corners.shape(20.dp)
    }


    Box(
        modifier = modifier
            .offset {
                val unpositioned = isFloatingWindowUnpositioned(vm.quickBrushWindowX, vm.quickBrushWindowY)
                val x = if (!unpositioned) {
                    vm.quickBrushWindowX.roundToInt()
                } else {
                    val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                    ((screenWidthPx - curW) / 2f).coerceAtLeast(0f).roundToInt()
                }
                val y = if (!unpositioned) {
                    vm.quickBrushWindowY.roundToInt()
                } else {
                    val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                    ((screenHeightPx - curH) / 2f).coerceAtLeast(0f).roundToInt()
                }
                IntOffset(x, y)
            }
    ) {
        // ---- 悬浮窗实体 ----
        Box(
            modifier = Modifier
                .reportUiSlot(vm, UiPanelSlot.QUICK_BRUSH)
                .onSizeChanged { size ->
                    windowSize = size
                    vm.quickBrushWindowWidth = size.width.toFloat()
                    vm.quickBrushWindowHeight = size.height.toFloat()
                    if (!isDragging) {
                        vm.reapplyQuickBrushAnchor(density.density)
                    }
                }
                .systemHoverIcon(context)
                .clip(windowShape)
                .evadablePanelSurface(
                    vm = vm,
                    slot = UiPanelSlot.QUICK_BRUSH,
                    shape = windowShape,
                    baseOpacity = opacity,
                    hazeState = hazeState,
                )
                .evadablePanelContent(vm, UiPanelSlot.QUICK_BRUSH)
                .animateContentSize(Motion.enterSpring())
                .onGloballyPositioned { windowCoords = it }
        ) {
            if (isCollapsed) {
                DisposableEffect(Unit) {
                    onDispose { vm.quickBrushGrip.clear() }
                }
                // ---- 折叠微缩态 (流线型悬浮微球/微胶囊) ----
                Row(
                    modifier = Modifier
                        .wrapContentSize()
                        .onGloballyPositioned { coords ->
                            val root = windowCoords ?: return@onGloballyPositioned
                            val pos = root.localPositionOf(coords, Offset.Zero)
                            vm.quickBrushGrip.update(
                                pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    if (isFloatingWindowUnpositioned(vm.quickBrushWindowX, vm.quickBrushWindowY)) {
                                        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                                        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                                        vm.quickBrushWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
                                        vm.quickBrushWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
                                    }
                                },
                                onDragEnd = {
                                    isDragging = false
                                    vm.persistQuickBrushState(updateAnchor = true)
                                },
                                onDragCancel = {
                                    isDragging = false
                                    vm.persistQuickBrushState(updateAnchor = true)
                                },
                            ) { change, dragAmount ->
                                change.consume()
                                vm.quickBrushWindowX += dragAmount.x
                                vm.quickBrushWindowY += dragAmount.y
                                vm.clampQuickWindowsToSafeArea(
                                    vm.floatingHostWidthPx,
                                    vm.floatingHostHeightPx,
                                    density.density,
                                    persist = false,
                                )
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val expandSource = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Morandi.accent.copy(alpha = 0.18f))
                            .pressScale(expandSource, pressedScale = 0.88f)
                            .clickable(
                                interactionSource = expandSource,
                                indication = null,
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.quickBrushCollapsed = false
                                vm.persistQuickBrushState()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_brush_quick),
                            contentDescription = stringResource(R.string.quick_brush_window_title),
                            tint = Morandi.accent,
                            modifier = Modifier.size(17.dp),
                        )
                    }

                    // 关闭按钮
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable { onClose() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = "Close",
                            tint = Morandi.subText,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            } else {
                // ---- 展开完整态 ----
                if (isVertical) {
                    DisposableEffect(Unit) {
                        onDispose { vm.quickBrushGrip.clear() }
                    }
                    // ---- 垂直胶囊模式 ----
                    Column(
                        modifier = Modifier
                            .wrapContentSize()
                            .padding(horizontal = (5f * uiScale).dp, vertical = (6f * uiScale).dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy((5f * uiScale).dp),
                    ) {
                        // 顶部拖动手柄与折叠
                        Box(
                            modifier = Modifier
                                .width(DragGripSpec.QUICK_BRUSH_TOP_WIDTH_DP.dp)
                                .height(DragGripSpec.QUICK_BRUSH_TOP_HEIGHT_DP.dp)
                                .onGloballyPositioned { coords ->
                                    val root = windowCoords ?: return@onGloballyPositioned
                                    val pos = root.localPositionOf(coords, Offset.Zero)
                                    vm.quickBrushGrip.update(
                                        pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                                    )
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = {
                                            isDragging = true
                                            if (isFloatingWindowUnpositioned(vm.quickBrushWindowX, vm.quickBrushWindowY)) {
                                                val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                                                val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                                                vm.quickBrushWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
                                                vm.quickBrushWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
                                            }
                                        },
                                        onDragEnd = {
                                            isDragging = false
                                            vm.persistQuickBrushState(updateAnchor = true)
                                        },
                                        onDragCancel = {
                                            isDragging = false
                                            vm.persistQuickBrushState(updateAnchor = true)
                                        },
                                    ) { change, dragAmount ->
                                        change.consume()
                                        vm.quickBrushWindowX += dragAmount.x
                                        vm.quickBrushWindowY += dragAmount.y
                                        vm.clampQuickWindowsToSafeArea(
                                            vm.floatingHostWidthPx,
                                            vm.floatingHostHeightPx,
                                            density.density,
                                            persist = false,
                                        )
                                    }
                                }
                                .clickable {
                                    vm.quickBrushCollapsed = true
                                    vm.persistQuickBrushState()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(3.5.dp)
                                    .clip(Theme.cornerShape(2.dp))
                                    .background(Morandi.subText.copy(alpha = 0.5f))
                            )
                        }

                        // 笔刷列表或空状态
                        if (favoritePresets.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(Theme.cornerShape(12.dp))
                                    .background(Morandi.accent.copy(alpha = 0.12f))
                                    .clickable { showManageDialog = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_star),
                                    contentDescription = stringResource(R.string.quick_brush_empty),
                                    tint = Morandi.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.heightIn(max = maxListLengthDp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                contentPadding = PaddingValues(vertical = 2.dp),
                            ) {
                                items(favoritePresets, key = { it.name }) { preset ->
                                    QuickBrushItem(
                                        preset = preset,
                                        isSelected = vm.currentToolId == Tool.BRUSH.id && preset.index == vm.brushPresetIndex,
                                        uiScale = uiScale,
                                        onClick = {
                                            vm.applyTool(Tool.BRUSH.id)
                                            vm.selectBrushPreset(preset.index)
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            toastText = preset.name
                                            toastRevision++
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            toastText = "${preset.group.ifBlank { "常用" }} · ${preset.name}"
                                            toastRevision++
                                        },
                                    )
                                }
                            }
                        }

                        // 分割线
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(1.dp)
                                .background(Morandi.hairline)
                        )

                        // 底部操作区 (仅保留齿轮管理，关闭按钮仅在缩起时显示)
                        Box(
                            modifier = Modifier
                                .size((36f * uiScale).dp)
                                .clip(Theme.cornerShape((10f * uiScale).dp))
                                .clickable { showManageDialog = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = stringResource(R.string.quick_brush_manage_title),
                                tint = Morandi.subText.copy(alpha = 0.7f),
                                modifier = Modifier.size((16f * uiScale).dp),
                            )
                        }
                    }
                } else {
                    DisposableEffect(Unit) {
                        onDispose { vm.quickBrushGrip.clear() }
                    }
                    // ---- 水平横向胶囊模式 ----
                    // 行内留白同时是左端握把的左缘偏移, 与 DragGripSpec.QUICK_BRUSH_SIDE_INSET_DP 同源
                    Row(
                        modifier = Modifier
                            .wrapContentSize()
                            .padding(
                                horizontal = (DragGripSpec.QUICK_BRUSH_SIDE_INSET_DP * uiScale).dp,
                                vertical = (5f * uiScale).dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((5f * uiScale).dp),
                    ) {
                        // 独立拖拽手柄
                        Box(
                            modifier = Modifier
                                .width(DragGripSpec.QUICK_BRUSH_SIDE_WIDTH_DP.dp)
                                .height(DragGripSpec.QUICK_BRUSH_SIDE_HEIGHT_DP.dp)
                                .onGloballyPositioned { coords ->
                                    val root = windowCoords ?: return@onGloballyPositioned
                                    val pos = root.localPositionOf(coords, Offset.Zero)
                                    vm.quickBrushGrip.update(
                                        pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                                    )
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = {
                                            isDragging = true
                                            if (isFloatingWindowUnpositioned(vm.quickBrushWindowX, vm.quickBrushWindowY)) {
                                                val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                                                val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                                                vm.quickBrushWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
                                                vm.quickBrushWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
                                            }
                                        },
                                        onDragEnd = {
                                            isDragging = false
                                            vm.persistQuickBrushState(updateAnchor = true)
                                        },
                                        onDragCancel = {
                                            isDragging = false
                                            vm.persistQuickBrushState(updateAnchor = true)
                                        },
                                    ) { change, dragAmount ->
                                        change.consume()
                                        vm.quickBrushWindowX += dragAmount.x
                                        vm.quickBrushWindowY += dragAmount.y
                                        vm.clampQuickWindowsToSafeArea(
                                            vm.floatingHostWidthPx,
                                            vm.floatingHostHeightPx,
                                            density.density,
                                            persist = false,
                                        )
                                    }
                                }
                                .padding(horizontal = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.5.dp)
                                    .height(16.dp)
                                    .clip(Theme.cornerShape(2.dp))
                                    .background(Morandi.subText.copy(alpha = 0.5f))
                            )
                        }

                        // 操作区: 折叠与齿轮配置
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(end = 2.dp),
                        ) {
                            // 折叠按钮
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        vm.quickBrushCollapsed = true
                                        vm.persistQuickBrushState()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(10.dp)
                                        .height(3.dp)
                                        .clip(Theme.cornerShape(1.5.dp))
                                        .background(Morandi.subText)
                                )
                            }

                            // 齿轮配置
                            Box(
                                modifier = Modifier
                                    .size((22f * uiScale).dp)
                                    .clip(CircleShape)
                                    .clickable { showManageDialog = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_settings),
                                    contentDescription = stringResource(R.string.quick_brush_manage_title),
                                    tint = Morandi.subText,
                                    modifier = Modifier.size((13f * uiScale).dp),
                                )
                            }
                        }

                        // 纵向分割线
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(22.dp)
                                .background(Morandi.hairline)
                        )

                        // 笔刷横向排列或空状态
                        if (favoritePresets.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .clip(Theme.cornerShape(12.dp))
                                    .background(Morandi.accent.copy(alpha = 0.12f))
                                    .clickable { showManageDialog = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_star),
                                    contentDescription = null,
                                    tint = Morandi.accent,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(R.string.quick_brush_empty),
                                    color = Morandi.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        } else {
                            LazyRow(
                                modifier = Modifier.widthIn(max = maxListLengthDp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                contentPadding = PaddingValues(horizontal = 2.dp),
                            ) {
                                items(favoritePresets, key = { it.name }) { preset ->
                                    QuickBrushItem(
                                        preset = preset,
                                        isSelected = vm.currentToolId == Tool.BRUSH.id && preset.index == vm.brushPresetIndex,
                                        uiScale = uiScale,
                                        onClick = {
                                            vm.applyTool(Tool.BRUSH.id)
                                            vm.selectBrushPreset(preset.index)
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            toastText = preset.name
                                            toastRevision++
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            toastText = "${preset.group.ifBlank { "常用" }} · ${preset.name}"
                                            toastRevision++
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- 就近微型 Toast 气泡 ----
        val currentToast = toastText
        val densityDpi = density.density
        val spacingPx = with(density) { 8.dp.roundToPx() }

        Box(
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(0, 0) {
                    val isRight = vm.quickBrushWindowX > screenWidthPx / 2f
                    val isNearTop = vm.quickBrushWindowY < 90f * densityDpi

                    val px = if (isVertical) {
                        if (isRight) -placeable.width - spacingPx else windowSize.width + spacingPx
                    } else {
                        (windowSize.width - placeable.width) / 2
                    }

                    val py = if (isVertical) {
                        (windowSize.height - placeable.height) / 2
                    } else {
                        if (isNearTop) windowSize.height + spacingPx else -placeable.height - spacingPx
                    }

                    placeable.placeRelative(px, py)
                }
            }
        ) {
            AnimatedVisibility(
                visible = currentToast != null,
                enter = fadeIn(Motion.enterSpring()) + scaleIn(Motion.enterSpring(), initialScale = 0.84f),
                exit = fadeOut(Motion.exitTween(150)) + scaleOut(Motion.exitTween(150), targetScale = 0.84f),
            ) {
                if (currentToast != null) {
                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(10.dp))
                            .background(Morandi.panelHi.copy(alpha = 0.96f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_brush_quick),
                                contentDescription = null,
                                tint = Morandi.accent,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = currentToast,
                                color = Morandi.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    // 画笔管理与排序对话框
    if (showManageDialog) {
        QuickBrushManageDialog(
            vm = vm,
            onDismiss = { showManageDialog = false },
        )
    }
}

/**
 * 快捷笔刷单个项目
 */
@Composable
private fun QuickBrushItem(
    preset: BrushPresetInfo,
    isSelected: Boolean,
    uiScale: Float = 1.0f,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val bmp = rememberPresetThumb(preset.name, preset.thumbBytes)

    Box(
        modifier = modifier
            .size((38f * uiScale).dp)
            .pressScale(interactionSource, pressedScale = 0.92f)
            .clip(Theme.cornerShape((10f * uiScale).dp))
            .background(
                if (isSelected) Morandi.accent.copy(alpha = 0.24f)
                else Morandi.panelHi.copy(alpha = 0.45f)
            )
            .then(
                if (isSelected) Modifier.border(1.2.dp, Morandi.accent.copy(alpha = 0.8f), Theme.cornerShape((10f * uiScale).dp))
                else Modifier
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding((3f * uiScale).dp),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = preset.name,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(Theme.cornerShape((7f * uiScale).dp)),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_brush),
                contentDescription = preset.name,
                tint = if (isSelected) Morandi.accent else Morandi.icon,
                modifier = Modifier.size((18f * uiScale).dp),
            )
        }
    }
}
