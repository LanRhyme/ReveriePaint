/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.painting.TextInputGuard
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import com.reverie.paint.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.ui.theme.Glass
import androidx.compose.ui.unit.sp
import com.reverie.paint.core.*
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.systemHoverIcon
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import com.reverie.paint.ui.painting.ExternalPinnedPanelTopBar
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.mutableFloatStateOf
import com.reverie.paint.model.BrushReorderLogic
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.ui.painting.FloatingEdgeAnchorRebaseEffect
import com.reverie.paint.ui.painting.clampFloatingDragOffset
import com.reverie.paint.ui.painting.computeFloatingRestOrigin
import com.reverie.paint.ui.painting.topCenteredPillGrip
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.res.pluralStringResource

/**
 * Brush library panel with Krita's real bundled presets (.kpp).
 * Main view = category rail + preset list. Tapping the already-selected
 * preset opens the second-level property page (size/opacity/flow).
 */

private sealed interface BrushView {
    data object List : BrushView
    data class Detail(val index: Int) : BrushView
}

@Composable
fun BrushPanel(
    vm: PaintViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    opacity: Float = 0.95f,
    hazeState: HazeState? = null,
    embedded: Boolean = false,
) = PaintingRevoTheme(vm) {
    val motion = RevoTheme.motion
    val context = LocalContext.current
    val rawCategories = remember(vm.brushPresets, vm.customBrushGroups) {
        val groupsFromPresets = vm.brushPresets.map { it.group }.filter { it.isNotBlank() && it !in BrushGroupIds.PINNED }.distinct()
        val baseGroups = if (groupsFromPresets.isEmpty()) {
            com.reverie.paint.core.BUILT_IN_BRUSH_GROUPS.filter { it !in BrushGroupIds.PINNED }
        } else {
            groupsFromPresets
        }
        BrushGroupIds.PINNED + baseGroups +
            vm.customBrushGroups.filter { g -> g !in BrushGroupIds.PINNED && g !in baseGroups }
    }
    val categories = remember(rawCategories, vm.categoryOrder) {
        val pinned = BrushGroupIds.PINNED
        val restRaw = rawCategories.filter { !pinned.contains(it) }
        if (vm.categoryOrder.isEmpty()) {
            (pinned + restRaw).distinct()
        } else {
            val ordered = vm.categoryOrder.filter { restRaw.contains(it) }
            val remaining = restRaw.filter { !vm.categoryOrder.contains(it) }
            (pinned + ordered + remaining).distinct()
        }
    }
    var selectedCategory by remember { mutableStateOf(vm.brushPanelSelectedCategory) }
    LaunchedEffect(vm.brushPanelSelectedCategory) {
        if (selectedCategory != vm.brushPanelSelectedCategory) {
            selectedCategory = vm.brushPanelSelectedCategory
        }
    }
    var showNewGroupDialog by remember { mutableStateOf(false) }
    var showNewBrushDialog by remember { mutableStateOf(false) }
    var renamePresetName by remember { mutableStateOf<String?>(null) }
    var editingCategoryName by remember { mutableStateOf<String?>(null) }
    var groupPendingDelete by remember { mutableStateOf<String?>(null) }
    var deleteGroupWithPresets by remember { mutableStateOf(true) }
    var isBatchMode by remember { mutableStateOf(false) }
    var selectedPresets by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var exportSelection by remember { mutableStateOf<BrushExportSelection?>(null) }
    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var categoryMenuTarget by remember { mutableStateOf<String?>(null) }
    var showCategoryOverflowMenu by remember { mutableStateOf(false) }
    var renameCategoryTarget by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<BrushPresetAction?>(null) }
    var movePresetName by remember { mutableStateOf<String?>(null) }
    var reorderPresetId by remember { mutableStateOf<String?>(null) }
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }

    if (isSearchActive) {
        TextInputGuard(vm)
        BackHandler {
            isSearchActive = false
            searchQuery = ""
        }
    }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            searchFocusRequester.requestFocus()
        }
    }

    val importBrushLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importBrushFromUri(uri)
        }
    }

    var view by remember {
        mutableStateOf<BrushView>(
            vm.brushPanelDetailIndex?.let { BrushView.Detail(it) } ?: BrushView.List
        )
    }

    val initialPresetScroll = remember(vm.brushPanelSelectedCategory) {
        vm.getCategoryPresetScroll(vm.brushPanelSelectedCategory)
    }

    val categoryScrollState = rememberLazyListState(
        initialFirstVisibleItemIndex = vm.brushCategoryScrollIndex,
        initialFirstVisibleItemScrollOffset = vm.brushCategoryScrollOffset
    )

    val presetScrollState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialPresetScroll.first,
        initialFirstVisibleItemScrollOffset = initialPresetScroll.second
    )

    val presetGridScrollState = rememberLazyGridState(
        initialFirstVisibleItemIndex = initialPresetScroll.first,
        initialFirstVisibleItemScrollOffset = initialPresetScroll.second
    )

    val scope = rememberCoroutineScope()
    val currentActivePreset = remember(vm.brushPresetIndex, vm.brushPresets) {
        vm.brushPresets.getOrNull(vm.brushPresetIndex) ?: vm.brushPresets.firstOrNull { it.index == vm.brushPresetIndex }
    }
    val activePresetCategory = currentActivePreset?.group?.ifBlank { BrushGroupIds.ALL } ?: BrushGroupIds.ALL

    val locateCurrentPreset: () -> Unit = {
        val preset = currentActivePreset
        if (preset != null) {
            val targetCat = preset.group.ifBlank { BrushGroupIds.ALL }
            if (selectedCategory != targetCat) {
                selectedCategory = targetCat
                vm.updateBrushPanelCategory(targetCat)
                isBatchMode = false
                selectedPresets = emptySet()
            }
            val catIdx = categories.indexOf(targetCat)
            if (catIdx >= 0) {
                scope.launch {
                    categoryScrollState.animateScrollToItem(catIdx)
                }
            }
            scope.launch {
                val targetList = when (targetCat) {
                    BrushGroupIds.ALL -> vm.brushPresets
                    BrushGroupIds.FAVORITE -> vm.brushPresets.filter { vm.isFavoriteBrush(it.id) }
                    BrushGroupIds.RECENT -> vm.recentBrushIds.mapNotNull { id -> vm.brushPresets.firstOrNull { it.id == id } }
                    else -> vm.brushPresets.filter { it.group == targetCat }
                }
                val itemIdx = targetList.indexOfFirst { it.index == preset.index }
                if (itemIdx >= 0) {
                    if (vm.brushPanelGridView) {
                        presetGridScrollState.animateScrollToItem(itemIdx)
                    } else {
                        presetScrollState.animateScrollToItem(itemIdx)
                    }
                }
            }
            val catDisplayName = brushCategoryDisplayName(context, targetCat)
            Toast.makeText(context, context.getString(R.string.brush_located_toast, catDisplayName), Toast.LENGTH_SHORT).show()
        }
    }

    // Auto heal: if brush presets are empty when opening the panel, trigger reload
    LaunchedEffect(Unit) {
        if (vm.brushPresets.isEmpty() && !vm.isBrushPresetsLoading) {
            vm.loadBrushPresets(force = true)
        }
    }

    // Sync scroll positions when scrolling is idle, avoiding continuous work while scrolling
    LaunchedEffect(categoryScrollState) {
        androidx.compose.runtime.snapshotFlow { categoryScrollState.isScrollInProgress }
            .collect { inProgress ->
                if (!inProgress) {
                    vm.brushCategoryScrollIndex = categoryScrollState.firstVisibleItemIndex
                    vm.brushCategoryScrollOffset = categoryScrollState.firstVisibleItemScrollOffset
                }
            }
    }

    LaunchedEffect(presetScrollState, selectedCategory) {
        androidx.compose.runtime.snapshotFlow { presetScrollState.isScrollInProgress }
            .collect { inProgress ->
                if (!inProgress && !vm.brushPanelGridView) {
                    vm.saveCategoryPresetScroll(
                        selectedCategory,
                        presetScrollState.firstVisibleItemIndex,
                        presetScrollState.firstVisibleItemScrollOffset,
                        persist = false
                    )
                }
            }
    }

    LaunchedEffect(presetGridScrollState, selectedCategory) {
        androidx.compose.runtime.snapshotFlow { presetGridScrollState.isScrollInProgress }
            .collect { inProgress ->
                if (!inProgress && vm.brushPanelGridView) {
                    vm.saveCategoryPresetScroll(
                        selectedCategory,
                        presetGridScrollState.firstVisibleItemIndex,
                        presetGridScrollState.firstVisibleItemScrollOffset,
                        persist = false
                    )
                }
            }
    }

    // Restore category-specific scroll offset when switching category
    var isInitialCategoryLaunch by remember { mutableStateOf(true) }
    LaunchedEffect(selectedCategory) {
        if (isInitialCategoryLaunch) {
            isInitialCategoryLaunch = false
        } else {
            val (savedIdx, savedOffset) = vm.getCategoryPresetScroll(selectedCategory)
            presetScrollState.scrollToItem(savedIdx, savedOffset)
            presetGridScrollState.scrollToItem(savedIdx, savedOffset)
        }
    }

    // Save state on dispose / change
    DisposableEffect(selectedCategory, view, vm.brushPanelGridView) {
        onDispose {
            vm.brushPanelSelectedCategory = selectedCategory
            vm.brushCategoryScrollIndex = categoryScrollState.firstVisibleItemIndex
            vm.brushCategoryScrollOffset = categoryScrollState.firstVisibleItemScrollOffset
            val (curIdx, curOffset) = if (vm.brushPanelGridView) {
                presetGridScrollState.firstVisibleItemIndex to presetGridScrollState.firstVisibleItemScrollOffset
            } else {
                presetScrollState.firstVisibleItemIndex to presetScrollState.firstVisibleItemScrollOffset
            }
            vm.saveCategoryPresetScroll(
                selectedCategory,
                curIdx,
                curOffset,
                persist = true
            )
            vm.brushPanelDetailIndex = (view as? BrushView.Detail)?.index
            vm.persistBrushPanelState()
        }
    }

    val panelShape = Theme.cornerShape(16.dp)
    val density = LocalDensity.current
    val baseStartOffsetPx = remember(density) { with(density) { 48.dp.roundToPx() } }
    val haptic = LocalHapticFeedback.current
    val pinnedCategories = remember { BrushGroupIds.PINNED }
    val maxScrollSpeed = with(density) { 12.dp.toPx() }
    val autoScrollThreshold = with(density) { 40.dp.toPx() }

    // Category drag state
    var draggingCategory by remember { mutableStateOf<String?>(null) }
    var dragPreviewCategories by remember { mutableStateOf<List<String>?>(null) }
    var categoryFloatingY by remember { mutableFloatStateOf(0f) }
    var categoryDragYOffsetInItem by remember { mutableFloatStateOf(0f) }
    var categoryFingerYInViewport by remember { mutableFloatStateOf(0f) }
    var categoryViewportHeightPx by remember { mutableFloatStateOf(0f) }
    var categoryAutoScrollSpeed by remember { mutableFloatStateOf(0f) }
    val categoryItemHeightPx = with(density) { 38.dp.toPx() }

    fun checkAndPerformCategoryReorder() {
        val draggedCat = draggingCategory ?: return
        val list = dragPreviewCategories ?: return
        val visibleItems = categoryScrollState.layoutInfo.visibleItemsInfo
        if (visibleItems.isEmpty()) return

        val centerY = categoryFloatingY + categoryItemHeightPx / 2f
        val targetItem = visibleItems.firstOrNull { item ->
            centerY >= item.offset && centerY < item.offset + item.size
        }
        val targetCat = targetItem?.key as? String ?: return
        if (targetCat !in pinnedCategories && targetCat != draggedCat) {
            val fromIdx = list.indexOf(draggedCat)
            val toIdx = list.indexOf(targetCat)
            // 同一帧内若尚未完成重排测量, 忽略过期 layoutInfo 防止来回换位震荡
            if (fromIdx < 0 || toIdx < 0 || targetItem.index == fromIdx) return
            val updated = BrushReorderLogic.moveItem(list, fromIdx, toIdx) ?: return
            val firstIdx = categoryScrollState.firstVisibleItemIndex
            val firstOffset = categoryScrollState.firstVisibleItemScrollOffset
            dragPreviewCategories = updated
            categoryScrollState.requestScrollToItem(firstIdx, firstOffset)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(draggingCategory) {
        if (draggingCategory == null) return@LaunchedEffect
        while (isActive && draggingCategory != null) {
            val speed = categoryAutoScrollSpeed
            if (speed != 0f) {
                val scrolled = categoryScrollState.scrollBy(speed)
                if (scrolled != 0f) {
                    checkAndPerformCategoryReorder()
                }
            }
            delay(16)
        }
    }

    // Preset list drag state
    var draggingPresetName by remember { mutableStateOf<String?>(null) }
    var dragPreviewList by remember { mutableStateOf<List<BrushPresetInfo>?>(null) }
    var presetListFloatingY by remember { mutableFloatStateOf(0f) }
    var presetListDragYOffsetInItem by remember { mutableFloatStateOf(0f) }
    var presetListFingerYInViewport by remember { mutableFloatStateOf(0f) }
    var presetListViewportHeightPx by remember { mutableFloatStateOf(0f) }
    var presetListAutoScrollSpeed by remember { mutableFloatStateOf(0f) }
    val presetRowHeightPx = with(density) {
        (if (vm.brushPanelViewMode.showsStrokePreview) 50.dp else 40.dp).toPx()
    }

    fun checkAndPerformPresetListReorder() {
        val dragged = draggingPresetName ?: return
        val list = dragPreviewList ?: return
        val visibleItems = presetScrollState.layoutInfo.visibleItemsInfo
        if (visibleItems.isEmpty()) return

        val centerY = presetListFloatingY + presetRowHeightPx / 2f
        val targetItem = visibleItems.firstOrNull { item ->
            centerY >= item.offset && centerY < item.offset + item.size
        }
        val targetName = targetItem?.key as? String ?: return
        if (targetName != dragged) {
            val fromIdx = list.indexOfFirst { it.name == dragged }
            val toIdx = list.indexOfFirst { it.name == targetName }
            // 同一帧内若尚未完成重排测量, 忽略过期 layoutInfo 防止来回换位震荡
            if (fromIdx < 0 || toIdx < 0 || targetItem.index == fromIdx) return
            val updated = BrushReorderLogic.moveItem(list, fromIdx, toIdx) ?: return
            // 锚定当前可见首项索引与偏移, 防止交换首项时 LazyList 按 key 反向回跳滚动
            val firstIdx = presetScrollState.firstVisibleItemIndex
            val firstOffset = presetScrollState.firstVisibleItemScrollOffset
            dragPreviewList = updated
            presetScrollState.requestScrollToItem(firstIdx, firstOffset)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(draggingPresetName) {
        if (draggingPresetName == null) return@LaunchedEffect
        while (isActive && draggingPresetName != null) {
            val speed = presetListAutoScrollSpeed
            if (speed != 0f) {
                val scrolled = presetScrollState.scrollBy(speed)
                if (scrolled != 0f) {
                    checkAndPerformPresetListReorder()
                }
            }
            delay(16)
        }
    }

    // Preset grid drag state
    var draggingPresetGridName by remember { mutableStateOf<String?>(null) }
    var dragPreviewGridList by remember { mutableStateOf<List<BrushPresetInfo>?>(null) }
    var presetGridFloatingX by remember { mutableFloatStateOf(0f) }
    var presetGridFloatingY by remember { mutableFloatStateOf(0f) }
    var presetGridDragXOffsetInItem by remember { mutableFloatStateOf(0f) }
    var presetGridDragYOffsetInItem by remember { mutableFloatStateOf(0f) }
    var presetGridFingerXInViewport by remember { mutableFloatStateOf(0f) }
    var presetGridFingerYInViewport by remember { mutableFloatStateOf(0f) }
    var presetGridViewportWidthPx by remember { mutableFloatStateOf(0f) }
    var presetGridViewportHeightPx by remember { mutableFloatStateOf(0f) }
    var presetGridAutoScrollSpeed by remember { mutableFloatStateOf(0f) }
    var presetGridCardWidthPx by remember { mutableFloatStateOf(0f) }
    var presetGridCardHeightPx by remember { mutableFloatStateOf(0f) }

    fun checkAndPerformPresetGridReorder() {
        val dragged = draggingPresetGridName ?: return
        val list = dragPreviewGridList ?: return
        val visibleItems = presetGridScrollState.layoutInfo.visibleItemsInfo
        if (visibleItems.isEmpty()) return

        val cw = presetGridCardWidthPx.takeIf { it > 0f } ?: 80f
        val ch = presetGridCardHeightPx.takeIf { it > 0f } ?: 80f
        val centerX = presetGridFloatingX + cw / 2f
        val centerY = presetGridFloatingY + ch / 2f

        val targetItem = visibleItems.firstOrNull { item ->
            centerX >= item.offset.x && centerX < item.offset.x + item.size.width &&
            centerY >= item.offset.y && centerY < item.offset.y + item.size.height
        }
        val targetName = targetItem?.key as? String ?: return
        if (targetName != dragged) {
            val fromIdx = list.indexOfFirst { it.name == dragged }
            val toIdx = list.indexOfFirst { it.name == targetName }
            if (fromIdx < 0 || toIdx < 0 || targetItem.index == fromIdx) return
            val updated = BrushReorderLogic.moveItem(list, fromIdx, toIdx) ?: return
            val firstIdx = presetGridScrollState.firstVisibleItemIndex
            val firstOffset = presetGridScrollState.firstVisibleItemScrollOffset
            dragPreviewGridList = updated
            presetGridScrollState.requestScrollToItem(firstIdx, firstOffset)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(draggingPresetGridName) {
        if (draggingPresetGridName == null) return@LaunchedEffect
        while (isActive && draggingPresetGridName != null) {
            val speed = presetGridAutoScrollSpeed
            if (speed != 0f) {
                val scrolled = presetGridScrollState.scrollBy(speed)
                if (scrolled != 0f) {
                    checkAndPerformPresetGridReorder()
                }
            }
            delay(16)
        }
    }

    var panelW by remember { mutableFloatStateOf(0f) }
    var panelH by remember { mutableFloatStateOf(0f) }
    var restX by remember { mutableFloatStateOf(0f) }
    var restY by remember { mutableFloatStateOf(0f) }
    var hasRestOrigin by remember { mutableStateOf(false) }
    var isDraggingPanel by remember { mutableStateOf(false) }
    val panelClampOut = remember { WindowOrigin() }
    val pillGripRect = remember { FloatArray(4) }

    val cardContent: @Composable (Modifier) -> Unit = { cardModifier ->
        Column(
            modifier = cardModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!embedded && vm.panelPinningEnabled) {
                val config = androidx.compose.ui.platform.LocalConfiguration.current
                val hostW = if (vm.floatingHostWidthPx > 0f) {
                    vm.floatingHostWidthPx
                } else {
                    with(density) { config.screenWidthDp.dp.toPx() }
                }
                val hostH = if (vm.floatingHostHeightPx > 0f) {
                    vm.floatingHostHeightPx
                } else {
                    with(density) { config.screenHeightDp.dp.toPx() }
                }
                val keepInside = 48f * density.density

                ExternalPinnedPanelTopBar(
                    panelWidthDp = 320f,
                    isPinned = vm.isBrushPanelPinned,
                    onTogglePin = {
                        vm.isBrushPanelPinned = !vm.isBrushPanelPinned
                        if (!vm.isBrushPanelPinned) {
                            vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                        }
                        Toast.makeText(
                            context,
                            if (vm.isBrushPanelPinned) context.getString(R.string.brush_pin_hint) else context.getString(R.string.brush_unpin_hint),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onClose = onClose,
                    onDragStart = { isDraggingPanel = true },
                    onDrag = { dragAmount ->
                        topCenteredPillGrip(panelW, panelH, density.density, pillGripRect)
                        val nextOffset = clampFloatingDragOffset(
                            restX = restX,
                            restY = restY,
                            currentOffset = vm.brushPanelOffset,
                            dragAmount = dragAmount,
                            hostW = hostW,
                            hostH = hostH,
                            panelW = panelW,
                            panelH = panelH,
                            gripLeft = pillGripRect[0],
                            gripTop = pillGripRect[1],
                            gripW = pillGripRect[2],
                            gripH = pillGripRect[3],
                            keepInsidePx = keepInside,
                            out = panelClampOut,
                        )
                        vm.setBrushPanelOffsetResolved(nextOffset)
                    },
                    onDragEnd = {
                        isDraggingPanel = false
                        if (hostW > 0f && hostH > 0f && panelW > 0f && panelH > 0f) {
                            captureEdgeAnchor(
                                restX + vm.brushPanelOffset.x,
                                restY + vm.brushPanelOffset.y,
                                panelW,
                                panelH,
                                hostW,
                                hostH,
                            )?.let { vm.brushPanelAnchors.setForOrientation(vm.isLandscapeMode, it) }
                        }
                    },
                )
            }

            Column(
                modifier = if (embedded) Modifier.fillMaxSize() else Modifier
                    .systemHoverIcon(context)
                    .width(320.dp)
                    .fillMaxHeight(0.75f)
                    .clip(panelShape)
                    .evadablePanelSurface(
                        vm = vm,
                        slot = UiPanelSlot.PINNED_BRUSH_PANEL,
                        shape = panelShape,
                        baseOpacity = opacity,
                        hazeState = hazeState,
                        isBarStyle = true,
                        drawBorder = vm.panelPinningEnabled && vm.isBrushPanelPinned,
                    )
                    .evadablePanelContent(vm, UiPanelSlot.PINNED_BRUSH_PANEL)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = view,
                transitionSpec = {
                    if (motion == RevoMotion.Off) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else if (targetState is BrushView.Detail && initialState is BrushView.List) {
                        (slideInHorizontally(motion.enterSpring()) { it } + fadeIn(motion.enterSpring()))
                            .togetherWith(
                                slideOutHorizontally(motion.exitTween(150)) { -it / 3 } +
                                    fadeOut(motion.exitTween(120)),
                            )
                    } else if (targetState is BrushView.List && initialState is BrushView.Detail) {
                        (slideInHorizontally(motion.enterSpring()) { -it / 3 } + fadeIn(motion.enterSpring()))
                            .togetherWith(
                                slideOutHorizontally(motion.exitTween(150)) { it } + fadeOut(motion.exitTween(120)),
                            )
                    } else {
                        fadeIn(motion.enterSpring()) togetherWith fadeOut(motion.exitTween(120))
                    }
                },
                label = "brushPages"
            ) { v ->
                when (v) {
                    is BrushView.List -> {
                        val filtered = remember(selectedCategory, vm.brushPresets, vm.favoriteBrushIds, vm.recentBrushIds, searchQuery) {
                            val baseList = when (selectedCategory) {
                                BrushGroupIds.ALL -> vm.brushPresets
                                BrushGroupIds.FAVORITE -> vm.brushPresets.filter { vm.isFavoriteBrush(it.id) }
                                BrushGroupIds.RECENT -> vm.recentBrushIds.mapNotNull { id ->
                                    vm.brushPresets.firstOrNull { it.id == id }
                                }
                                else -> vm.brushPresets.filter { it.group == selectedCategory }
                            }
                            if (searchQuery.isBlank()) {
                                baseList
                            } else {
                                baseList.filter { preset ->
                                    matchesBrushQuery(
                                        preset.name,
                                        preset.group,
                                        searchQuery,
                                        brushCategoryDisplayName(context, preset.group),
                                        BrushPresetTranslations.translation(context, preset.name),
                                    )
                                }
                            }
                        }

                        Column(Modifier.fillMaxSize()) {
                            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                // Left categories
                                Box(
                                    modifier = Modifier
                                        .width(88.dp)
                                        .fillMaxHeight()
                                        .onGloballyPositioned { coordinates ->
                                            categoryViewportHeightPx = coordinates.size.height.toFloat()
                                        }
                                ) {
                                    val displayedCategories = dragPreviewCategories ?: categories
                                    LazyColumn(
                                        state = categoryScrollState,
                                        userScrollEnabled = draggingCategory == null,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Morandi.panelHi.copy(alpha = 0.35f))
                                    ) {
                                        items(displayedCategories, key = { it }) { cat ->
                                            val isDraggingThis = draggingCategory == cat
                                            val pinnableContainer = LocalPinnableContainer.current
                                            DisposableEffect(isDraggingThis, pinnableContainer) {
                                                val handle = if (isDraggingThis) pinnableContainer?.pin() else null
                                                onDispose { handle?.release() }
                                            }
                                            val sel = cat == selectedCategory
                                            val iconRes = when (cat) {
                                                BrushGroupIds.FAVORITE -> R.drawable.ic_star
                                                BrushGroupIds.RECENT -> R.drawable.ic_clock
                                                else -> null
                                            }
                                            val canDrag = cat !in pinnedCategories
                                            val catGestureModifier = if (canDrag) {
                                                Modifier.reorderDragGesture(
                                                    key = cat,
                                                    onTap = {
                                                        if (selectedCategory != cat) {
                                                            selectedCategory = cat
                                                            vm.updateBrushPanelCategory(cat)
                                                            isBatchMode = false
                                                            selectedPresets = emptySet()
                                                        }
                                                    },
                                                    onLongPressOnly = {
                                                        dragPreviewCategories = null
                                                        draggingCategory = null
                                                        categoryAutoScrollSpeed = 0f
                                                        categoryMenuTarget = cat
                                                    },
                                                    onDragStart = { offset ->
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        val itemInfo = categoryScrollState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == cat }
                                                        val itemTop = itemInfo?.offset?.toFloat()
                                                            ?: (categories.indexOf(cat) * categoryItemHeightPx)
                                                        categoryDragYOffsetInItem = offset.y
                                                        categoryFloatingY = itemTop
                                                        categoryFingerYInViewport = itemTop + offset.y
                                                        dragPreviewCategories = categories
                                                        draggingCategory = cat
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        categoryFingerYInViewport += dragAmount.y
                                                        val minY = 0f
                                                        val maxY = (categoryViewportHeightPx - categoryItemHeightPx).coerceAtLeast(0f)
                                                        categoryFloatingY = (categoryFingerYInViewport - categoryDragYOffsetInItem).coerceIn(minY, maxY)

                                                        val topDist = autoScrollThreshold - categoryFloatingY
                                                        val bottomDist = if (categoryViewportHeightPx > 0f) {
                                                            (categoryFloatingY + categoryItemHeightPx) - (categoryViewportHeightPx - autoScrollThreshold)
                                                        } else 0f
                                                        categoryAutoScrollSpeed = when {
                                                            topDist > 0 -> -((topDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                            bottomDist > 0 -> ((bottomDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                            else -> 0f
                                                        }
                                                        checkAndPerformCategoryReorder()
                                                    },
                                                    onDragEnd = {
                                                        val finalCats = dragPreviewCategories
                                                        dragPreviewCategories = null
                                                        draggingCategory = null
                                                        categoryAutoScrollSpeed = 0f
                                                        if (finalCats != null && finalCats != categories) {
                                                            vm.commitCategoryOrder(finalCats)
                                                        }
                                                    },
                                                    onDragCancel = {
                                                        dragPreviewCategories = null
                                                        draggingCategory = null
                                                        categoryAutoScrollSpeed = 0f
                                                    }
                                                )
                                            } else {
                                                Modifier.combinedClickable(
                                                    onClick = {
                                                        if (selectedCategory != cat) {
                                                            selectedCategory = cat
                                                            vm.updateBrushPanelCategory(cat)
                                                            isBatchMode = false
                                                            selectedPresets = emptySet()
                                                        }
                                                    },
                                                    onLongClick = { categoryMenuTarget = cat }
                                                )
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .animateItem(
                                                        fadeInSpec = null,
                                                        fadeOutSpec = null,
                                                        placementSpec = if (isDraggingThis) null else tween(120)
                                                    )
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                                                    .height(38.dp)
                                                    .graphicsLayer {
                                                        if (isDraggingThis) alpha = 0.25f
                                                    }
                                                    .clip(Theme.cornerShape(8.dp))
                                                    .background(if (sel) Morandi.accent.copy(alpha = 0.16f) else Color.Transparent)
                                                    .then(catGestureModifier),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(start = 12.dp, end = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (iconRes != null) {
                                                        Icon(
                                                            painter = painterResource(iconRes),
                                                            contentDescription = null,
                                                            tint = if (sel) Morandi.accent else Morandi.subText,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                    }
                                                    val catDisplayName = brushCategoryDisplayName(cat)
                                                    Text(
                                                        text = catDisplayName,
                                                        color = if (sel) Morandi.accent else Morandi.subText,
                                                        fontSize = 13.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                }
                                                val isSpecialCat = cat in BrushGroupIds.PINNED.toSet()
                                                val isBuiltInCat = isSpecialCat || vm.isBuiltInGroup(cat)
                                                val catIndexInList = categories.indexOf(cat)
                                                CategoryDropdownMenu(
                                                    expanded = categoryMenuTarget == cat,
                                                    categoryName = cat,
                                                    isBuiltIn = isBuiltInCat,
                                                    isSpecialPinned = isSpecialCat,
                                                    canMoveUp = !isSpecialCat && catIndexInList > 3,
                                                    canMoveDown = !isSpecialCat && catIndexInList >= 3 && catIndexInList < categories.size - 1,
                                                    onDismiss = { categoryMenuTarget = null },
                                                    onMoveUp = { vm.moveCategoryUp(cat, categories) },
                                                    onMoveDown = { vm.moveCategoryDown(cat, categories) },
                                                    onExportGroup = {
                                                        exportSelection = vm.brushExportSelection(cat)
                                                    },
                                                    onBatchManage = {
                                                        selectedCategory = cat
                                                        isBatchMode = true
                                                        selectedPresets = emptySet()
                                                    },
                                                    onRename = { renameCategoryTarget = cat },
                                                    onDelete = {
                                                        deleteGroupWithPresets = true
                                                        groupPendingDelete = cat
                                                    },
                                                )
                                            }
                                        }
                                    }

                                    // Floating category overlay
                                    if (draggingCategory != null) {
                                        CategoryDragOverlay(
                                            category = draggingCategory!!,
                                            offsetYProvider = { categoryFloatingY }
                                        )
                                    }

                                    RevoTopRightScrollIndicator(
                                        listState = categoryScrollState,
                                        topPadding = 4.dp,
                                        endPadding = 2.dp,
                                        minOverflowRatio = 0.75f,
                                        minOverflowDp = 180.dp,
                                    )
                                }

                                // Right preset list
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                ) {
                                    val allCategoryMatches = remember(searchQuery, vm.brushPresets) {
                                        if (searchQuery.isBlank()) emptyList()
                                        else {
                                            vm.brushPresets.filter { preset ->
                                                matchesBrushQuery(
                                                    preset.name,
                                                    preset.group,
                                                    searchQuery,
                                                    brushCategoryDisplayName(context, preset.group),
                                                    BrushPresetTranslations.translation(context, preset.name),
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(52.dp)
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (isBatchMode) {
                                            Text(
                                                stringResource(R.string.brush_batch_selected_count, selectedPresets.size),
                                                color = Morandi.text,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(Modifier.weight(1f))
                                            val allSelected = filtered.isNotEmpty() && filtered.all { it.name in selectedPresets }
                                            Text(
                                                if (allSelected) stringResource(R.string.brush_batch_deselect_all) else stringResource(R.string.brush_batch_select_all),
                                                color = Morandi.subText,
                                                fontSize = 12.sp,
                                                modifier = Modifier
                                                    .clip(Theme.cornerShape(6.dp))
                                                    .clickable {
                                                        selectedPresets = if (allSelected) emptySet() else filtered.map { it.name }.toSet()
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                stringResource(R.string.brush_batch_done),
                                                color = Morandi.accent,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(Theme.cornerShape(6.dp))
                                                    .clickable {
                                                        isBatchMode = false
                                                        selectedPresets = emptySet()
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        } else if (isSearchActive) {
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(34.dp)
                                                    .clip(Theme.cornerShape(8.dp))
                                                    .background(Morandi.panelHi.copy(alpha = 0.6f))
                                                    .padding(horizontal = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_search),
                                                    contentDescription = null,
                                                    tint = Morandi.subText,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Box(
                                                    modifier = Modifier.weight(1f),
                                                    contentAlignment = Alignment.CenterStart
                                                ) {
                                                    if (searchQuery.isEmpty()) {
                                                        Text(
                                                            text = stringResource(R.string.brush_search_placeholder),
                                                            color = Morandi.subText.copy(alpha = 0.6f),
                                                            fontSize = 12.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    BasicTextField(
                                                        value = searchQuery,
                                                        onValueChange = { searchQuery = it },
                                                        singleLine = true,
                                                        textStyle = androidx.compose.ui.text.TextStyle(
                                                            color = Morandi.text,
                                                            fontSize = 12.sp
                                                        ),
                                                        cursorBrush = SolidColor(Morandi.accent),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .focusRequester(searchFocusRequester)
                                                    )
                                                }
                                                if (searchQuery.isNotEmpty()) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(20.dp)
                                                            .clip(CircleShape)
                                                            .clickable { searchQuery = "" },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_x),
                                                            contentDescription = stringResource(R.string.brush_search_clear),
                                                            tint = Morandi.subText,
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            Spacer(Modifier.width(6.dp))

                                            Text(
                                                text = stringResource(R.string.common_cancel),
                                                color = Morandi.accent,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier
                                                    .clip(Theme.cornerShape(6.dp))
                                                    .clickable {
                                                        isSearchActive = false
                                                        searchQuery = ""
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 6.dp)
                                            )
                                        } else {
                                            Text(
                                                brushCategoryDisplayName(selectedCategory),
                                                color = Morandi.text,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                BrushHeaderActionButton(
                                                    iconRes = R.drawable.ic_search,
                                                    contentDescription = stringResource(R.string.brush_search_hint),
                                                    highlighted = false,
                                                    onClick = { isSearchActive = true },
                                                )
                                                var showViewModeMenu by remember { mutableStateOf(false) }
                                                val modeIconRes = when (vm.brushPanelViewMode) {
                                                    BrushPanelViewMode.STROKE_ICON_NAME -> R.drawable.ic_brush_quick
                                                    BrushPanelViewMode.STROKE_NAME -> R.drawable.ic_shape_stroke
                                                    BrushPanelViewMode.TWO_COLUMN -> R.drawable.ic_columns_2
                                                    BrushPanelViewMode.LIST -> R.drawable.ic_menu
                                                    BrushPanelViewMode.GRID -> R.drawable.ic_grid
                                                }
                                                Box {
                                                    BrushHeaderActionButton(
                                                        iconRes = modeIconRes,
                                                        contentDescription = stringResource(R.string.brush_view_mode_desc),
                                                        highlighted = showViewModeMenu,
                                                        onClick = { showViewModeMenu = true },
                                                    )
                                                    RevoDropdownMenu(
                                                        expanded = showViewModeMenu,
                                                        onDismissRequest = { showViewModeMenu = false },
                                                        modifier = Modifier.width(196.dp),
                                                    ) {
                                                        RevoDropdownMenuItem(
                                                            text = stringResource(R.string.brush_view_mode_stroke_icon),
                                                            leadingIcon = {
                                                                PaintingMenuIcon(R.drawable.ic_brush_quick)
                                                            },
                                                            selected = vm.brushPanelViewMode == BrushPanelViewMode.STROKE_ICON_NAME,
                                                            onClick = {
                                                                showViewModeMenu = false
                                                                vm.updateBrushPanelViewMode(BrushPanelViewMode.STROKE_ICON_NAME)
                                                            },
                                                        )
                                                        RevoDropdownMenuItem(
                                                            text = stringResource(R.string.brush_view_mode_stroke_only),
                                                            leadingIcon = {
                                                                PaintingMenuIcon(R.drawable.ic_shape_stroke)
                                                            },
                                                            selected = vm.brushPanelViewMode == BrushPanelViewMode.STROKE_NAME,
                                                            onClick = {
                                                                showViewModeMenu = false
                                                                vm.updateBrushPanelViewMode(BrushPanelViewMode.STROKE_NAME)
                                                            },
                                                        )
                                                        RevoDropdownMenuItem(
                                                            text = stringResource(R.string.brush_view_mode_two_col),
                                                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_columns_2) },
                                                            selected = vm.brushPanelViewMode == BrushPanelViewMode.TWO_COLUMN,
                                                            onClick = {
                                                                showViewModeMenu = false
                                                                vm.updateBrushPanelViewMode(BrushPanelViewMode.TWO_COLUMN)
                                                            },
                                                        )
                                                        RevoDropdownMenuItem(
                                                            text = stringResource(R.string.brush_view_mode_list),
                                                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_menu) },
                                                            selected = vm.brushPanelViewMode == BrushPanelViewMode.LIST,
                                                            onClick = {
                                                                showViewModeMenu = false
                                                                vm.updateBrushPanelViewMode(BrushPanelViewMode.LIST)
                                                            },
                                                        )
                                                        RevoDropdownMenuItem(
                                                            text = stringResource(R.string.brush_view_mode_grid),
                                                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_grid) },
                                                            selected = vm.brushPanelViewMode == BrushPanelViewMode.GRID,
                                                            onClick = {
                                                                showViewModeMenu = false
                                                                vm.updateBrushPanelViewMode(BrushPanelViewMode.GRID)
                                                            },
                                                        )
                                                    }
                                                }
                                                Box {
                                                    BrushHeaderActionButton(
                                                        iconRes = R.drawable.ic_dots_vertical,
                                                        contentDescription = stringResource(R.string.brush_group_more_options),
                                                        highlighted = showCategoryOverflowMenu,
                                                        onClick = { showCategoryOverflowMenu = true },
                                                    )
                                                    val isSpecialCat = selectedCategory in BrushGroupIds.PINNED.toSet()
                                                    val isBuiltInCat = isSpecialCat || vm.isBuiltInGroup(selectedCategory)
                                                    val catIndexInList = categories.indexOf(selectedCategory)
                                                    CategoryDropdownMenu(
                                                        expanded = showCategoryOverflowMenu,
                                                        categoryName = selectedCategory,
                                                        isBuiltIn = isBuiltInCat,
                                                        isSpecialPinned = isSpecialCat,
                                                        canMoveUp = !isSpecialCat && catIndexInList > 3,
                                                        canMoveDown = !isSpecialCat && catIndexInList >= 3 && catIndexInList < categories.size - 1,
                                                        onDismiss = { showCategoryOverflowMenu = false },
                                                        onMoveUp = { vm.moveCategoryUp(selectedCategory, categories) },
                                                        onMoveDown = { vm.moveCategoryDown(selectedCategory, categories) },
                                                        onExportGroup = {
                                                            exportSelection = vm.brushExportSelection(selectedCategory)
                                                        },
                                                        onBatchManage = {
                                                            isBatchMode = true
                                                            selectedPresets = emptySet()
                                                        },
                                                        onRename = { renameCategoryTarget = selectedCategory },
                                                        onDelete = {
                                                            deleteGroupWithPresets = true
                                                            groupPendingDelete = selectedCategory
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (filtered.isEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(1f)
                                                .padding(16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (vm.isBrushPresetsLoading) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center
                                                ) {
                                                    androidx.compose.material3.CircularProgressIndicator(
                                                        modifier = Modifier.size(28.dp),
                                                        color = Morandi.accent,
                                                        strokeWidth = 2.5.dp,
                                                    )
                                                    Spacer(Modifier.height(10.dp))
                                                    Text(
                                                        stringResource(R.string.brush_presets_loading),
                                                        color = Morandi.subText,
                                                        fontSize = 12.sp,
                                                    )
                                                }
                                            } else if (searchQuery.isNotBlank()) {
                                                if (selectedCategory != BrushGroupIds.ALL && allCategoryMatches.isNotEmpty()) {
                                                    Column(
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.Center
                                                    ) {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_search),
                                                            contentDescription = null,
                                                            tint = Morandi.subText.copy(alpha = 0.35f),
                                                            modifier = Modifier.size(36.dp)
                                                        )
                                                        Spacer(Modifier.height(8.dp))
                                                        Text(
                                                            stringResource(R.string.brush_search_empty_current_group),
                                                            color = Morandi.subText,
                                                            fontSize = 13.sp,
                                                        )
                                                        Spacer(Modifier.height(8.dp))
                                                        Text(
                                                            stringResource(R.string.brush_search_in_all_count, allCategoryMatches.size),
                                                            color = Morandi.accent,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            modifier = Modifier
                                                                .clip(Theme.cornerShape(6.dp))
                                                                .background(Morandi.accent.copy(alpha = 0.12f))
                                                                .clickable {
                                                                    selectedCategory = BrushGroupIds.ALL
                                                                    vm.updateBrushPanelCategory(BrushGroupIds.ALL)
                                                                }
                                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                } else {
                                                    Column(
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.Center
                                                    ) {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_search),
                                                            contentDescription = null,
                                                            tint = Morandi.subText.copy(alpha = 0.35f),
                                                            modifier = Modifier.size(36.dp)
                                                        )
                                                        Spacer(Modifier.height(8.dp))
                                                        Text(
                                                            stringResource(R.string.brush_search_empty_title),
                                                            color = Morandi.subText,
                                                            fontSize = 13.sp,
                                                        )
                                                        Spacer(Modifier.height(4.dp))
                                                        Text(
                                                            stringResource(R.string.brush_search_empty_desc),
                                                            color = Morandi.subText.copy(alpha = 0.6f),
                                                            fontSize = 11.sp,
                                                        )
                                                    }
                                                }
                                            } else if (vm.brushPresets.isEmpty()) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center
                                                ) {
                                                    Icon(
                                                        painter = painterResource(R.drawable.ic_brush),
                                                        contentDescription = null,
                                                        tint = Morandi.subText.copy(alpha = 0.35f),
                                                        modifier = Modifier.size(36.dp)
                                                    )
                                                    Spacer(Modifier.height(8.dp))
                                                    Text(
                                                        stringResource(R.string.brush_empty_category_title),
                                                        color = Morandi.subText,
                                                        fontSize = 13.sp,
                                                    )
                                                    Spacer(Modifier.height(8.dp))
                                                    Text(
                                                        stringResource(R.string.brush_presets_reload),
                                                        color = Morandi.accent,
                                                        fontSize = 12.sp,
                                                        modifier = Modifier
                                                            .clip(Theme.cornerShape(6.dp))
                                                            .clickable { vm.loadBrushPresets(force = true) }
                                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                            } else {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center
                                                ) {
                                                    Icon(
                                                        painter = painterResource(
                                                            when (selectedCategory) {
                                                                BrushGroupIds.FAVORITE -> R.drawable.ic_star
                                                                BrushGroupIds.RECENT -> R.drawable.ic_clock
                                                                else -> R.drawable.ic_brush
                                                            }
                                                        ),
                                                        contentDescription = null,
                                                        tint = Morandi.subText.copy(alpha = 0.35f),
                                                        modifier = Modifier.size(36.dp)
                                                    )
                                                    Spacer(Modifier.height(8.dp))
                                                    Text(
                                                        when (selectedCategory) {
                                                            BrushGroupIds.FAVORITE -> stringResource(R.string.brush_empty_fav_title)
                                                            BrushGroupIds.RECENT -> stringResource(R.string.brush_empty_recent_title)
                                                            else -> stringResource(R.string.brush_empty_category_title)
                                                        },
                                                        color = Morandi.subText,
                                                        fontSize = 13.sp,
                                                    )
                                                    Spacer(Modifier.height(2.dp))
                                                    Text(
                                                        when (selectedCategory) {
                                                            BrushGroupIds.FAVORITE -> stringResource(R.string.brush_empty_fav_desc)
                                                            BrushGroupIds.RECENT -> stringResource(R.string.brush_empty_recent_desc)
                                                            else -> stringResource(R.string.brush_empty_category_desc)
                                                        },
                                                        color = Morandi.subText.copy(alpha = 0.6f),
                                                        fontSize = 11.sp,
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        AnimatedContent(
                                            targetState = vm.brushPanelViewMode.isGrid to vm.brushPanelViewMode.gridColumns,
                                            transitionSpec = {
                                                if (motion == RevoMotion.Off) {
                                                    EnterTransition.None togetherWith ExitTransition.None
                                                } else {
                                                    val scale = scaleIn(
                                                        initialScale = 0.96f,
                                                        animationSpec = motion.enterSpring(),
                                                    )
                                                    (fadeIn(motion.enterSpring()) + scale)
                                                        .togetherWith(fadeOut(motion.exitTween(140)))
                                                }
                                            },
                                            label = "gridListToggleAnim",
                                            modifier = Modifier.fillMaxWidth().weight(1f)
                                        ) { (isGrid, gridColumns) ->
                                            if (isGrid) {
                                                val isTwoColumn = gridColumns == 2
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .onGloballyPositioned { coordinates ->
                                                            presetGridViewportWidthPx = coordinates.size.width.toFloat()
                                                            presetGridViewportHeightPx = coordinates.size.height.toFloat()
                                                        }
                                                ) {
                                                    val displayedGridPresets = dragPreviewGridList ?: filtered
                                                    LazyVerticalGrid(
                                                        columns = GridCells.Fixed(gridColumns),
                                                        state = presetGridScrollState,
                                                        userScrollEnabled = draggingPresetGridName == null,
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .padding(horizontal = 6.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(if (isTwoColumn) 5.dp else 4.dp),
                                                        verticalArrangement = Arrangement.spacedBy(if (isTwoColumn) 5.dp else 4.dp)
                                                    ) {
                                                        items(
                                                            displayedGridPresets,
                                                            key = { it.name },
                                                            contentType = { if (isTwoColumn) "preset_two_col" else "preset_grid" }
                                                        ) { preset ->
                                                            val isSelected = preset.index == vm.brushPresetIndex
                                                            val isDraggingThis = draggingPresetGridName == preset.name
                                                            val pinnableContainer = LocalPinnableContainer.current
                                                            DisposableEffect(isDraggingThis, pinnableContainer) {
                                                                val handle = if (isDraggingThis) pinnableContainer?.pin() else null
                                                                onDispose { handle?.release() }
                                                            }
                                                            val canReorder = !isBatchMode && !isSearchActive && selectedCategory != BrushGroupIds.RECENT

                                                            val itemGesture = if (canReorder) {
                                                                Modifier.reorderDragGesture(
                                                                    key = preset.name,
                                                                    onTap = {
                                                                        if (isSelected) view = BrushView.Detail(preset.index)
                                                                        else vm.selectBrushPreset(preset.index)
                                                                    },
                                                                    onLongPressOnly = {
                                                                        dragPreviewGridList = null
                                                                        draggingPresetGridName = null
                                                                        presetGridAutoScrollSpeed = 0f
                                                                        reorderPresetId = preset.id
                                                                    },
                                                                    onDragStart = { offset ->
                                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                        val itemInfo = presetGridScrollState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == preset.name }
                                                                        val itemLeft = itemInfo?.offset?.x?.toFloat() ?: 0f
                                                                        val itemTop = itemInfo?.offset?.y?.toFloat() ?: 0f
                                                                        if (itemInfo != null) {
                                                                            presetGridCardWidthPx = itemInfo.size.width.toFloat()
                                                                            presetGridCardHeightPx = itemInfo.size.height.toFloat()
                                                                        }
                                                                        presetGridDragXOffsetInItem = offset.x
                                                                        presetGridDragYOffsetInItem = offset.y
                                                                        presetGridFloatingX = itemLeft
                                                                        presetGridFloatingY = itemTop
                                                                        presetGridFingerXInViewport = itemLeft + offset.x
                                                                        presetGridFingerYInViewport = itemTop + offset.y
                                                                        dragPreviewGridList = filtered
                                                                        draggingPresetGridName = preset.name
                                                                    },
                                                                    onDrag = { change, dragAmount ->
                                                                        presetGridFingerXInViewport += dragAmount.x
                                                                        presetGridFingerYInViewport += dragAmount.y
                                                                        val minX = 0f
                                                                        val minY = 0f
                                                                        val cw = presetGridCardWidthPx.takeIf { it > 0f } ?: 80f
                                                                        val ch = presetGridCardHeightPx.takeIf { it > 0f } ?: 80f
                                                                        val maxX = (presetGridViewportWidthPx - cw).coerceAtLeast(0f)
                                                                        val maxY = (presetGridViewportHeightPx - ch).coerceAtLeast(0f)
                                                                        presetGridFloatingX = (presetGridFingerXInViewport - presetGridDragXOffsetInItem).coerceIn(minX, maxX)
                                                                        presetGridFloatingY = (presetGridFingerYInViewport - presetGridDragYOffsetInItem).coerceIn(minY, maxY)

                                                                        val topDist = autoScrollThreshold - presetGridFloatingY
                                                                        val bottomDist = if (presetGridViewportHeightPx > 0f) {
                                                                            (presetGridFloatingY + ch) - (presetGridViewportHeightPx - autoScrollThreshold)
                                                                        } else 0f
                                                                        presetGridAutoScrollSpeed = when {
                                                                            topDist > 0 -> -((topDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                                            bottomDist > 0 -> ((bottomDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                                            else -> 0f
                                                                        }
                                                                        checkAndPerformPresetGridReorder()
                                                                    },
                                                                    onDragEnd = {
                                                                        val finalGrid = dragPreviewGridList
                                                                        dragPreviewGridList = null
                                                                        draggingPresetGridName = null
                                                                        presetGridAutoScrollSpeed = 0f
                                                                        if (finalGrid != null && finalGrid != filtered) {
                                                                            vm.commitBrushOrderFromView(preset.name, finalGrid.map { it.name })
                                                                        }
                                                                    },
                                                                    onDragCancel = {
                                                                        dragPreviewGridList = null
                                                                        draggingPresetGridName = null
                                                                        presetGridAutoScrollSpeed = 0f
                                                                    }
                                                                )
                                                            } else null

                                                            if (isTwoColumn) {
                                                                val strokePreviewBmp = rememberPresetStrokePreview(vm, preset)
                                                                PresetTwoColumnCard(
                                                                    preset = preset,
                                                                    isSelected = isSelected,
                                                                    isFav = vm.isFavoriteBrush(preset.id),
                                                                    isModified = vm.isBrushModified(preset.id),
                                                                    isBatchMode = isBatchMode,
                                                                    isChecked = preset.name in selectedPresets,
                                                                    strokePreview = strokePreviewBmp,
                                                                    onClick = {
                                                                        if (isBatchMode) {
                                                                            selectedPresets = if (preset.name in selectedPresets) {
                                                                                selectedPresets - preset.name
                                                                            } else {
                                                                                selectedPresets + preset.name
                                                                            }
                                                                        } else {
                                                                            if (isSelected) view = BrushView.Detail(preset.index)
                                                                            else vm.selectBrushPreset(preset.index)
                                                                        }
                                                                    },
                                                                    onLongClick = {
                                                                        if (!isBatchMode) {
                                                                            reorderPresetId = preset.id
                                                                        }
                                                                    },
                                                                    itemGestureModifier = itemGesture,
                                                                    modifier = Modifier
                                                                        .animateItem(
                                                                            fadeInSpec = null,
                                                                            fadeOutSpec = null,
                                                                            placementSpec = if (isDraggingThis) null else tween(120)
                                                                        )
                                                                        .graphicsLayer {
                                                                            if (isDraggingThis) alpha = 0.25f
                                                                        }
                                                                )
                                                            } else {
                                                                PresetGridCard(
                                                                    preset = preset,
                                                                    isSelected = isSelected,
                                                                    isModified = vm.isBrushModified(preset.id),
                                                                    isBatchMode = isBatchMode,
                                                                    isChecked = preset.name in selectedPresets,
                                                                    onClick = {
                                                                        if (isBatchMode) {
                                                                            selectedPresets = if (preset.name in selectedPresets) {
                                                                                selectedPresets - preset.name
                                                                            } else {
                                                                                selectedPresets + preset.name
                                                                            }
                                                                        } else {
                                                                            if (isSelected) view = BrushView.Detail(preset.index)
                                                                            else vm.selectBrushPreset(preset.index)
                                                                        }
                                                                    },
                                                                    onLongClick = {
                                                                        if (!isBatchMode) {
                                                                            reorderPresetId = preset.id
                                                                        }
                                                                    },
                                                                    itemGestureModifier = itemGesture,
                                                                    modifier = Modifier
                                                                        .animateItem(
                                                                            fadeInSpec = null,
                                                                            fadeOutSpec = null,
                                                                            placementSpec = if (isDraggingThis) null else tween(120)
                                                                        )
                                                                        .graphicsLayer {
                                                                            if (isDraggingThis) alpha = 0.25f
                                                                        }
                                                                )
                                                            }
                                                        }
                                                    }

                                                    // Floating grid card overlay
                                                    if (draggingPresetGridName != null) {
                                                        val draggedPreset = remember(draggingPresetGridName) {
                                                            (dragPreviewGridList ?: filtered).firstOrNull { it.name == draggingPresetGridName }
                                                        }
                                                        if (draggedPreset != null) {
                                                            val cardWidthDp = with(density) { (presetGridCardWidthPx.takeIf { it > 0f } ?: 80f).toDp() }
                                                            val cardHeightDp = with(density) { (presetGridCardHeightPx.takeIf { it > 0f } ?: 80f).toDp() }
                                                            PresetGridDragOverlay(
                                                                preset = draggedPreset,
                                                                offsetXProvider = { presetGridFloatingX },
                                                                offsetYProvider = { presetGridFloatingY },
                                                                cardWidthDp = if (cardWidthDp > 0.dp) cardWidthDp else 80.dp,
                                                                cardHeightDp = if (cardHeightDp > 0.dp) cardHeightDp else 96.dp,
                                                                isModified = vm.isBrushModified(draggedPreset.id),
                                                                isTwoColumn = isTwoColumn,
                                                                strokePreview = if (isTwoColumn) rememberPresetStrokePreview(vm, draggedPreset) else null
                                                            )
                                                        }
                                                    }

                                                    RevoTopRightScrollIndicator(
                                                        gridState = presetGridScrollState,
                                                        topPadding = 6.dp,
                                                        endPadding = 4.dp,
                                                        minOverflowRatio = 0.75f,
                                                        minOverflowDp = 180.dp,
                                                    )
                                                }
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .onGloballyPositioned { coordinates ->
                                                            presetListViewportHeightPx = coordinates.size.height.toFloat()
                                                        }
                                                ) {
                                                    val displayedListPresets = dragPreviewList ?: filtered
                                                    LazyColumn(
                                                        state = presetScrollState,
                                                        userScrollEnabled = draggingPresetName == null,
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .padding(horizontal = 8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        items(displayedListPresets, key = { it.name }, contentType = { "preset_list" }) { preset ->
                                                            val isSelected = preset.index == vm.brushPresetIndex
                                                            val isFav = vm.isFavoriteBrush(preset.id)
                                                            val isDraggingThis = draggingPresetName == preset.name
                                                            val pinnableContainer = LocalPinnableContainer.current
                                                            DisposableEffect(isDraggingThis, pinnableContainer) {
                                                                val handle = if (isDraggingThis) pinnableContainer?.pin() else null
                                                                onDispose { handle?.release() }
                                                            }
                                                            val canReorder = !isBatchMode && !isSearchActive && selectedCategory != BrushGroupIds.RECENT
                                                            val subtitleText = if (isSearchActive && searchQuery.isNotBlank() && selectedCategory == BrushGroupIds.ALL) {
                                                                brushCategoryDisplayName(context, preset.group)
                                                            } else null

                                                            val itemGesture = if (canReorder) {
                                                                Modifier.reorderDragGesture(
                                                                    key = preset.name,
                                                                    onTap = {
                                                                        if (isSelected) view = BrushView.Detail(preset.index)
                                                                        else vm.selectBrushPreset(preset.index)
                                                                    },
                                                                    onLongPressOnly = {
                                                                        dragPreviewList = null
                                                                        draggingPresetName = null
                                                                        presetListAutoScrollSpeed = 0f
                                                                        reorderPresetId = preset.id
                                                                    },
                                                                    onDragStart = { offset ->
                                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                        val itemInfo = presetScrollState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == preset.name }
                                                                        val itemTop = itemInfo?.offset?.toFloat()
                                                                            ?: (filtered.indexOfFirst { it.name == preset.name } * presetRowHeightPx)
                                                                        presetListDragYOffsetInItem = offset.y
                                                                        presetListFloatingY = itemTop
                                                                        presetListFingerYInViewport = itemTop + offset.y
                                                                        dragPreviewList = filtered
                                                                        draggingPresetName = preset.name
                                                                    },
                                                                    onDrag = { change, dragAmount ->
                                                                        presetListFingerYInViewport += dragAmount.y
                                                                        val minY = 0f
                                                                        val maxY = (presetListViewportHeightPx - presetRowHeightPx).coerceAtLeast(0f)
                                                                        presetListFloatingY = (presetListFingerYInViewport - presetListDragYOffsetInItem).coerceIn(minY, maxY)

                                                                        val topDist = autoScrollThreshold - presetListFloatingY
                                                                        val bottomDist = if (presetListViewportHeightPx > 0f) {
                                                                            (presetListFloatingY + presetRowHeightPx) - (presetListViewportHeightPx - autoScrollThreshold)
                                                                        } else 0f
                                                                        presetListAutoScrollSpeed = when {
                                                                            topDist > 0 -> -((topDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                                            bottomDist > 0 -> ((bottomDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                                            else -> 0f
                                                                        }
                                                                        checkAndPerformPresetListReorder()
                                                                    },
                                                                    onDragEnd = {
                                                                        val finalList = dragPreviewList
                                                                        dragPreviewList = null
                                                                        draggingPresetName = null
                                                                        presetListAutoScrollSpeed = 0f
                                                                        if (finalList != null && finalList != filtered) {
                                                                            vm.commitBrushOrderFromView(preset.name, finalList.map { it.name })
                                                                        }
                                                                    },
                                                                    onDragCancel = {
                                                                        dragPreviewList = null
                                                                        draggingPresetName = null
                                                                        presetListAutoScrollSpeed = 0f
                                                                    }
                                                                )
                                                            } else null

                                                            val strokePreviewBmp = if (vm.brushPanelViewMode.showsStrokePreview) {
                                                                rememberPresetStrokePreview(vm, preset)
                                                            } else null
                                                            PresetListRow(
                                                                preset = preset,
                                                                isSelected = isSelected,
                                                                isFav = isFav,
                                                                isModified = vm.isBrushModified(preset.id),
                                                                isBatchMode = isBatchMode,
                                                                isChecked = preset.name in selectedPresets,
                                                                subtitleText = subtitleText,
                                                                viewMode = vm.brushPanelViewMode,
                                                                strokePreview = strokePreviewBmp,
                                                                onClick = {
                                                                    if (isBatchMode) {
                                                                        selectedPresets = if (preset.name in selectedPresets) {
                                                                            selectedPresets - preset.name
                                                                        } else {
                                                                            selectedPresets + preset.name
                                                                        }
                                                                    } else {
                                                                        if (isSelected) view = BrushView.Detail(preset.index)
                                                                        else vm.selectBrushPreset(preset.index)
                                                                    }
                                                                },
                                                                onLongClick = {
                                                                    if (!isBatchMode) {
                                                                        reorderPresetId = preset.id
                                                                    }
                                                                },
                                                                onToggleFav = {
                                                                    vm.toggleFavoriteBrush(preset.id)
                                                                },
                                                                itemGestureModifier = itemGesture,
                                                                modifier = Modifier
                                                                    .animateItem(
                                                                        fadeInSpec = null,
                                                                        fadeOutSpec = null,
                                                                        placementSpec = if (isDraggingThis) null else tween(120)
                                                                    )
                                                                    .graphicsLayer {
                                                                        if (isDraggingThis) alpha = 0.25f
                                                                    }
                                                            )
                                                        }
                                                    }

                                                    // Floating list row overlay
                                                    if (draggingPresetName != null) {
                                                        val draggedPreset = remember(draggingPresetName) {
                                                            (dragPreviewList ?: filtered).firstOrNull { it.name == draggingPresetName }
                                                        }
                                                        if (draggedPreset != null) {
                                                            PresetListDragOverlay(
                                                                preset = draggedPreset,
                                                                offsetYProvider = { presetListFloatingY },
                                                                isFav = vm.isFavoriteBrush(draggedPreset.id),
                                                                isModified = vm.isBrushModified(draggedPreset.id),
                                                                viewMode = vm.brushPanelViewMode,
                                                                strokePreview = if (vm.brushPanelViewMode.showsStrokePreview) {
                                                                    BrushStrokePreviewCache.getFast(draggedPreset.id)
                                                                } else null,
                                                                modifier = Modifier.padding(horizontal = 12.dp)
                                                            )
                                                        }
                                                    }

                                                    RevoTopRightScrollIndicator(
                                                        listState = presetScrollState,
                                                        topPadding = 6.dp,
                                                        endPadding = 4.dp,
                                                        minOverflowRatio = 0.75f,
                                                        minOverflowDp = 180.dp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Bottom toolbar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .background(Morandi.panel.copy(alpha = opacity))
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isBatchMode) {
                                    val hasSelection = selectedPresets.isNotEmpty()
                                    Row(
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(8.dp))
                                            .background(if (hasSelection) Morandi.panelHi else Morandi.panelHi.copy(alpha = 0.4f))
                                            .clickable(enabled = hasSelection) { showBatchMoveDialog = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_folder),
                                            contentDescription = null,
                                            tint = if (hasSelection) Morandi.text else Morandi.subText.copy(alpha = 0.4f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            stringResource(R.string.brush_batch_move),
                                            color = if (hasSelection) Morandi.text else Morandi.subText.copy(alpha = 0.4f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }

                                    Spacer(Modifier.weight(1f))
                                    RevoTextButton(
                                        enabled = hasSelection,
                                        onClick = {
                                            exportSelection = BrushExportSelection(
                                                selectedCategory,
                                                vm.brushPresets.filter { it.name in selectedPresets },
                                            )
                                        },
                                    ) {
                                        Icon(painterResource(R.drawable.ic_export), null, Modifier.size(16.dp))
                                        Text(stringResource(R.string.common_export), fontSize = 11.sp)
                                    }
                                    Spacer(Modifier.weight(1f))

                                    Row(
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(8.dp))
                                            .background(if (hasSelection) Morandi.error.copy(alpha = 0.15f) else Morandi.panelHi.copy(alpha = 0.4f))
                                            .clickable(enabled = hasSelection) { showBatchDeleteConfirm = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_trash),
                                            contentDescription = null,
                                            tint = if (hasSelection) Morandi.error else Morandi.subText.copy(alpha = 0.4f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            stringResource(R.string.brush_batch_delete),
                                            color = if (hasSelection) Morandi.error else Morandi.subText.copy(alpha = 0.4f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(8.dp))
                                            .background(Morandi.panelHi.copy(alpha = 0.65f))
                                            .clickable { showNewBrushDialog = true }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(painterResource(R.drawable.ic_plus), contentDescription = null, tint = Morandi.icon, modifier = Modifier.size(13.dp))
                                        Text(stringResource(R.string.brush_action_new), color = Morandi.text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                    }

                                    Spacer(Modifier.width(8.dp))

                                    Row(
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(8.dp))
                                            .background(Morandi.panelHi.copy(alpha = 0.65f))
                                            .clickable { importBrushLauncher.launch(arrayOf("*/*")) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(painterResource(R.drawable.ic_export_tab), contentDescription = null, tint = Morandi.icon, modifier = Modifier.size(13.dp))
                                        Text(stringResource(R.string.brush_action_import), color = Morandi.text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                    }

                                    Spacer(Modifier.weight(1f))

                                    Text(
                                        pluralStringResource(R.plurals.brush_presets_count, filtered.size, filtered.size),
                                        color = Morandi.subText,
                                        fontSize = 11.5.sp,
                                    )

                                    Spacer(Modifier.width(8.dp))

                                    val isAlreadyLocated = selectedCategory == activePresetCategory && activePresetCategory != BrushGroupIds.ALL
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(Theme.cornerShape(8.dp))
                                            .background(if (isAlreadyLocated) Morandi.accent.copy(alpha = 0.18f) else Morandi.panelHi.copy(alpha = 0.65f))
                                            .clickable { locateCurrentPreset() },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_focus_view),
                                            contentDescription = stringResource(R.string.brush_locate_current_preset),
                                            tint = if (isAlreadyLocated) Morandi.accent else Morandi.icon,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }

                                    Spacer(Modifier.width(6.dp))

                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(Theme.cornerShape(8.dp))
                                            .background(Morandi.panelHi.copy(alpha = 0.65f))
                                            .clickable { showNewGroupDialog = true },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_folder_plus),
                                            contentDescription = stringResource(R.string.brush_action_new_group),
                                            tint = Morandi.icon,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is BrushView.Detail -> {
                        BrushPropertyPage(
                            vm = vm,
                            presetIndex = v.index,
                            onBack = { view = BrushView.List },
                            onReset = { pendingAction = BrushPresetAction.Reset(it) },
                            onOpenStudio = {
                                if (vm.brushPresetIndex != v.index) {
                                    vm.selectBrushPreset(v.index)
                                }
                                vm.brushStudioOpen = true
                                onClose()
                            },
                        )
                    }
                }
            }
        }
        }
    }
}

    if (embedded) {
        cardContent(modifier.fillMaxSize())
    } else {
        val isPinned = vm.panelPinningEnabled && vm.isBrushPanelPinned
        val offsetX = if (vm.panelPinningEnabled) vm.brushPanelOffset.x else 0f
        val offsetY = if (vm.panelPinningEnabled) vm.brushPanelOffset.y else 0f

        if (panelW > 0f && panelH > 0f) {
            topCenteredPillGrip(panelW, panelH, density.density, pillGripRect)
        }
        FloatingEdgeAnchorRebaseEffect(
            enabled = vm.panelPinningEnabled,
            isDragging = isDraggingPanel,
            anchor = vm.brushPanelAnchors.active,
            hostW = vm.floatingHostWidthPx,
            hostH = vm.floatingHostHeightPx,
            isLandscape = vm.isLandscapeMode,
            restX = restX,
            restY = restY,
            hasRestOrigin = hasRestOrigin,
            panelW = panelW,
            panelH = panelH,
            gripLeft = pillGripRect[0],
            gripTop = pillGripRect[1],
            gripW = pillGripRect[2],
            gripH = pillGripRect[3],
            keepInsidePx = 48f * density.density,
            currentOffset = vm.brushPanelOffset,
            out = panelClampOut,
            onApplyOffset = { vm.setBrushPanelOffsetResolved(it) },
        )

        val (baseAlign, basePaddingModifier) = if (vm.floatingUiConfig.enabled) {
            val hostPos = vm.floatingUiConfig.toolRailPosition
            val mDp = vm.floatingUiConfig.popupInwardMarginDp(hostPos).dp
            when (hostPos.edge) {
                com.reverie.paint.model.PanelEdge.LEFT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = mDp, top = 16.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterStart to Modifier.padding(start = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomStart to Modifier.padding(start = mDp, bottom = 16.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.RIGHT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopEnd to Modifier.padding(end = mDp, top = 16.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterEnd to Modifier.padding(end = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = mDp, bottom = 16.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.TOP -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = 16.dp, top = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.TopCenter to Modifier.padding(top = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.TopEnd to Modifier.padding(end = 16.dp, top = mDp)
                    }
                }
                com.reverie.paint.model.PanelEdge.BOTTOM -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.BottomStart to Modifier.padding(start = 16.dp, bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.BottomCenter to Modifier.padding(bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = 16.dp, bottom = mDp)
                    }
                }
            }
        } else {
            (if (vm.leftHandMode) Alignment.CenterEnd else Alignment.CenterStart) to
                (if (vm.leftHandMode) Modifier.padding(end = 48.dp) else Modifier.padding(start = 48.dp))
        }

        Box(
            modifier = modifier.fillMaxSize(),
        ) {
            if (!isPinned) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Transparent)
                        .noRippleClickable(onClose)
                        .systemHoverIcon(context),
                )
            }

            cardContent(
                Modifier
                    .align(baseAlign)
                    .then(basePaddingModifier)
                    .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                    .onSizeChanged { size ->
                        panelW = size.width.toFloat()
                        panelH = size.height.toFloat()
                    }
                    .onGloballyPositioned { coords ->
                        val rest = computeFloatingRestOrigin(
                            coords.positionInRoot(),
                            androidx.compose.ui.geometry.Offset(offsetX, offsetY),
                        )
                        restX = rest.x
                        restY = rest.y
                        hasRestOrigin = true
                    }
                    .then(
                        if (isPinned) Modifier.reportUiSlot(vm, UiPanelSlot.PINNED_BRUSH_PANEL) else Modifier
                    )
            )
        }

        // ---- dialogs -----------------------------------------------------
    }

    if (showNewBrushDialog) {
        TextInputGuard(vm)
        NewBrushPresetDialog(
            groups = categories.filter { it !in BrushGroupIds.PINNED },
            onDismiss = { showNewBrushDialog = false },
            onCreate = { name, group ->
                vm.createNewBrushPreset(name = name, group = group)
                showNewBrushDialog = false
            },
        )
    }
    if (renamePresetName != null) {
        TextInputGuard(vm)
        val rn = renamePresetName!!
        val pIdx = vm.brushPresets.firstOrNull { it.name == rn }?.index ?: -1
        RenameBrushPresetDialog(
            initialName = rn,
            onDismiss = { renamePresetName = null },
            onRename = { newName ->
                if (pIdx >= 0) {
                    vm.renameBrushPreset(pIdx, newName)
                }
                renamePresetName = null
            },
        )
    }
    if (showNewGroupDialog) {
        TextInputGuard(vm)
        NewBrushGroupDialog(
            existing = categories.filter { it !in BrushGroupIds.PINNED },
            onDismiss = { showNewGroupDialog = false },
            onCreate = { name ->
                if (vm.createBrushGroup(name)) {
                    selectedCategory = name
                }
                showNewGroupDialog = false
            },
        )
    }
    if (renameCategoryTarget != null) {
        TextInputGuard(vm)
        val cat = renameCategoryTarget!!
        RenameBrushGroupDialog(
            initialName = cat,
            onDismiss = { renameCategoryTarget = null },
            onRename = { newName ->
                vm.renameBrushGroup(cat, newName)
                if (selectedCategory == cat) selectedCategory = newName
                renameCategoryTarget = null
            },
        )
    }
    reorderPresetId?.let { id -> vm.brushPresets.firstOrNull { it.id == id } }?.let { preset ->
        val rp = preset.name
        ReorderBrushMenu(
            presetName = rp,
            isBuiltIn = preset.isBuiltIn,
            isFavorite = vm.isFavoriteBrush(preset.id),
            isModified = vm.isBrushModified(preset.id),
            onDismiss = {
                reorderPresetId = null
                dragPreviewList = null
                dragPreviewGridList = null
                draggingPresetName = null
                draggingPresetGridName = null
            },
            onToggleFavorite = { vm.toggleFavoriteBrush(preset.id) },
            onShare = { exportSelection = BrushExportSelection.single(preset) },
            onReset = { pendingAction = BrushPresetAction.Reset(preset) },
            onUp = { vm.moveBrushUp(rp) },
            onDown = { vm.moveBrushDown(rp) },
            onMoveGroup = { movePresetName = rp },
            onDuplicate = { vm.duplicateBrushPreset(preset.index) },
            onRename = { renamePresetName = rp },
            onDelete = { pendingAction = BrushPresetAction.Delete(preset) },
        )
    }
    pendingAction?.let { action ->
        BrushPresetActionDialog(vm, action, onDismiss = { pendingAction = null })
    }
    if (groupPendingDelete != null) {
        val grp = groupPendingDelete!!
        val failure = stringResource(R.string.brush_group_delete_failed)
        val presetsInGrp = remember(grp, vm.brushPresets) { vm.brushPresets.filter { it.group == grp } }
        val customCount = presetsInGrp.count { !it.isBuiltIn }
        val builtInCount = presetsInGrp.count { it.isBuiltIn }

        RevoDialogSurface(
            onDismissRequest = { groupPendingDelete = null },
            maxWidth = 360.dp,
        ) {
            Text(
                stringResource(R.string.brush_delete_group_title),
                color = Morandi.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.brush_delete_group_msg, brushCategoryDisplayName(grp)),
                color = Morandi.text,
                fontSize = 13.5.sp,
            )
            if (customCount > 0) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(8.dp))
                        .clickable { deleteGroupWithPresets = !deleteGroupWithPresets }
                        .padding(vertical = 4.dp)
                ) {
                    Checkbox(
                        checked = deleteGroupWithPresets,
                        onCheckedChange = { deleteGroupWithPresets = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = Morandi.accent,
                            uncheckedColor = Morandi.subText,
                            checkmarkColor = Color.White
                        ),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.brush_delete_group_with_presets, customCount),
                        color = Morandi.text,
                        fontSize = 12.5.sp
                    )
                }
            }
            if (builtInCount > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.brush_delete_group_builtin_note, builtInCount),
                    color = Morandi.subText,
                    fontSize = 11.5.sp
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = { groupPendingDelete = null }, contentColor = RevoTheme.colors.subText) {
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        vm.deleteBrushGroup(grp, deletePresets = customCount > 0 && deleteGroupWithPresets) { ok ->
                            if (ok && selectedCategory == grp) selectedCategory = BrushGroupIds.ALL
                            if (!ok) {
                                Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
                            }
                        }
                        groupPendingDelete = null
                    },
                    containerColor = RevoTheme.colors.error,
                    contentColor = Color.White,
                ) {
                    Text(stringResource(R.string.common_delete), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    exportSelection?.let { selection ->
        BrushBundleExportDialog(vm, selection, onDismiss = { exportSelection = null })
    }
    if (showBatchDeleteConfirm) {
        val targets = remember(selectedPresets) {
            vm.brushPresets.filter { it.name in selectedPresets }
        }
        val customCount = targets.count { !it.isBuiltIn }
        val builtInCount = targets.count { it.isBuiltIn }
        val msg = if (builtInCount > 0) {
            stringResource(R.string.brush_batch_delete_dialog_msg, customCount) + "\n" +
                stringResource(R.string.brush_batch_delete_builtin_skipped, builtInCount)
        } else {
            stringResource(R.string.brush_batch_delete_dialog_msg, customCount)
        }

        RevoConfirmDialog(
            icon = {
                Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp))
            },
            title = stringResource(R.string.brush_batch_delete_dialog_title),
            message = msg,
            cancelText = stringResource(R.string.common_cancel),
            confirmText = stringResource(R.string.common_delete),
            isDestructive = true,
            onConfirm = {
                val ids = targets.filterNot { it.isBuiltIn }.map { it.id }.toSet()
                val app = context.applicationContext
                vm.deleteBrushPresetsBatch(ids) { deleted ->
                    val text = if (deleted == ids.size) app.getString(R.string.brush_batch_delete_success, deleted)
                        else app.getString(R.string.brush_batch_delete_partial, deleted, ids.size - deleted)
                    Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
                }
                showBatchDeleteConfirm = false
                isBatchMode = false
                selectedPresets = emptySet()
            },
            onDismissRequest = { showBatchDeleteConfirm = false },
        )
    }
    if (showBatchMoveDialog) {
        MoveBrushGroupDialog(
            presetName = stringResource(R.string.brush_batch_selected_count, selectedPresets.size),
            groups = categories.filter { it !in BrushGroupIds.PINNED },
            onDismiss = { showBatchMoveDialog = false },
            onMove = { g ->
                vm.moveBrushPresetsBatch(selectedPresets.toList(), g)
                val appContext = context.applicationContext
                val groupName = brushCategoryDisplayName(appContext, g)
                android.widget.Toast.makeText(
                    appContext,
                    appContext.getString(R.string.brush_batch_move_success, selectedPresets.size, groupName),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                selectedCategory = g
                showBatchMoveDialog = false
                isBatchMode = false
                selectedPresets = emptySet()
            },
            title = stringResource(R.string.brush_batch_move_dialog_title),
        )
    }
    if (movePresetName != null) {
        MoveBrushGroupDialog(
            presetName = movePresetName!!,
            groups = categories.filter { it !in BrushGroupIds.PINNED },
            onDismiss = { movePresetName = null },
            onMove = { g ->
                vm.moveBrushToGroup(movePresetName!!, g)
                selectedCategory = g
                movePresetName = null
            },
        )
    }
}

@Composable
private fun PresetGridCard(
    preset: BrushPresetInfo,
    isSelected: Boolean,
    isModified: Boolean = false,
    isBatchMode: Boolean = false,
    isChecked: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    itemGestureModifier: Modifier? = null,
    modifier: Modifier = Modifier,
) {
    val cellBg = when {
        isBatchMode && isChecked -> Morandi.accent.copy(alpha = 0.28f)
        isSelected -> Morandi.accent.copy(alpha = 0.32f)
        else -> Morandi.panelHi.copy(alpha = 0.45f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(8.dp))
            .background(cellBg)
            .then(
                if (isSelected && !isBatchMode) {
                    Modifier.border(1.5.dp, Morandi.accent, Theme.cornerShape(8.dp))
                } else if (isBatchMode && isChecked) {
                    Modifier.border(1.5.dp, Morandi.accent.copy(alpha = 0.6f), Theme.cornerShape(8.dp))
                } else Modifier
            )
            .then(
                itemGestureModifier ?: Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            )
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(Theme.cornerShape(6.dp))
                .background(Morandi.panel.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = rememberPresetThumb(preset)
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = preset.name,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (isSelected && !isBatchMode) {
                                Modifier.graphicsLayer {
                                    scaleX = 1.04f
                                    scaleY = 1.04f
                                }
                            } else Modifier
                        )
                        .clip(Theme.cornerShape(6.dp)),
                )
            }
            if (isBatchMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(3.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (isChecked) Morandi.accent else Morandi.panel.copy(alpha = 0.85f))
                        .border(1.dp, if (isChecked) Morandi.accent else Morandi.hairline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (isChecked) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                }
            } else if (isModified) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(Morandi.accent)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            preset.name,
            color = if (isSelected && !isBatchMode) Morandi.accent else if (isBatchMode && isChecked) Morandi.text else Morandi.subText,
            fontSize = 10.sp,
            fontWeight = if ((isSelected && !isBatchMode) || (isBatchMode && isChecked)) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 1.dp)
        )
    }
}

@Composable
private fun StrokePreviewStrip(
    strokePreview: android.graphics.Bitmap?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(4.dp))
            .background(Morandi.panel.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        if (strokePreview != null) {
            Image(
                bitmap = strokePreview.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = ColorFilter.tint(tint),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(Morandi.subText.copy(alpha = 0.14f))
            )
        }
    }
}

@Composable
private fun PresetTwoColumnCard(
    preset: BrushPresetInfo,
    isSelected: Boolean,
    isFav: Boolean,
    isModified: Boolean = false,
    isBatchMode: Boolean = false,
    isChecked: Boolean = false,
    strokePreview: android.graphics.Bitmap? = null,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    itemGestureModifier: Modifier? = null,
    modifier: Modifier = Modifier,
) {
    val cellBg = when {
        isBatchMode && isChecked -> Morandi.accent.copy(alpha = 0.28f)
        isSelected -> Morandi.accent.copy(alpha = 0.30f)
        else -> Morandi.panelHi.copy(alpha = 0.38f)
    }
    val previewTint = if (isSelected && !isBatchMode) Morandi.accent else Morandi.text

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(Theme.cornerShape(8.dp))
            .background(cellBg)
            .then(
                if (isSelected && !isBatchMode) {
                    Modifier.border(1.5.dp, Morandi.accent, Theme.cornerShape(8.dp))
                } else if (isBatchMode && isChecked) {
                    Modifier.border(1.5.dp, Morandi.accent.copy(alpha = 0.6f), Theme.cornerShape(8.dp))
                } else Modifier
            )
            .then(
                itemGestureModifier ?: Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isBatchMode) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (isChecked) Morandi.accent else Color.Transparent)
                        .border(1.dp, if (isChecked) Morandi.accent else Morandi.hairline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (isChecked) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(9.dp)
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
            Box(
                modifier = Modifier.size(20.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = rememberPresetThumb(preset)
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = preset.name,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(Theme.cornerShape(4.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(Theme.cornerShape(4.dp))
                            .background(Morandi.panel.copy(alpha = 0.5f))
                    )
                }
                if (isModified) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(1.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Morandi.accent)
                    )
                }
            }
            Spacer(Modifier.width(5.dp))
            Text(
                preset.name,
                color = if (isSelected && !isBatchMode) Morandi.accent else Morandi.text,
                fontSize = 11.sp,
                fontWeight = if (isSelected && !isBatchMode) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isFav && !isBatchMode) {
                Spacer(Modifier.width(3.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_star_filled),
                    contentDescription = null,
                    tint = Morandi.accent,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
        StrokePreviewStrip(
            strokePreview = strokePreview,
            tint = previewTint,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PresetListRow(
    preset: BrushPresetInfo,
    isSelected: Boolean,
    isFav: Boolean,
    isModified: Boolean = false,
    isBatchMode: Boolean = false,
    isChecked: Boolean = false,
    subtitleText: String? = null,
    viewMode: BrushPanelViewMode = BrushPanelViewMode.LIST,
    strokePreview: android.graphics.Bitmap? = null,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onToggleFav: () -> Unit,
    itemGestureModifier: Modifier? = null,
    modifier: Modifier = Modifier,
) {
    val showStroke = viewMode.showsStrokePreview
    val showIcon = viewMode.showsPresetIcon
    val rowHeight = if (showStroke) 50.dp else 40.dp
    val cellBg = when {
        isBatchMode && isChecked -> Morandi.accent.copy(alpha = 0.28f)
        isSelected -> Morandi.accent.copy(alpha = 0.30f)
        else -> Morandi.panelHi.copy(alpha = 0.35f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
            .clip(Theme.cornerShape(8.dp))
            .background(cellBg)
            .then(
                if (isSelected && !isBatchMode) {
                    Modifier.border(1.5.dp, Morandi.accent, Theme.cornerShape(8.dp))
                } else if (isBatchMode && isChecked) {
                    Modifier.border(1.5.dp, Morandi.accent.copy(alpha = 0.6f), Theme.cornerShape(8.dp))
                } else Modifier
            )
            .then(
                itemGestureModifier ?: Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            )
            .padding(
                start = if (showIcon) 5.dp else 8.dp,
                end = if (showStroke) 6.dp else 4.dp,
                top = if (showStroke) 4.dp else 3.dp,
                bottom = if (showStroke) 4.dp else 3.dp,
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isBatchMode) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (isChecked) Morandi.accent else Color.Transparent)
                    .border(1.5.dp, if (isChecked) Morandi.accent else Morandi.hairline, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isChecked) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
        }

        if (showIcon) {
            val iconSize = if (showStroke) 40.dp else 34.dp
            val iconRadius = 6.dp
            Box(
                modifier = Modifier.size(iconSize),
                contentAlignment = Alignment.Center
            ) {
                val bmp = rememberPresetThumb(preset)
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = preset.name,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (isSelected && !isBatchMode) {
                                    Modifier.graphicsLayer {
                                        scaleX = 1.05f
                                        scaleY = 1.05f
                                    }
                                } else Modifier
                            )
                            .clip(Theme.cornerShape(iconRadius))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(Theme.cornerShape(iconRadius))
                            .background(Morandi.panelHi)
                    )
                }
                if (isModified) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Morandi.accent)
                    )
                }
            }
            Spacer(Modifier.width(if (showStroke) 7.dp else 8.dp))
        }

        val context = LocalContext.current
        val translatedName = BrushPresetTranslations.getTranslatedDisplayName(context, preset.name)
        val inUseText = if (isSelected && !isBatchMode) stringResource(R.string.brush_in_use_hint) else null
        val fullSubtitle = remember(translatedName, inUseText, subtitleText) {
            val parts = mutableListOf<String>()
            if (translatedName != null) {
                parts.add(translatedName)
            }
            if (inUseText != null) {
                parts.add(inUseText)
            }
            if (subtitleText != null) {
                parts.add(subtitleText)
            }
            if (parts.isNotEmpty()) parts.joinToString(" · ") else null
        }

        if (showStroke) {
            val primaryColor = if (isSelected && !isBatchMode) Morandi.accent else Morandi.text
            val secondaryColor = if (isSelected && !isBatchMode) {
                Morandi.accent.copy(alpha = 0.8f)
            } else {
                Morandi.subText.copy(alpha = 0.72f)
            }
            val titleText = remember(preset.name, fullSubtitle, primaryColor, secondaryColor, isSelected, isBatchMode) {
                buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            color = primaryColor,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected && !isBatchMode) FontWeight.Bold else FontWeight.Medium,
                        )
                    ) {
                        append(preset.name)
                    }
                    if (fullSubtitle != null) {
                        withStyle(
                            SpanStyle(
                                color = secondaryColor,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Normal,
                            )
                        ) {
                            append("  ")
                            append(fullSubtitle)
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!showIcon && isModified) {
                        Box(
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(Morandi.accent)
                        )
                    }
                    Text(
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!isBatchMode) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onToggleFav),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(if (isFav) R.drawable.ic_star_filled else R.drawable.ic_star),
                                contentDescription = stringResource(if (isFav) R.string.brush_fav_remove else R.string.brush_fav_add),
                                tint = if (isFav) Morandi.accent else Morandi.subText.copy(alpha = 0.30f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                val previewTint = if (isSelected && !isBatchMode) Morandi.accent else Morandi.text
                StrokePreviewStrip(
                    strokePreview = strokePreview,
                    tint = previewTint,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            Column(Modifier.weight(1f)) {
                Text(
                    preset.name,
                    color = if (isSelected && !isBatchMode) Morandi.accent else Morandi.text,
                    fontSize = 11.5.sp,
                    fontWeight = if (isSelected && !isBatchMode) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (fullSubtitle != null) {
                    Text(
                        fullSubtitle,
                        color = if (isSelected && !isBatchMode) Morandi.accent.copy(alpha = 0.85f) else Morandi.subText.copy(alpha = 0.75f),
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Star button (hidden in batch mode)
            if (!isBatchMode) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleFav),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(if (isFav) R.drawable.ic_star_filled else R.drawable.ic_star),
                        contentDescription = stringResource(if (isFav) R.string.brush_fav_remove else R.string.brush_fav_add),
                        tint = if (isFav) Morandi.accent else Morandi.subText.copy(alpha = 0.35f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BrushHeaderActionButton(
    iconRes: Int,
    contentDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(Theme.cornerShape(7.dp))
            .background(
                if (highlighted) Morandi.accent.copy(alpha = 0.16f)
                else Morandi.panelHi.copy(alpha = 0.5f),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = if (highlighted) Morandi.accent else Morandi.icon,
            modifier = Modifier.size(15.dp),
        )
    }
}

/** Long-press menu for categories: move up/down, rename, delete. */
