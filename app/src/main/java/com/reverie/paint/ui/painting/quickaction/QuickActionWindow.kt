/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickaction

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.QuickActionLayoutMode
import com.reverie.paint.model.UiPanelSlot
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.ShortcutCategory
import com.reverie.paint.model.ShortcutDefinition
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.painting.CustomIconEditorDialog
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import kotlin.math.roundToInt
import com.reverie.paint.core.clampQuickWindowsToSafeArea
import com.reverie.paint.core.executeQuickActionById
import com.reverie.paint.core.resolveCustomToolIconFile
import com.reverie.paint.core.persistQuickActionsState
import com.reverie.paint.core.isCurrentLayerAlphaLocked
import com.reverie.paint.core.brushMinSizeLimit
import com.reverie.paint.core.brushSize
import com.reverie.paint.core.effectiveBrushMaxSize

/**
 * 悬浮快捷操作小窗 (QuickActionWindow)
 * 支持：
 * 1. 自适应胶囊 (单行/单列) 与自适应圆角矩形 (多列网格)
 * 2. 自由拖动、贴边防出界
 * 3. 顶部微触把手一键折叠收缩为半透明悬浮球/微胶囊
 * 4. 高斯毛玻璃背景与透明度
 * 5. 右上角齿轮即时进入动作自定义/排序/模式选择对话框
 */
@Composable
fun QuickActionWindow(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.94f,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    val marginPx = with(density) { 8.dp.toPx() }

    var showEditDialog by remember { mutableStateOf(false) }

    var actionToastText by remember { mutableStateOf<String?>(null) }
    var actionToastIcon by remember { mutableIntStateOf(0) }
    var actionToastRevision by remember { mutableLongStateOf(0L) }

    LaunchedEffect(actionToastRevision) {
        if (actionToastRevision > 0L) {
            kotlinx.coroutines.delay(1000)
            actionToastText = null
        }
    }

    fun onTriggerAction(actionId: String) {
        val builtIn = QuickAction.fromId(actionId)
        if (builtIn != null) {
            val (toastText, toastIcon) = getActionToastInfo(builtIn, vm, context)
            actionToastText = toastText
            actionToastIcon = toastIcon
        } else {
            val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
            actionToastText = if (titleRes != null) resources.getString(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
            actionToastIcon = R.drawable.ic_shortcut
        }
        actionToastRevision++
        vm.executeQuickActionById(actionId)
    }

    var windowSize by remember { mutableStateOf(IntSize.Zero) }
    var windowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val config = vm.quickActionsConfig
    val isCollapsed = vm.quickActionCollapsed
    val layoutMode = config.layoutMode
    val uiScale = config.uiScale.coerceIn(0.7f, 1.35f)
    val activeActions = config.actionIds

    val defaultW = with(density) {
        if (isCollapsed) 64.dp.toPx()
        else when (layoutMode) {
            QuickActionLayoutMode.COLUMN -> (56f * uiScale).dp.toPx()
            QuickActionLayoutMode.ROW -> (240f * uiScale).dp.toPx()
            QuickActionLayoutMode.GRID_2 -> 110.dp.toPx()
            QuickActionLayoutMode.GRID_3 -> 160.dp.toPx()
        }
    }
    val defaultH = with(density) {
        if (isCollapsed) 44.dp.toPx()
        else when (layoutMode) {
            QuickActionLayoutMode.COLUMN -> 280.dp.toPx()
            QuickActionLayoutMode.ROW -> 76.dp.toPx()
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> 160.dp.toPx()
        }
    }

    val corners = Theme.corners
    val windowShape = remember(isCollapsed, layoutMode, corners) {
        if (isCollapsed) {
            corners.shape(22.dp)
        } else {
            corners.shape(20.dp)
        }
    }


    Box(
        modifier = modifier
            .offset {
                val unpositioned = isFloatingWindowUnpositioned(vm.quickActionWindowX, vm.quickActionWindowY)
                val x = if (!unpositioned) {
                    vm.quickActionWindowX.roundToInt()
                } else {
                    val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                    ((screenWidthPx - curW) / 2f).coerceAtLeast(0f).roundToInt()
                }
                val y = if (!unpositioned) {
                    vm.quickActionWindowY.roundToInt()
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
                .reportUiSlot(vm, UiPanelSlot.QUICK_ACTION)
                .onSizeChanged { size ->
                    windowSize = size
                    vm.quickActionWindowWidth = size.width.toFloat()
                    vm.quickActionWindowHeight = size.height.toFloat()
                }
                .systemHoverIcon(context)
                .clip(windowShape)
                .evadablePanelSurface(
                    vm = vm,
                    slot = UiPanelSlot.QUICK_ACTION,
                    shape = windowShape,
                    baseOpacity = opacity,
                    hazeState = hazeState,
                )
                .evadablePanelContent(vm, UiPanelSlot.QUICK_ACTION)
                .animateContentSize(Motion.enterSpring())
                .onGloballyPositioned { windowCoords = it }
        ) {
        if (isCollapsed) {
            DisposableEffect(Unit) {
                onDispose { vm.quickActionGrip.clear() }
            }
            // ---- 折叠微缩态 (流线型悬浮小球/胶囊) ----
            Row(
                modifier = Modifier
                    .wrapContentSize()
                    .onGloballyPositioned { coords ->
                        val root = windowCoords ?: return@onGloballyPositioned
                        val pos = root.localPositionOf(coords, Offset.Zero)
                        vm.quickActionGrip.update(
                            pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                if (isFloatingWindowUnpositioned(vm.quickActionWindowX, vm.quickActionWindowY)) {
                                    val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                                    val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                                    vm.quickActionWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
                                    vm.quickActionWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
                                }
                            },
                            onDragEnd = { vm.persistQuickActionsState() },
                            onDragCancel = { vm.persistQuickActionsState() },
                        ) { change, dragAmount ->
                            change.consume()
                            vm.quickActionWindowX += dragAmount.x
                            vm.quickActionWindowY += dragAmount.y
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
                // 展开图标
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
                            vm.quickActionCollapsed = false
                            vm.persistQuickActionsState()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shortcut),
                        contentDescription = stringResource(R.string.quick_action_window_title),
                        tint = Morandi.accent,
                        modifier = Modifier.size(17.dp),
                    )
                }

                // 关闭按钮
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable {
                            onClose()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_x),
                        contentDescription = "Close",
                        tint = Morandi.subText,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        } else {
            // ---- 展开完整态 ----
            DisposableEffect(Unit) {
                onDispose { vm.quickActionGrip.clear() }
            }
            Column(
                modifier = Modifier
                    .wrapContentSize()
                    .padding((6f * uiScale).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 1. 顶部控制栏 (拖拽把手 + 折叠 + 设置 + 关闭)
                Row(
                    modifier = Modifier
                        .then(
                            when (layoutMode) {
                                QuickActionLayoutMode.ROW -> Modifier.widthIn(min = (120f * uiScale).dp)
                                QuickActionLayoutMode.COLUMN -> Modifier.width((44f * uiScale).dp)
                                QuickActionLayoutMode.GRID_2 -> Modifier.width((96f * uiScale).dp)
                                QuickActionLayoutMode.GRID_3 -> Modifier.width((144f * uiScale).dp)
                            }
                        )
                        .height((DragGripSpec.QUICK_ACTION_TOP_BAR_HEIGHT_DP * uiScale).dp)
                        .onGloballyPositioned { coords ->
                            val root = windowCoords ?: return@onGloballyPositioned
                            val pos = root.localPositionOf(coords, Offset.Zero)
                            vm.quickActionGrip.update(
                                pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = {
                                    if (isFloatingWindowUnpositioned(vm.quickActionWindowX, vm.quickActionWindowY)) {
                                        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                                        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                                        vm.quickActionWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
                                        vm.quickActionWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
                                    }
                                },
                                onDragEnd = { vm.persistQuickActionsState() },
                                onDragCancel = { vm.persistQuickActionsState() },
                            ) { change, dragAmount ->
                                change.consume()
                                vm.quickActionWindowX += dragAmount.x
                                vm.quickActionWindowY += dragAmount.y
                                vm.clampQuickWindowsToSafeArea(
                                    vm.floatingHostWidthPx,
                                    vm.floatingHostHeightPx,
                                    density.density,
                                    persist = false,
                                )
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (layoutMode == QuickActionLayoutMode.COLUMN) {
                        // 单列窄胶囊模式下的极简拖动手柄与折叠
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((20f * uiScale).dp)
                                .clickable {
                                    vm.quickActionCollapsed = true
                                    vm.persistQuickActionsState()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width((20f * uiScale).dp)
                                    .height((3.5f * uiScale).dp)
                                    .clip(Theme.cornerShape(2.dp))
                                    .background(Morandi.subText.copy(alpha = 0.45f))
                            )
                        }
                    } else {
                        // 横向或网格模式下的微型工具头
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((4f * uiScale).dp),
                        ) {
                            // 折叠按钮
                            Box(
                                modifier = Modifier
                                    .size((20f * uiScale).dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        vm.quickActionCollapsed = true
                                        vm.persistQuickActionsState()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width((10f * uiScale).dp)
                                        .height((2.5f * uiScale).dp)
                                        .clip(Theme.cornerShape(1.dp))
                                        .background(Morandi.subText)
                                )
                            }

                            // 标题
                            Text(
                                text = stringResource(R.string.quick_action_window_title),
                                color = Morandi.subText,
                                fontSize = (11f * uiScale).sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((2f * uiScale).dp),
                        ) {
                            // 编辑齿轮
                            Box(
                                modifier = Modifier
                                    .size((20f * uiScale).dp)
                                    .clip(CircleShape)
                                    .clickable { showEditDialog = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_settings),
                                    contentDescription = "Edit",
                                    tint = Morandi.subText,
                                    modifier = Modifier.size((13f * uiScale).dp),
                                )
                            }

                            // 关闭
                            Box(
                                modifier = Modifier
                                    .size((20f * uiScale).dp)
                                    .clip(CircleShape)
                                    .clickable { onClose() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_x),
                                    contentDescription = "Close",
                                    tint = Morandi.subText,
                                    modifier = Modifier.size((13f * uiScale).dp),
                                )
                            }
                        }
                    }
                }

                if (layoutMode == QuickActionLayoutMode.COLUMN) {
                    Spacer(Modifier.height((4f * uiScale).dp))
                } else {
                    Spacer(Modifier.height((6f * uiScale).dp))
                }

                // 2. 动作按钮渲染布局
                val itemGap = (4f * uiScale).dp
                when (layoutMode) {
                    QuickActionLayoutMode.ROW -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(itemGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            activeActions.forEach { actionId ->
                                QuickActionButton(
                                    vm = vm,
                                    actionId = actionId,
                                    showLabel = config.showLabels,
                                    uiScale = uiScale,
                                    onClick = { onTriggerAction(actionId) },
                                )
                            }
                        }
                    }
                    QuickActionLayoutMode.COLUMN -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(itemGap),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            activeActions.forEach { actionId ->
                                QuickActionButton(
                                    vm = vm,
                                    actionId = actionId,
                                    showLabel = config.showLabels,
                                    uiScale = uiScale,
                                    onClick = { onTriggerAction(actionId) },
                                )
                            }

                            // 单列底部配置齿轮
                            Box(
                                modifier = Modifier
                                    .size((36f * uiScale).dp)
                                    .clip(Theme.cornerShape((10f * uiScale).dp))
                                    .clickable { showEditDialog = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_settings),
                                    contentDescription = "Edit",
                                    tint = Morandi.subText.copy(alpha = 0.7f),
                                    modifier = Modifier.size((16f * uiScale).dp),
                                )
                            }
                        }
                    }
                    QuickActionLayoutMode.GRID_2 -> {
                        val chunks = activeActions.chunked(2)
                        Column(verticalArrangement = Arrangement.spacedBy(itemGap)) {
                            chunks.forEach { rowActions ->
                                Row(horizontalArrangement = Arrangement.spacedBy(itemGap)) {
                                    rowActions.forEach { actionId ->
                                        QuickActionButton(
                                            vm = vm,
                                            actionId = actionId,
                                            showLabel = config.showLabels,
                                            uiScale = uiScale,
                                            onClick = { onTriggerAction(actionId) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    QuickActionLayoutMode.GRID_3 -> {
                        val chunks = activeActions.chunked(3)
                        Column(verticalArrangement = Arrangement.spacedBy(itemGap)) {
                            chunks.forEach { rowActions ->
                                Row(horizontalArrangement = Arrangement.spacedBy(itemGap)) {
                                    rowActions.forEach { actionId ->
                                        QuickActionButton(
                                            vm = vm,
                                            actionId = actionId,
                                            showLabel = config.showLabels,
                                            uiScale = uiScale,
                                            onClick = { onTriggerAction(actionId) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

        // ---- 就近微型 Toast 提示 (智能贴合悬浮窗侧边或上方，提供操作即时反馈) ----
        val toastText = actionToastText
        val toastIcon = actionToastIcon
        val densityDpi = density.density
        val spacingPx = with(density) { 10.dp.roundToPx() }

        Box(
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(0, 0) {
                    val isCol = layoutMode == QuickActionLayoutMode.COLUMN
                    val isRight = vm.quickActionWindowX > screenWidthPx / 2f
                    val isNearTop = vm.quickActionWindowY < 90f * densityDpi

                    val px = if (isCol) {
                        if (isRight) -placeable.width - spacingPx else windowSize.width + spacingPx
                    } else {
                        (windowSize.width - placeable.width) / 2
                    }

                    val py = if (isCol) {
                        (windowSize.height - placeable.height) / 2
                    } else {
                        if (isNearTop) windowSize.height + spacingPx else -placeable.height - spacingPx
                    }

                    placeable.placeRelative(px, py)
                }
            }
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = toastText != null,
                enter = androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.82f),
                exit = androidx.compose.animation.fadeOut(Motion.exitTween(150)) +
                    androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.82f),
            ) {
                if (toastText != null) {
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
                            if (toastIcon != 0) {
                                Icon(
                                    painter = painterResource(toastIcon),
                                    contentDescription = null,
                                    tint = Morandi.accent,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                            Text(
                                text = toastText,
                                color = Morandi.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- 自定义快捷操作编辑对话框 ----
    if (showEditDialog) {
        QuickActionsEditDialog(
            vm = vm,
            onDismiss = {
                showEditDialog = false
                vm.persistQuickActionsState()
            },
        )
    }
}

/**
 * 独立的快捷功能按钮
 */
@Composable
private fun QuickActionButton(
    vm: PaintViewModel,
    actionId: String,
    showLabel: Boolean,
    uiScale: Float = 1.0f,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val builtIn = QuickAction.fromId(actionId)
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val labelText = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]

    // 判断该动作当前是否处于高亮/激活态
    val isActivated = when (builtIn) {
        QuickAction.LOCK_VIEW -> vm.isViewTransformLocked
        QuickAction.FLIP_H -> vm.viewFlipX
        QuickAction.FLIP_V -> vm.viewFlipY
        QuickAction.TOGGLE_ERASER -> vm.currentToolId == "eraser"
        QuickAction.ERASER_MODE -> vm.isEraserMode
        QuickAction.ALPHA_LOCK -> vm.isCurrentLayerAlphaLocked()
        QuickAction.DISABLE_TOUCH -> vm.isCanvasTouchDisabled
        else -> false
    }

    val bg = if (isActivated) Morandi.accent else Morandi.panelHi.copy(alpha = 0.65f)
    val tint = if (isActivated) Morandi.onAccent else Morandi.icon

    if (showLabel) {
        // 图标 + 文字标签
        Column(
            modifier = Modifier
                .width((52f * uiScale).dp)
                .pressScale(source, pressedScale = 0.90f)
                .clip(Theme.cornerShape((10f * uiScale).dp))
                .background(bg)
                .clickable(interactionSource = source, indication = null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                }
                .padding(vertical = (6f * uiScale).dp, horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = labelText,
                customIcon = customIcon,
                tint = tint,
                size = (18f * uiScale).dp,
                contentDescription = labelText,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
            Spacer(Modifier.height((3f * uiScale).dp))
            Text(
                text = labelText,
                color = if (isActivated) Morandi.onAccent else Morandi.subText,
                fontSize = (9f * uiScale).sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    } else {
        // 纯高质感图标胶囊
        Box(
            modifier = Modifier
                .size((38f * uiScale).dp)
                .pressScale(source, pressedScale = 0.90f)
                .clip(Theme.cornerShape((10f * uiScale).dp))
                .background(bg)
                .clickable(interactionSource = source, indication = null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = labelText,
                customIcon = customIcon,
                tint = tint,
                size = (20f * uiScale).dp,
                contentDescription = labelText,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
        }
    }
}

/**
 * 快捷操作自定义配置弹窗
 */
/**
 * 快捷操作自定义配置弹窗
 * 支持：
 * 1. 自由调整各快捷操作的顺序位置 (向上/向下移动，实时伴随顺滑插槽动效)
 * 2. 快捷操作增删 (可从“可添加操作”池自由扩充或移除至回收池)
 * 3. 悬浮窗外观与排布模式实时切换 (单排横向/纵向胶囊、2列/3列网格、文字标签显隐)
 * 4. 纯净统一的莫兰迪配色体系与双列/分段自适应布局
 */
@Composable
private fun QuickActionsEditDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val config = LocalConfiguration.current
    val isWideScreen = config.screenWidthDp >= 640

    var currentActionIds by remember { mutableStateOf(vm.quickActionsConfig.actionIds) }
    var layoutMode by remember { mutableStateOf(vm.quickActionsConfig.layoutMode) }
    var showLabels by remember { mutableStateOf(vm.quickActionsConfig.showLabels) }
    var uiScale by remember { mutableFloatStateOf(vm.quickActionsConfig.uiScale.coerceIn(0.7f, 1.35f)) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var wideActionPoolTab by remember { mutableIntStateOf(0) } // 0 = 基础快捷, 1 = 高级动作
    var editingIconActionId by remember { mutableStateOf<String?>(null) }

    val availableBasicActions = remember(currentActionIds) {
        QuickAction.entries.filter { it.id !in currentActionIds }
    }

    fun saveAndDismiss() {
        vm.quickActionsConfig = vm.quickActionsConfig.copy(
            actionIds = currentActionIds,
            layoutMode = layoutMode,
            showLabels = showLabels,
            uiScale = uiScale.coerceIn(0.7f, 1.35f),
        )
        onDismiss()
    }

    fun moveUp(index: Int) {
        if (index > 0) {
            val list = currentActionIds.toMutableList()
            val item = list.removeAt(index)
            list.add(index - 1, item)
            currentActionIds = list
        }
    }

    fun moveDown(index: Int) {
        if (index < currentActionIds.size - 1) {
            val list = currentActionIds.toMutableList()
            val item = list.removeAt(index)
            list.add(index + 1, item)
            currentActionIds = list
        }
    }

    fun removeAction(actionId: String) {
        if (currentActionIds.size > 1) {
            currentActionIds = currentActionIds.filter { it != actionId }
        }
    }

    fun addActionId(actionId: String) {
        if (actionId !in currentActionIds) {
            currentActionIds = currentActionIds + actionId
        }
    }

    fun resetDefaults() {
        currentActionIds = QuickAction.DEFAULT_ACTIONS.map { it.id }
        layoutMode = QuickActionLayoutMode.COLUMN
        showLabels = false
        uiScale = 1.0f
    }

    fun addAllBasicActions() {
        val merged = currentActionIds.toMutableList()
        QuickAction.entries.forEach { if (it.id !in merged) merged.add(it.id) }
        currentActionIds = merged
    }

    Dialog(
        onDismissRequest = { saveAndDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable { saveAndDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            val dialogShape = Theme.cornerShape(20.dp)
            Column(
                modifier = Modifier
                    .widthIn(max = if (isWideScreen) 660.dp else 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = if (isWideScreen) 540.dp else 600.dp)
                    .clip(dialogShape)
                    .background(Morandi.panel)
                    .glassBorder(dialogShape)
                    .clickable(enabled = false) {}
                    .padding(20.dp),
            ) {
                // ---- 1. 顶部标题栏 ----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(Theme.cornerShape(10.dp))
                                .background(Morandi.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_shortcut),
                                contentDescription = null,
                                tint = Morandi.accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.quick_action_edit),
                                color = Morandi.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.quick_action_edit_desc),
                                color = Morandi.subText,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Morandi.panelHi)
                            .clickable { saveAndDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = "Close",
                            tint = Morandi.text,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ---- 2. 主体内容区 ----
                if (isWideScreen) {
                    // ---- 平板双列并排布局 ----
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        // 左侧栏：样式设置与实时效果预览 (宽度 42%)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickActionsStyleSection(
                                layoutMode = layoutMode,
                                onLayoutModeChange = { layoutMode = it },
                                showLabels = showLabels,
                                onShowLabelsChange = { showLabels = it },
                                uiScale = uiScale,
                                onUiScaleChange = { uiScale = it },
                            )

                            Text(
                                text = stringResource(R.string.quick_action_preview),
                                color = Morandi.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )

                            QuickActionsPreviewCard(
                                vm = vm,
                                actionIds = currentActionIds,
                                layoutMode = layoutMode,
                                showLabels = showLabels,
                                uiScale = uiScale,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // 右侧栏：已启用快捷操作列表与添加更多操作池 (宽度 58%)
                        Column(
                            modifier = Modifier
                                .weight(1.35f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(Theme.cornerShape(8.dp))
                                        .background(Morandi.panelHi)
                                        .padding(2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    listOf(
                                        "${stringResource(R.string.quick_action_active_list)} (${currentActionIds.size})",
                                        stringResource(R.string.quick_action_tab_advanced),
                                    ).forEachIndexed { tabIdx, label ->
                                        Box(
                                            modifier = Modifier
                                                .clip(Theme.cornerShape(6.dp))
                                                .background(if (wideActionPoolTab == tabIdx) Morandi.accent else Color.Transparent)
                                                .clickable { wideActionPoolTab = tabIdx }
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (wideActionPoolTab == tabIdx) Morandi.onAccent else Morandi.subText,
                                                fontSize = 11.5.sp,
                                                fontWeight = if (wideActionPoolTab == tabIdx) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        }
                                    }
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.quick_action_reset_default),
                                        color = Morandi.subText,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(6.dp))
                                            .background(Morandi.panelHi)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                resetDefaults()
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )

                                    if (wideActionPoolTab == 0 && availableBasicActions.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.quick_action_add_all),
                                            color = Morandi.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(Theme.cornerShape(6.dp))
                                                .background(Morandi.accent.copy(alpha = 0.12f))
                                                .clickable {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    addAllBasicActions()
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }

                            if (wideActionPoolTab == 0) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(currentActionIds, key = { _, id -> id }) { index, actionId ->
                                        ActiveActionRow(
                                            vm = vm,
                                            index = index,
                                            actionId = actionId,
                                            isFirst = index == 0,
                                            isLast = index == currentActionIds.size - 1,
                                            canRemove = currentActionIds.size > 1,
                                            onMoveUp = { moveUp(index) },
                                            onMoveDown = { moveDown(index) },
                                            onEditIcon = { editingIconActionId = actionId },
                                            onRemove = { removeAction(actionId) },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }

                                    if (availableBasicActions.isNotEmpty()) {
                                        item {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${stringResource(R.string.quick_action_available_list)} (${availableBasicActions.size})",
                                                color = Morandi.subText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(vertical = 4.dp),
                                            )
                                        }

                                        item {
                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                availableBasicActions.forEach { action ->
                                                    AvailableActionChip(
                                                        actionId = action.id,
                                                        onAdd = { addActionId(action.id) },
                                                    )
                                                }
                                                QuickActionCatalog.dynamicActions()
                                                    .filter { it.id !in currentActionIds }
                                                    .forEach { dyn ->
                                                        AvailableActionChip(
                                                            actionId = dyn.id,
                                                            onAdd = { addActionId(dyn.id) },
                                                        )
                                                    }
                                            }
                                        }
                                    }
                                }
                            } else {
                                AdvancedActionsBrowser(
                                    currentActionIds = currentActionIds,
                                    onAddActionId = ::addActionId,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                )
                            }
                        }
                    }
                } else {
                    // ---- 手机/窄屏分段 Tab 布局 ----
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(Theme.cornerShape(9.dp))
                            .background(Morandi.panelHi)
                            .padding(2.dp),
                    ) {
                        listOf(
                            "${stringResource(R.string.quick_action_tab_actions)} (${currentActionIds.size})",
                            stringResource(R.string.quick_action_tab_advanced),
                            stringResource(R.string.quick_action_tab_style),
                        ).forEachIndexed { tabIdx, label ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(Theme.cornerShape(7.dp))
                                    .background(if (selectedTab == tabIdx) Morandi.accent else Color.Transparent)
                                    .clickable { selectedTab = tabIdx },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selectedTab == tabIdx) Morandi.onAccent else Morandi.subText,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selectedTab == tabIdx) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    when (selectedTab) {
                        0 -> {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${stringResource(R.string.quick_action_active_list)} (${currentActionIds.size})",
                                        color = Morandi.text,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )

                                    Text(
                                        text = stringResource(R.string.quick_action_reset_default),
                                        color = Morandi.subText,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(6.dp))
                                            .background(Morandi.panelHi)
                                            .clickable { resetDefaults() }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }

                                Spacer(Modifier.height(8.dp))

                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(currentActionIds, key = { _, id -> id }) { index, actionId ->
                                        ActiveActionRow(
                                            vm = vm,
                                            index = index,
                                            actionId = actionId,
                                            isFirst = index == 0,
                                            isLast = index == currentActionIds.size - 1,
                                            canRemove = currentActionIds.size > 1,
                                            onMoveUp = { moveUp(index) },
                                            onMoveDown = { moveDown(index) },
                                            onEditIcon = { editingIconActionId = actionId },
                                            onRemove = { removeAction(actionId) },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }

                                    if (availableBasicActions.isNotEmpty()) {
                                        item {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${stringResource(R.string.quick_action_available_list)} (${availableBasicActions.size})",
                                                color = Morandi.subText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(vertical = 4.dp),
                                            )
                                        }

                                        item {
                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                availableBasicActions.forEach { action ->
                                                    AvailableActionChip(
                                                        actionId = action.id,
                                                        onAdd = { addActionId(action.id) },
                                                    )
                                                }
                                                QuickActionCatalog.dynamicActions()
                                                    .filter { it.id !in currentActionIds }
                                                    .forEach { dyn ->
                                                        AvailableActionChip(
                                                            actionId = dyn.id,
                                                            onAdd = { addActionId(dyn.id) },
                                                        )
                                                    }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            AdvancedActionsBrowser(
                                currentActionIds = currentActionIds,
                                onAddActionId = ::addActionId,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                        }
                        else -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                QuickActionsStyleSection(
                                    layoutMode = layoutMode,
                                    onLayoutModeChange = { layoutMode = it },
                                    showLabels = showLabels,
                                    onShowLabelsChange = { showLabels = it },
                                    uiScale = uiScale,
                                    onUiScaleChange = { uiScale = it },
                                )

                                Text(
                                    text = stringResource(R.string.quick_action_preview),
                                    color = Morandi.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )

                                QuickActionsPreviewCard(
                                    vm = vm,
                                    actionIds = currentActionIds,
                                    layoutMode = layoutMode,
                                    showLabels = showLabels,
                                    uiScale = uiScale,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ---- 3. 底部完成栏 ----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已启用 ${currentActionIds.size} 项快捷操作",
                        color = Morandi.subText,
                        fontSize = 12.sp,
                    )

                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(10.dp))
                            .background(Morandi.accent)
                            .clickable { saveAndDismiss() }
                            .padding(horizontal = 24.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.quick_action_done),
                            color = Morandi.onAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

    val targetEditId = editingIconActionId
    if (targetEditId != null) {
        val titleRes = QuickActionCatalog.resolveTitleRes(targetEditId)
        val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(targetEditId)?.title ?: targetEditId)
        CustomIconEditorDialog(
            targetKey = QuickActionCatalog.customIconKey(targetEditId),
            targetLabel = label,
            defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(targetEditId),
            vm = vm,
            onDismiss = { editingIconActionId = null },
        )
    }
}

@Composable
private fun AdvancedActionsBrowser(
    currentActionIds: List<String>,
    onAddActionId: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ShortcutCategory?>(null) }
    val allDefs = remember(selectedCategory) { QuickActionCatalog.advancedActionsFor(selectedCategory) }
    val query = searchQuery.trim().lowercase()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(Theme.cornerShape(9.dp))
                .background(Morandi.panelHi)
                .border(1.dp, Morandi.hairline, Theme.cornerShape(9.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (searchQuery.isEmpty()) {
                Text(
                    text = stringResource(R.string.quick_action_search_hint),
                    color = Morandi.subText,
                    fontSize = 12.sp,
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Morandi.text, fontSize = 12.5.sp),
                cursorBrush = SolidColor(Morandi.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val allSelected = selectedCategory == null
            Box(
                modifier = Modifier
                    .clip(Theme.cornerShape(8.dp))
                    .background(if (allSelected) Morandi.accent else Morandi.panelHi)
                    .clickable { selectedCategory = null }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(R.string.quick_action_all_categories),
                    color = if (allSelected) Morandi.onAccent else Morandi.subText,
                    fontSize = 11.sp,
                    fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            QuickActionCatalog.advancedCategories.forEach { cat ->
                val catSelected = selectedCategory == cat
                Box(
                    modifier = Modifier
                        .clip(Theme.cornerShape(8.dp))
                        .background(if (catSelected) Morandi.accent else Morandi.panelHi)
                        .clickable { selectedCategory = cat }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = stringResource(cat.titleRes),
                        color = if (catSelected) Morandi.onAccent else Morandi.subText,
                        fontSize = 11.sp,
                        fontWeight = if (catSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        val resolvedList = allDefs.map { def -> def to stringResource(def.nameRes) }
        val filtered = if (query.isEmpty()) {
            resolvedList
        } else {
            resolvedList.filter { (def, title) ->
                title.lowercase().contains(query) || def.id.lowercase().contains(query)
            }
        }
        val available = filtered.filter { (def, _) -> def.id !in currentActionIds }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(available.size, key = { idx -> available[idx].first.id }) { idx ->
                val (def, title) = available[idx]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(10.dp))
                        .background(Morandi.panelHi)
                        .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                        .clickable { onAddActionId(def.id) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = Morandi.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${stringResource(def.category.titleRes)} · ${stringResource(def.section.titleRes)}",
                            color = Morandi.subText,
                            fontSize = 10.5.sp,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_plus),
                        contentDescription = "Add",
                        tint = Morandi.accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/**
 * 实时效果缩略预览卡片
 */
@Composable
private fun QuickActionsPreviewCard(
    vm: PaintViewModel,
    actionIds: List<String>,
    layoutMode: QuickActionLayoutMode,
    showLabels: Boolean,
    uiScale: Float = 1.0f,
    modifier: Modifier = Modifier,
) {
    val corners = Theme.corners
    val windowShape = remember(layoutMode, corners) {
        when (layoutMode) {
            QuickActionLayoutMode.ROW, QuickActionLayoutMode.COLUMN -> corners.shape(16.dp)
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> corners.shape(14.dp)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(14.dp))
            .background(Morandi.panelHi)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(windowShape)
                .background(Morandi.panel)
                .padding((4f * uiScale).dp),
        ) {
            val previewGap = (3f * uiScale).dp
            when (layoutMode) {
                QuickActionLayoutMode.ROW -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(previewGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        actionIds.take(6).forEach { actionId ->
                            MiniActionItem(vm, actionId, showLabels, uiScale)
                        }
                        if (actionIds.size > 6) {
                            Text(
                                text = "+${actionIds.size - 6}",
                                color = Morandi.subText,
                                fontSize = (9f * uiScale).sp,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
                QuickActionLayoutMode.COLUMN -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(previewGap),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        actionIds.take(5).forEach { actionId ->
                            MiniActionItem(vm, actionId, showLabels, uiScale)
                        }
                        if (actionIds.size > 5) {
                            Text(
                                text = "+${actionIds.size - 5}",
                                color = Morandi.subText,
                                fontSize = (9f * uiScale).sp,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
                QuickActionLayoutMode.GRID_2 -> {
                    val chunks = actionIds.take(6).chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(previewGap)) {
                        chunks.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(previewGap)) {
                                row.forEach { actionId ->
                                    MiniActionItem(vm, actionId, showLabels, uiScale)
                                }
                            }
                        }
                    }
                }
                QuickActionLayoutMode.GRID_3 -> {
                    val chunks = actionIds.take(6).chunked(3)
                    Column(verticalArrangement = Arrangement.spacedBy(previewGap)) {
                        chunks.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(previewGap)) {
                                row.forEach { actionId ->
                                    MiniActionItem(vm, actionId, showLabels, uiScale)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniActionItem(
    vm: PaintViewModel,
    actionId: String,
    showLabel: Boolean,
    uiScale: Float = 1.0f,
) {
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]
    if (showLabel) {
        Row(
            modifier = Modifier
                .clip(Theme.cornerShape((5f * uiScale).dp))
                .background(Morandi.panelHi)
                .padding(horizontal = (4f * uiScale).dp, vertical = (2f * uiScale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((3f * uiScale).dp),
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = label,
                customIcon = customIcon,
                tint = Morandi.text,
                size = (11f * uiScale).dp,
                contentDescription = label,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
            Text(
                text = label,
                color = Morandi.text,
                fontSize = (8f * uiScale).sp,
                maxLines = 1,
            )
        }
    } else {
        Box(
            modifier = Modifier
                .size((24f * uiScale).dp)
                .clip(Theme.cornerShape((6f * uiScale).dp))
                .background(Morandi.panelHi),
            contentAlignment = Alignment.Center,
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = label,
                customIcon = customIcon,
                tint = Morandi.text,
                size = (13f * uiScale).dp,
                contentDescription = label,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
        }
    }
}

/**
 * 样式设置卡片 (排布模式选择器 + 标签开关)
 */
@Composable
private fun QuickActionsStyleSection(
    layoutMode: QuickActionLayoutMode,
    onLayoutModeChange: (QuickActionLayoutMode) -> Unit,
    showLabels: Boolean,
    onShowLabelsChange: (Boolean) -> Unit,
    uiScale: Float,
    onUiScaleChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.quick_action_layout_title),
            color = Morandi.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )

        // 4 档排布模式：两列并排，整齐紧凑
        val chunks = QuickActionLayoutMode.entries.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            chunks.forEach { rowModes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowModes.forEach { mode ->
                        val isSelected = layoutMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(Theme.cornerShape(8.dp))
                                .background(if (isSelected) Morandi.accent else Morandi.panelHi)
                                .border(
                                    1.dp,
                                    if (isSelected) Morandi.accent else Morandi.hairline,
                                    Theme.cornerShape(8.dp),
                                )
                                .clickable { onLayoutModeChange(mode) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(mode.labelRes),
                                color = if (isSelected) Morandi.onAccent else Morandi.subText,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        // 显示文字标签切换（使用 Morandi.bg 底色保证 ReSwitch 未开启轨道有清晰对比度）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(10.dp))
                .background(Morandi.bg.copy(alpha = 0.45f))
                .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                .clickable { onShowLabelsChange(!showLabels) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.quick_action_show_labels),
                color = Morandi.text,
                fontSize = 12.sp,
            )
            ReSwitch(
                checked = showLabels,
                onChecked = onShowLabelsChange,
            )
        }

        // 快捷操作面板独立 UI 缩放滑块
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(10.dp))
                .background(Morandi.bg.copy(alpha = 0.45f))
                .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.quick_action_ui_scale),
                    color = Morandi.text,
                    fontSize = 12.sp,
                )
                Text(
                    text = "${(uiScale * 100).toInt()}%",
                    color = Morandi.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            ReSlider(
                value = uiScale,
                onValue = { onUiScaleChange(it.coerceIn(0.7f, 1.35f)) },
                valueRange = 0.7f..1.35f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ActiveActionRow(
    vm: PaintViewModel,
    index: Int,
    actionId: String,
    isFirst: Boolean,
    isLast: Boolean,
    canRemove: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEditIcon: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(10.dp))
            .background(Morandi.panelHi)
            .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // 左侧：序号角标 + 图标(点击可编辑) + 操作名称
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Morandi.panel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${index + 1}",
                    color = Morandi.subText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(Theme.cornerShape(7.dp))
                    .background(Morandi.panel)
                    .clickable { onEditIcon() },
                contentAlignment = Alignment.Center,
            ) {
                CustomIconGlyph(
                    defaultIconRes = defaultIconRes,
                    fallbackLabel = label,
                    customIcon = customIcon,
                    tint = Morandi.accent,
                    size = 16.dp,
                    contentDescription = label,
                    resolveFile = { vm.resolveCustomToolIconFile(it) },
                )
            }

            Text(
                text = label,
                color = Morandi.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }

        // 右侧：编辑图标、上移、下移与移除按钮
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(Morandi.panel)
                    .clickable { onEditIcon() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_palette),
                    contentDescription = stringResource(R.string.quick_action_edit_icon),
                    tint = Morandi.subText,
                    modifier = Modifier.size(13.dp),
                )
            }
            // 上移
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (!isFirst) Morandi.panel else Color.Transparent)
                    .clickable(enabled = !isFirst) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveUp()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_up),
                    contentDescription = "Move Up",
                    tint = if (!isFirst) Morandi.text else Morandi.subText.copy(alpha = 0.25f),
                    modifier = Modifier.size(14.dp),
                )
            }

            // 下移
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (!isLast) Morandi.panel else Color.Transparent)
                    .clickable(enabled = !isLast) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveDown()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_down),
                    contentDescription = "Move Down",
                    tint = if (!isLast) Morandi.text else Morandi.subText.copy(alpha = 0.25f),
                    modifier = Modifier.size(14.dp),
                )
            }

            Spacer(Modifier.width(3.dp))

            // 移除 (至少保留 1 项)
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (canRemove) Morandi.panel else Color.Transparent)
                    .clickable(enabled = canRemove) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRemove()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_trash),
                    contentDescription = "Remove",
                    tint = if (canRemove) Color(0xFFE57373) else Morandi.subText.copy(alpha = 0.25f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun AvailableActionChip(
    actionId: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val iconRes = QuickActionCatalog.resolveDefaultIconRes(actionId) ?: R.drawable.ic_shortcut

    Row(
        modifier = modifier
            .clip(Theme.cornerShape(8.dp))
            .background(Morandi.panelHi)
            .border(1.dp, Morandi.hairline, Theme.cornerShape(8.dp))
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onAdd()
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Morandi.subText,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = Morandi.text,
            fontSize = 11.sp,
        )
        Icon(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = "Add",
            tint = Morandi.accent,
            modifier = Modifier.size(12.dp),
        )
    }
}

/**
 * 格式化快捷操作触发时的微型 Toast 提示文案与图标
 */
private fun getActionToastInfo(
    action: QuickAction,
    vm: PaintViewModel,
    context: android.content.Context,
): Pair<String, Int> {
    val text = when (action) {
        QuickAction.LOCK_VIEW -> {
            if (!vm.isViewTransformLocked) context.getString(R.string.toast_view_locked)
            else context.getString(R.string.toast_view_unlocked)
        }
        QuickAction.TOGGLE_ERASER -> {
            if (vm.currentToolId == "eraser") context.getString(R.string.tool_brush)
            else context.getString(R.string.tool_eraser)
        }
        QuickAction.ERASER_MODE -> {
            if (vm.currentToolId != "brush") {
                context.getString(R.string.toast_eraser_mode_require_brush)
            } else if (!vm.isEraserMode) {
                context.getString(R.string.toast_eraser_mode_on)
            } else {
                context.getString(R.string.toast_eraser_mode_off)
            }
        }
        QuickAction.FLIP_H -> {
            if (!vm.viewFlipX) context.getString(R.string.toast_view_flip_h_on)
            else context.getString(R.string.toast_view_flip_h_off)
        }
        QuickAction.FLIP_V -> {
            if (!vm.viewFlipY) context.getString(R.string.toast_view_flip_v_on)
            else context.getString(R.string.toast_view_flip_v_off)
        }
        QuickAction.BRUSH_SIZE_INC -> {
            val newSize = (vm.brushSize * 1.25).coerceAtMost(vm.effectiveBrushMaxSize)
            "${context.getString(R.string.quick_action_brush_size_inc)} (${newSize.toInt()}px)"
        }
        QuickAction.BRUSH_SIZE_DEC -> {
            val minL = vm.brushMinSizeLimit.coerceAtLeast(0.5)
            val newSize = (vm.brushSize / 1.25).coerceAtLeast(minL)
            "${context.getString(R.string.quick_action_brush_size_dec)} (${newSize.toInt()}px)"
        }
        QuickAction.ALPHA_LOCK -> {
            val layer = vm.layers.firstOrNull { it.index == vm.currentLayerIndex }
            if (layer?.alphaLocked == true) "已解除透明度锁定"
            else "已锁定透明度"
        }
        QuickAction.DISABLE_TOUCH -> {
            if (!vm.isCanvasTouchDisabled) context.getString(R.string.toast_canvas_touch_disabled)
            else context.getString(R.string.toast_canvas_touch_enabled)
        }
        else -> context.getString(action.titleRes)
    }
    return text to action.iconRes
}
