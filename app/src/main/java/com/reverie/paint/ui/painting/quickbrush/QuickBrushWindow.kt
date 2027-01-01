/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickbrush

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.UI_CMD_OPEN_BRUSH_PANEL
import com.reverie.paint.core.applyTool
import com.reverie.paint.core.clampQuickWindowsToSafeArea
import com.reverie.paint.core.getOrderedFavoriteBrushes
import com.reverie.paint.core.persistQuickBrushState
import com.reverie.paint.core.reapplyQuickBrushAnchor
import com.reverie.paint.core.requestUiCommand
import com.reverie.paint.core.selectBrushPreset
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.QuickActionLayoutMode
import com.reverie.paint.model.QuickActionScrollSpec
import com.reverie.paint.model.Tool
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.model.resolveCollapseTransitionOrigin
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.transition.reorderableRowMotion
import com.reverie.paint.ui.painting.FloatingPillCollapseTransition
import com.reverie.paint.ui.painting.FloatingQuickFeedback
import com.reverie.paint.ui.painting.OnFloatingPanelSettled
import com.reverie.paint.ui.painting.brush.BrushSelection
import com.reverie.paint.ui.painting.brush.brushCategoryDisplayName
import com.reverie.paint.ui.painting.brush.collapsedBrushAnchor
import com.reverie.paint.ui.painting.brush.rememberPresetThumb
import com.reverie.paint.ui.painting.brush.revealBrush
import com.reverie.paint.ui.painting.floatingPanelTransition
import com.reverie.paint.ui.painting.rememberQuickFeedback
import com.reverie.paint.ui.painting.workspace.StudioBrushStrip
import com.reverie.paint.ui.painting.workspace.StudioQuickGrid
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

private val FavoriteCell = 38.dp
private val FavoriteGap = 4.dp
private val FavoriteInset = 2.dp

/**
 * 悬浮快捷笔刷胶囊小窗 (QuickBrushWindow)
 * 1. 极简单行/单列胶囊模式，显示常用画笔缩略图（超限数量可滚动）
 * 2. 自由拖动、贴边防出界，展开态极限精简，配置入口收拢至折叠态微胶囊
 * 3. 一键折叠收缩为半透明悬浮微胶囊并锚定在抓握条位置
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
    embedded: Boolean = false,
    stripVertical: Boolean? = null,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var showManageDialog by remember { mutableStateOf(false) }

    val toast = rememberQuickFeedback(1200)

    var windowSize by remember { mutableStateOf(IntSize.Zero) }
    var windowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    var collapseTransition by remember { mutableStateOf<FloatingPillCollapseTransition?>(null) }
    val transitionScratch = remember { WindowOrigin() }

    LaunchedEffect(vm.floatingHostWidthPx, vm.floatingHostHeightPx) {
        collapseTransition = null
    }

    val isCollapsed = vm.quickBrushCollapsed
    val isVertical = vm.quickBrushOrientation == "vertical"
    val uiScale = if (embedded) 1f else vm.quickBrushUiScale.coerceIn(0.7f, 1.35f)
    val favoritePresets = remember(vm.brushPresets, vm.favoriteBrushIds, vm.quickBrushOrder) {
        vm.getOrderedFavoriteBrushes()
    }
    val selected = if (vm.currentToolId == Tool.BRUSH.id) {
        favoritePresets.indexOfFirst { it.index == vm.brushPresetIndex }
    } else -1

    fun feedback(message: String) {
        if (embedded && stripVertical != null) vm.showActionToast(message, R.drawable.ic_brush)
        else toast.show(message, R.drawable.ic_brush_quick)
    }
    if (embedded) {
        RevoFlightHost(Modifier.fillMaxSize().clipToBounds()) {
            val host = this
            val item: @Composable (Int) -> Unit = { index ->
                QuickBrushItem(vm, favoritePresets[index], host, uiScale, ::feedback)
            }
            if (stripVertical != null) {
                val strip = rememberLazyListState()
                LaunchedEffect(selected, stripVertical) { strip.revealBrush(selected) }
                StudioBrushStrip(
                    vertical = stripVertical,
                    state = strip,
                    count = favoritePresets.size,
                    itemKey = { favoritePresets[it].id },
                    openBrush = { vm.requestUiCommand(UI_CMD_OPEN_BRUSH_PANEL) },
                    onEdit = { showManageDialog = true },
                    content = item,
                )
            } else {
                val grid = rememberLazyGridState()
                LaunchedEffect(selected) { grid.revealBrush(selected) }
                StudioQuickGrid(
                    state = grid,
                    count = favoritePresets.size, cell = FavoriteCell * uiScale,
                    editLabel = stringResource(R.string.quick_brush_manage_title),
                    onEdit = { showManageDialog = true },
                    feedback = toast.label.takeIf { toast.visible },
                    itemKey = { favoritePresets[it].id },
                    content = item,
                )
            }
        }
        if (showManageDialog) QuickBrushManageDialog(vm, embedded = true, onDismiss = { showManageDialog = false })
        return
    }

    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    val hostWidthDp = remember(vm.floatingHostWidthPx, configuration.screenWidthDp, density) {
        if (vm.floatingHostWidthPx > 0f) vm.floatingHostWidthPx / density.density
        else configuration.screenWidthDp.toFloat()
    }
    val hostHeightDp = remember(vm.floatingHostHeightPx, configuration.screenHeightDp, density) {
        if (vm.floatingHostHeightPx > 0f) vm.floatingHostHeightPx / density.density
        else configuration.screenHeightDp.toFloat()
    }
    val maxListLengthDp = remember(vm.quickBrushMaxLength, isVertical, uiScale, hostWidthDp, hostHeightDp) {
        QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = vm.quickBrushMaxLength,
            layoutMode = if (isVertical) QuickActionLayoutMode.COLUMN else QuickActionLayoutMode.ROW,
            showLabels = false,
            uiScale = uiScale,
            hostWidthDp = hostWidthDp,
            hostHeightDp = hostHeightDp,
        ).dp
    }

    val defaultW = with(density) {
        if (isCollapsed) 106.dp.toPx()
        else if (isVertical) (48f * uiScale).dp.toPx()
        else (240f * uiScale).dp.toPx()
    }
    val defaultH = with(density) {
        if (isCollapsed) 42.dp.toPx()
        else if (isVertical) (260f * uiScale).dp.toPx()
        else (48f * uiScale).dp.toPx()
    }

    OnFloatingPanelSettled(collapseTransition, windowSize) {
        collapseTransition = null
        vm.persistQuickBrushState(updateAnchor = true)
    }

    fun toggleCollapsed(nextCollapsed: Boolean) {
        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
        if (isFloatingWindowUnpositioned(vm.quickBrushWindowX, vm.quickBrushWindowY)) {
            vm.quickBrushWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
            vm.quickBrushWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
        }
        val mode = if (isVertical) FloatingCollapseAnchorMode.TOP_GRIP else FloatingCollapseAnchorMode.LEFT_GRIP
        collapseTransition = FloatingPillCollapseTransition(
            originX = vm.quickBrushWindowX,
            originY = vm.quickBrushWindowY,
            oldW = curW,
            oldH = curH,
            mode = mode,
        )
        vm.quickBrushCollapsed = nextCollapsed
        vm.persistQuickBrushState(updateAnchor = false)
    }

    fun Modifier.quickBrushDragHandle(active: Boolean): Modifier = if (!active) this else this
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
                    collapseTransition = null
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

    val stripState = rememberLazyListState()
    val currentFavorite = favoritePresets.getOrNull(selected)
    // 折叠本身不触发定位，保留手动浏览的位置。收起时换笔则在下一次布局前准备好目标。
    LaunchedEffect(currentFavorite?.id, selected, isVertical, maxListLengthDp, uiScale, density) {
        if (selected < 0) return@LaunchedEffect
        if (vm.quickBrushCollapsed) {
            val target = with(density) {
                collapsedBrushAnchor(
                    selected, stripState.firstVisibleItemIndex, stripState.firstVisibleItemScrollOffset,
                    (FavoriteCell * uiScale).roundToPx(), (FavoriteGap * uiScale).roundToPx(),
                    maxListLengthDp.roundToPx() - 2 * (FavoriteInset * uiScale).roundToPx(),
                )
            }
            if (target != null) stripState.requestScrollToItem(target.index, target.offset)
        } else stripState.revealBrush(selected)
    }
    DisposableEffect(vm) {
        onDispose { vm.quickBrushGrip.clear() }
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
        // 飞行图层放在避让层内，画布落笔时图标和胶囊一起避让。
        RevoFlightHost(
            modifier = Modifier
                .reportUiSlot(vm, UiPanelSlot.QUICK_BRUSH)
                .onSizeChanged { size ->
                    windowSize = size
                    vm.quickBrushWindowWidth = size.width.toFloat()
                    vm.quickBrushWindowHeight = size.height.toFloat()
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
                            vm.quickBrushWindowX = transitionScratch.x
                            vm.quickBrushWindowY = transitionScratch.y
                        } else {
                            vm.reapplyQuickBrushAnchor(density.density)
                        }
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
                .onGloballyPositioned { windowCoords = it }
        ) {
            val window = this
            AnimatedContent(
                targetState = isCollapsed,
                transitionSpec = { floatingPanelTransition() },
                contentAlignment = if (isVertical) Alignment.TopStart else Alignment.CenterStart,
                label = "quickBrushCollapse",
            ) { collapsed ->
                val current = collapsed == isCollapsed
                if (!Motion.enabled && !current) return@AnimatedContent
                if (collapsed) {
                    // ---- 折叠微缩态 (展开 / 设置 / 关闭) ----
                    Row(
                        modifier = Modifier
                            .wrapContentSize()
                            .quickBrushDragHandle(current)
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
                                    enabled = current,
                                    interactionSource = expandSource,
                                    indication = null,
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    toggleCollapsed(false)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            window.CollapsedBrushIcon(currentFavorite, stripState, active = current)
                        }

                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Morandi.panelHi.copy(alpha = 0.72f))
                                .clickable(enabled = current) { showManageDialog = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = stringResource(R.string.quick_brush_manage_title),
                                tint = Morandi.subText,
                                modifier = Modifier.size(14.dp),
                            )
                        }

                        // 关闭按钮
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable(enabled = current) { onClose() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_x),
                                contentDescription = stringResource(R.string.common_close),
                                tint = Morandi.subText,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                } else {
                    // ---- 展开完整态 ----
                    if (isVertical) {
                        // ---- 垂直单列极简胶囊模式 (与快捷动作面板对齐内边距，顶部握把兼折叠) ----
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
                                    .width((DragGripSpec.QUICK_BRUSH_TOP_WIDTH_DP * uiScale).dp)
                                    .height((DragGripSpec.QUICK_BRUSH_TOP_HEIGHT_DP * uiScale).dp)
                                    .quickBrushDragHandle(current)
                                    .clickable(enabled = current) { toggleCollapsed(true) },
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

                            // 笔刷列表或空状态
                            if (favoritePresets.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(FavoriteCell * uiScale)
                                        .clip(Theme.cornerShape((10f * uiScale).dp))
                                        .background(Morandi.accent.copy(alpha = 0.12f))
                                        .clickable(enabled = current) { showManageDialog = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_star),
                                        contentDescription = stringResource(R.string.quick_brush_empty),
                                        tint = Morandi.accent,
                                        modifier = Modifier.size((18f * uiScale).dp),
                                    )
                                }
                            } else {
                                window.QuickBrushFavorites(
                                    vm, favoritePresets, isVertical, uiScale, maxListLengthDp, stripState, ::feedback,
                                )
                            }
                        }
                    } else {
                        // ---- 水平横向极简胶囊模式 (与快捷动作面板对齐内边距，左侧握把兼折叠) ----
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
                            // 独立拖拽手柄（点击即折叠）
                            Box(
                                modifier = Modifier
                                    .width((DragGripSpec.QUICK_BRUSH_SIDE_WIDTH_DP * uiScale).dp)
                                    .height((DragGripSpec.QUICK_BRUSH_SIDE_HEIGHT_DP * uiScale).dp)
                                    .quickBrushDragHandle(current)
                                    .clickable(enabled = current) { toggleCollapsed(true) }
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

                            // 笔刷横向排列或空状态
                            if (favoritePresets.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .clip(Theme.cornerShape((10f * uiScale).dp))
                                        .background(Morandi.accent.copy(alpha = 0.12f))
                                        .clickable(enabled = current) { showManageDialog = true }
                                        .padding(horizontal = (10f * uiScale).dp, vertical = (6f * uiScale).dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy((4f * uiScale).dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_star),
                                        contentDescription = null,
                                        tint = Morandi.accent,
                                        modifier = Modifier.size((14f * uiScale).dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.quick_brush_empty),
                                        color = Morandi.accent,
                                        fontSize = (12f * uiScale).sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            } else {
                                window.QuickBrushFavorites(
                                    vm, favoritePresets, isVertical, uiScale, maxListLengthDp, stripState, ::feedback,
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingQuickFeedback(
            feedback = toast,
            vertical = isVertical,
            host = DpSize(hostWidthDp.dp, hostHeightDp.dp),
            spacing = 8.dp,
            fontSize = 12.sp,
        ) {
            IntOffset(vm.quickBrushWindowX.roundToInt(), vm.quickBrushWindowY.roundToInt())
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

/** 折叠只交接当前收藏的笔刷，离屏或未收藏时原位显示。 */
@Composable
private fun Modifier.favoriteImage(
    host: RevoFlightScope,
    id: String,
    collapsed: Boolean,
    active: Boolean,
    strip: LazyListState? = null,
): Modifier {
    if (!active) return drawWithContent {
        // 手动滑走后保留浏览位置。首帧测量完仍无目的格时，让原图跟随手柄一起淡出。
        if (strip != null && strip.layoutInfo.visibleItemsInfo.none { it.key == id }) drawContent()
    }
    return with(host) { this@favoriteImage.flightItem(id, slot = collapsed, durationMillis = 245, arcHeight = 5.dp) }
}

@Composable
private fun RevoFlightScope.CollapsedBrushIcon(preset: BrushPresetInfo?, strip: LazyListState, active: Boolean) {
    val description = stringResource(R.string.quick_brush_window_title)
    val bmp = preset?.let { rememberPresetThumb(it) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "$description · ${preset.name}",
            modifier = Modifier.favoriteImage(this, preset.id, collapsed = true, active = active, strip = strip)
                .size(24.dp).clip(PaintCornerShape(RevoTheme.corners.xs)),
        )
    } else {
        Icon(
            painterResource(R.drawable.ic_brush_quick), description, Modifier.size(17.dp), tint = Morandi.accent,
        )
    }
}

/** 快捷浮窗的两种方向共用选中框、位移动效和同一组交互。 */
@Composable
private fun RevoFlightScope.QuickBrushFavorites(
    vm: PaintViewModel,
    brushes: List<BrushPresetInfo>,
    vertical: Boolean,
    uiScale: Float,
    maxLength: Dp,
    state: LazyListState,
    feedback: (String) -> Unit,
) {
    val window = this
    val gap = Arrangement.spacedBy(FavoriteGap * uiScale)
    val inset = FavoriteInset * uiScale
    RevoFlightHost(Modifier.clipToBounds()) {
        val host = this
        val cells: LazyListScope.() -> Unit = {
            items(brushes, key = { it.id }) { preset ->
                QuickBrushItem(
                    vm, preset, host, uiScale, feedback, Modifier.reorderableRowMotion(this), window,
                )
            }
        }
        if (vertical) {
            LazyColumn(
                modifier = Modifier.heightIn(max = maxLength),
                verticalArrangement = gap,
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(vertical = inset),
                state = state, content = cells,
            )
        } else {
            LazyRow(
                modifier = Modifier.widthIn(max = maxLength),
                horizontalArrangement = gap,
                verticalAlignment = Alignment.CenterVertically,
                contentPadding = PaddingValues(horizontal = inset),
                state = state, content = cells,
            )
        }
    }
}

@Composable
private fun QuickBrushItem(
    vm: PaintViewModel,
    preset: BrushPresetInfo,
    host: RevoFlightScope,
    uiScale: Float,
    feedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    window: RevoFlightScope? = null,
) {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val bmp = rememberPresetThumb(preset)
    val group = brushCategoryDisplayName(preset.group.ifBlank { BrushGroupIds.FAVORITE })
    val isSelected = vm.currentToolId == Tool.BRUSH.id && preset.index == vm.brushPresetIndex
    val shape = PaintCornerShape(RevoTheme.corners.sm * uiScale)
    Box(
        modifier = modifier
            .size(FavoriteCell * uiScale)
            .pressScale(source, pressedScale = .92f)
            .clip(shape)
            .background(if (isSelected) Color.Transparent else Morandi.panelHi.copy(alpha = .45f))
            .semantics { selected = isSelected }
            .combinedClickable(
                interactionSource = source, indication = null, enabled = window == null || !vm.quickBrushCollapsed,
                onClick = {
                    vm.applyTool(Tool.BRUSH.id)
                    vm.selectBrushPreset(preset.index)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    feedback(preset.name)
                },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    feedback("$group · ${preset.name}")
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) BrushSelection(host, preset.id, shape, .24f, 1.2.dp, .8f)
        if (bmp != null) {
            val image = if (isSelected && window != null) {
                Modifier.favoriteImage(window, preset.id, collapsed = false, active = !vm.quickBrushCollapsed)
            } else Modifier
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = preset.name,
                modifier = Modifier.fillMaxSize().padding((3f * uiScale).dp).then(image)
                    .clip(PaintCornerShape(RevoTheme.corners.xs * uiScale)),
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
