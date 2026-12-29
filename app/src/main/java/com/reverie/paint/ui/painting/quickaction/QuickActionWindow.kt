/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickaction

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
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
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.brushMinSizeLimit
import com.reverie.paint.core.brushSize
import com.reverie.paint.core.clampQuickWindowsToSafeArea
import com.reverie.paint.core.effectiveBrushMaxSize
import com.reverie.paint.core.isCurrentLayerText
import com.reverie.paint.core.executeQuickActionById
import com.reverie.paint.core.isCurrentLayerAlphaLocked
import com.reverie.paint.core.persistQuickActionsState
import com.reverie.paint.core.reapplyQuickActionAnchor
import com.reverie.paint.core.resolveCustomToolIconFile
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.QuickActionLayoutMode
import com.reverie.paint.model.QuickActionScrollSpec
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.iconRes
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.model.resolveCollapseTransitionOrigin
import com.reverie.paint.model.titleRes
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import top.reverienook.revo.ui.pressScale

private data class QuickActionCollapseTransition(
    val originX: Float,
    val originY: Float,
    val oldW: Float,
    val oldH: Float,
    val mode: FloatingCollapseAnchorMode,
)

/**
 * 悬浮快捷操作小窗 (QuickActionWindow)
 * 1. 横向/纵向单排胶囊（对齐快捷笔刷交互，超限数量可滚动）与 2/3 列可滚动网格
 * 2. 自由拖动、贴边防出界，展开态极限精简，配置入口收拢至折叠态微胶囊
 * 3. 一键折叠收缩为半透明悬浮微胶囊并锚定在抓握条位置
 * 4. 高斯毛玻璃背景与透明度
 */
@Composable
fun QuickActionWindow(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.94f,
    onClose: () -> Unit,
    embedded: Boolean = false,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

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
        // 清空由图层操作按实际执行结果提示，避免预览期间被拦截仍提示清空。
        if (QuickActionCatalog.isClearLayer(actionId)) {
            actionToastText = null
            vm.executeQuickActionById(actionId)
            return
        }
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
    var isDragging by remember { mutableStateOf(false) }
    var collapseTransition by remember { mutableStateOf<QuickActionCollapseTransition?>(null) }
    val transitionScratch = remember { WindowOrigin() }

    LaunchedEffect(vm.floatingHostWidthPx, vm.floatingHostHeightPx) {
        collapseTransition = null
    }

    val config = vm.quickActionsConfig
    val isCollapsed = vm.quickActionCollapsed
    val layoutMode = config.layoutMode
    val uiScale = config.uiScale.coerceIn(0.7f, 1.35f)
    val activeActions = config.actionIds
    if (embedded) {
        com.reverie.paint.ui.painting.workspace.StudioQuickGrid(
            count = activeActions.size,
            cell = ((if (config.showLabels) 52f else 38f) * uiScale).dp,
            editLabel = stringResource(R.string.quick_action_edit),
            onEdit = { showEditDialog = true },
            feedback = actionToastText,
        ) { index ->
            val id = activeActions[index]
            QuickActionButton(vm, id, config.showLabels, uiScale) { onTriggerAction(id) }
        }
        if (showEditDialog) QuickActionsEditDialog(vm, onDismiss = {
            showEditDialog = false
            vm.persistQuickActionsState()
        })
        return
    }

    val hostWidthDp = remember(vm.floatingHostWidthPx, configuration.screenWidthDp, density) {
        if (vm.floatingHostWidthPx > 0f) vm.floatingHostWidthPx / density.density
        else configuration.screenWidthDp.toFloat()
    }
    val hostHeightDp = remember(vm.floatingHostHeightPx, configuration.screenHeightDp, density) {
        if (vm.floatingHostHeightPx > 0f) vm.floatingHostHeightPx / density.density
        else configuration.screenHeightDp.toFloat()
    }
    val maxListLengthDp = remember(
        config.maxVisibleCount,
        layoutMode,
        config.showLabels,
        uiScale,
        hostWidthDp,
        hostHeightDp,
    ) {
        QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = config.maxVisibleCount,
            layoutMode = layoutMode,
            showLabels = config.showLabels,
            uiScale = uiScale,
            hostWidthDp = hostWidthDp,
            hostHeightDp = hostHeightDp,
        ).dp
    }

    val defaultW = with(density) {
        if (isCollapsed) 106.dp.toPx()
        else when (layoutMode) {
            QuickActionLayoutMode.COLUMN -> (52f * uiScale).dp.toPx()
            QuickActionLayoutMode.ROW -> (240f * uiScale).dp.toPx()
            QuickActionLayoutMode.GRID_2 -> 110.dp.toPx()
            QuickActionLayoutMode.GRID_3 -> 160.dp.toPx()
        }
    }
    val defaultH = with(density) {
        if (isCollapsed) 42.dp.toPx()
        else when (layoutMode) {
            QuickActionLayoutMode.COLUMN -> 280.dp.toPx()
            QuickActionLayoutMode.ROW -> (48f * uiScale).dp.toPx()
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> 160.dp.toPx()
        }
    }

    LaunchedEffect(isCollapsed, windowSize) {
        if (collapseTransition != null && windowSize != IntSize.Zero) {
            kotlinx.coroutines.delay(220)
            collapseTransition = null
            vm.persistQuickActionsState(updateAnchor = true)
        }
    }

    fun toggleCollapsed(nextCollapsed: Boolean) {
        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
        if (isFloatingWindowUnpositioned(vm.quickActionWindowX, vm.quickActionWindowY)) {
            vm.quickActionWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
            vm.quickActionWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
        }
        val mode = when (layoutMode) {
            QuickActionLayoutMode.ROW -> FloatingCollapseAnchorMode.LEFT_GRIP
            QuickActionLayoutMode.COLUMN -> FloatingCollapseAnchorMode.TOP_GRIP
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> FloatingCollapseAnchorMode.TOP_LEFT
        }
        collapseTransition = QuickActionCollapseTransition(
            originX = vm.quickActionWindowX,
            originY = vm.quickActionWindowY,
            oldW = curW,
            oldH = curH,
            mode = mode,
        )
        vm.quickActionCollapsed = nextCollapsed
        vm.persistQuickActionsState(updateAnchor = false)
    }

    fun Modifier.quickActionDragHandle(): Modifier = this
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
                    isDragging = true
                    collapseTransition = null
                    if (isFloatingWindowUnpositioned(vm.quickActionWindowX, vm.quickActionWindowY)) {
                        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
                        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
                        vm.quickActionWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
                        vm.quickActionWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
                    }
                },
                onDragEnd = {
                    isDragging = false
                    vm.persistQuickActionsState(updateAnchor = true)
                },
                onDragCancel = {
                    isDragging = false
                    vm.persistQuickActionsState(updateAnchor = true)
                },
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

    val corners = Theme.corners
    val windowShape = remember(isCollapsed, layoutMode, corners) {
        if (isCollapsed) corners.shape(22.dp) else corners.shape(20.dp)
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
            },
    ) {
        // ---- 悬浮窗实体 ----
        Box(
            modifier = Modifier
                .reportUiSlot(vm, UiPanelSlot.QUICK_ACTION)
                .onSizeChanged { size ->
                    windowSize = size
                    vm.quickActionWindowWidth = size.width.toFloat()
                    vm.quickActionWindowHeight = size.height.toFloat()
                    if (!isDragging) {
                        val transition = collapseTransition
                        if (transition != null) {
                            val hostW = vm.floatingHostWidthPx.takeIf { it > 0f } ?: screenWidthPx
                            val hostH = vm.floatingHostHeightPx.takeIf { it > 0f } ?: screenHeightPx
                            resolveCollapseTransitionOrigin(
                                originX = transition.originX,
                                originY = transition.originY,
                                oldW = transition.oldW,
                                oldH = transition.oldH,
                                newW = size.width.toFloat(),
                                newH = size.height.toFloat(),
                                parentW = hostW,
                                parentH = hostH,
                                edgeSnapThresholdPx = 64f * density.density,
                                mode = transition.mode,
                                out = transitionScratch,
                            )
                            vm.quickActionWindowX = transitionScratch.x
                            vm.quickActionWindowY = transitionScratch.y
                        } else {
                            vm.reapplyQuickActionAnchor(density.density)
                        }
                    }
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
                .onGloballyPositioned { windowCoords = it },
        ) {
            if (isCollapsed) {
                DisposableEffect(Unit) {
                    onDispose { vm.quickActionGrip.clear() }
                }
                // ---- 折叠微缩态 (展开 / 设置 / 关闭) ----
                Row(
                    modifier = Modifier
                        .wrapContentSize()
                        .quickActionDragHandle()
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
                                toggleCollapsed(false)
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

                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Morandi.panelHi.copy(alpha = 0.72f))
                            .clickable { showEditDialog = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = stringResource(R.string.quick_action_edit),
                            tint = Morandi.subText,
                            modifier = Modifier.size(14.dp),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(22.dp)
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
                DisposableEffect(Unit) {
                    onDispose { vm.quickActionGrip.clear() }
                }
                val itemGap = (4f * uiScale).dp
                when (layoutMode) {
                    QuickActionLayoutMode.ROW -> {
                        // ---- 横向单行极简胶囊模式 (左侧握把兼一键折叠, 右侧按设定数量横向滚动) ----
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
                            Box(
                                modifier = Modifier
                                    .width((DragGripSpec.QUICK_BRUSH_SIDE_WIDTH_DP * uiScale).dp)
                                    .height((DragGripSpec.QUICK_BRUSH_SIDE_HEIGHT_DP * uiScale).dp)
                                    .quickActionDragHandle()
                                    .clickable { toggleCollapsed(true) }
                                    .padding(horizontal = (2f * uiScale).dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width((3.5f * uiScale).dp)
                                        .height((16f * uiScale).dp)
                                        .clip(Theme.cornerShape(2.dp))
                                        .background(Morandi.subText.copy(alpha = 0.5f)),
                                )
                            }

                            LazyRow(
                                modifier = Modifier.widthIn(max = maxListLengthDp),
                                horizontalArrangement = Arrangement.spacedBy(itemGap),
                                verticalAlignment = Alignment.CenterVertically,
                                contentPadding = PaddingValues(horizontal = (2f * uiScale).dp),
                            ) {
                                items(activeActions, key = { it }) { actionId ->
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

                    QuickActionLayoutMode.COLUMN -> {
                        // ---- 纵向单列极简胶囊模式 (顶部握把兼一键折叠, 中部按设定数量可滚动) ----
                        Column(
                            modifier = Modifier
                                .wrapContentSize()
                                .padding(horizontal = (5f * uiScale).dp, vertical = (6f * uiScale).dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy((5f * uiScale).dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width((DragGripSpec.QUICK_BRUSH_TOP_WIDTH_DP * uiScale).dp)
                                    .height((DragGripSpec.QUICK_BRUSH_TOP_HEIGHT_DP * uiScale).dp)
                                    .quickActionDragHandle()
                                    .clickable { toggleCollapsed(true) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width((18f * uiScale).dp)
                                        .height((3.5f * uiScale).dp)
                                        .clip(Theme.cornerShape(2.dp))
                                        .background(Morandi.subText.copy(alpha = 0.5f)),
                                )
                            }

                            LazyColumn(
                                modifier = Modifier.heightIn(max = maxListLengthDp),
                                verticalArrangement = Arrangement.spacedBy(itemGap),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                contentPadding = PaddingValues(vertical = (2f * uiScale).dp),
                            ) {
                                items(activeActions, key = { it }) { actionId ->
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

                    QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> {
                        // ---- 2 列 / 3 列网格模式 (固定顶栏 + 屏幕安全高度可滚动网格) ----
                        val cols = if (layoutMode == QuickActionLayoutMode.GRID_2) 2 else 3
                        val btnWidth = if (config.showLabels) 52f else 38f
                        val headerWidth = (cols * btnWidth + (cols - 1) * 4f).dp * uiScale
                        val chunks = remember(activeActions, cols) { activeActions.chunked(cols) }

                        Column(
                            modifier = Modifier
                                .wrapContentSize()
                                .padding((6f * uiScale).dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(
                                modifier = Modifier
                                    .widthIn(min = headerWidth)
                                    .height((DragGripSpec.QUICK_ACTION_TOP_BAR_HEIGHT_DP * uiScale).dp)
                                    .quickActionDragHandle(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy((4f * uiScale).dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size((20f * uiScale).dp)
                                            .clip(CircleShape)
                                            .clickable { toggleCollapsed(true) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width((10f * uiScale).dp)
                                                .height((2.5f * uiScale).dp)
                                                .clip(Theme.cornerShape(1.dp))
                                                .background(Morandi.subText),
                                        )
                                    }

                                    Text(
                                        text = stringResource(R.string.quick_action_window_title),
                                        color = Morandi.subText,
                                        fontSize = (11f * uiScale).sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }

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

                            Spacer(Modifier.height((6f * uiScale).dp))

                            LazyColumn(
                                modifier = Modifier.heightIn(max = maxListLengthDp),
                                verticalArrangement = Arrangement.spacedBy(itemGap),
                            ) {
                                itemsIndexed(chunks, key = { idx, row -> "${idx}_${row.firstOrNull().orEmpty()}" }) { _, rowActions ->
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

        // ---- 就近微型 Toast 提示 ----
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
            },
        ) {
            AnimatedVisibility(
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
 * 格式化快捷操作触发时的微型 Toast 提示文案与图标
 */
private fun getActionToastInfo(
    action: QuickAction,
    vm: PaintViewModel,
    context: android.content.Context,
): Pair<String, Int> {
    if (vm.isCurrentLayerText) {
        when (action) {
            QuickAction.TOGGLE_ERASER,
            QuickAction.ERASER_MODE,
            QuickAction.LAST_TOOL,
            QuickAction.PICK_COLOR,
            QuickAction.PAN,
            -> return context.getString(R.string.canvas_toast_text_tool_locked) to R.drawable.ic_text
            QuickAction.ALPHA_LOCK ->
                return context.getString(R.string.toast_text_layer_unsupported_op) to R.drawable.ic_text
            else -> Unit
        }
    }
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
            if (layer?.alphaLocked == true) context.getString(R.string.quick_action_alpha_unlocked)
            else context.getString(R.string.quick_action_alpha_locked)
        }
        QuickAction.DISABLE_TOUCH -> {
            if (!vm.isCanvasTouchDisabled) context.getString(R.string.toast_canvas_touch_disabled)
            else context.getString(R.string.toast_canvas_touch_enabled)
        }
        else -> context.getString(action.titleRes)
    }
    return text to action.iconRes
}
