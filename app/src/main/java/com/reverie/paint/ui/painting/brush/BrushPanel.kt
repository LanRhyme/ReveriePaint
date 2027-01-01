/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.transition.PanelContent
import com.reverie.paint.ui.painting.ExternalPinnedPanelTopBar
import com.reverie.paint.ui.painting.FloatingEdgeAnchorRebaseEffect
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.painting.clampFloatingDragOffset
import com.reverie.paint.ui.painting.computeFloatingRestOrigin
import com.reverie.paint.ui.painting.topCenteredPillGrip
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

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
    val context = LocalContext.current
    val rawCategories = remember(vm.brushPresets, vm.customBrushGroups) {
        val groupsFromPresets = vm.brushPresets.map { it.group }
            .filter { it.isNotBlank() && it !in BrushGroupIds.PINNED }.distinct()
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
    val selectedCategory = vm.brushPanelSelectedCategory
    var showNewGroupDialog by remember { mutableStateOf(false) }
    var showNewBrushDialog by remember { mutableStateOf(false) }
    var renamePresetName by remember { mutableStateOf<String?>(null) }
    var groupPendingDelete by remember { mutableStateOf<String?>(null) }
    var deleteGroupWithPresets by remember { mutableStateOf(true) }
    var mode by remember { mutableStateOf(BrushShelfMode.Browse) }
    val isBatchMode = mode == BrushShelfMode.Batch
    var selectedPresets by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var exportSelection by remember { mutableStateOf<BrushExportSelection?>(null) }
    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var renameCategoryTarget by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<BrushPresetAction?>(null) }
    var movePresetName by remember { mutableStateOf<String?>(null) }
    var reorderPresetId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    var focusSearch by remember { mutableStateOf(false) }

    fun switchMode(next: BrushShelfMode) {
        if (mode == BrushShelfMode.Search && next != mode) focus.clearFocus()
        focusSearch = next == BrushShelfMode.Search
        if (next != BrushShelfMode.Search) searchQuery = ""
        selectedPresets = emptySet()
        mode = next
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

    if (view == BrushView.List && mode != BrushShelfMode.Browse) {
        if (mode == BrushShelfMode.Search) TextInputGuard(vm)
        BackHandler { switchMode(BrushShelfMode.Browse) }
    }
    val categoryScrollState = rememberLazyGridState(
        initialFirstVisibleItemIndex = vm.brushCategoryScrollIndex,
        initialFirstVisibleItemScrollOffset = vm.brushCategoryScrollOffset
    )

    DisposableEffect(categoryScrollState) {
        onDispose {
            vm.brushCategoryScrollIndex = categoryScrollState.firstVisibleItemIndex
            vm.brushCategoryScrollOffset = categoryScrollState.firstVisibleItemScrollOffset
            vm.persistBrushPanelState()
        }
    }

    val shelfState = rememberBrushShelfState(vm, selectedCategory, searchQuery.isNotBlank())
    val currentActivePreset = remember(vm.brushPresetIndex, vm.brushPresets) {
        vm.brushPresets.brushAtNativeIndex(vm.brushPresetIndex)
    }
    val activePresetCategory = currentActivePreset?.group?.ifBlank { BrushGroupIds.ALL } ?: BrushGroupIds.ALL
    var locating by remember { mutableStateOf<BrushPresetInfo?>(null) }
    val locateCurrentPreset: () -> Unit = {
        if (currentActivePreset != null) {
            switchMode(BrushShelfMode.Browse)
            vm.updateBrushPanelCategory(activePresetCategory)
            locating = currentActivePreset
        }
    }
    // 分组变化后再取得新视口。未挂载的旧列表不参与定位。
    LaunchedEffect(locating, shelfState) {
        val target = locating ?: return@LaunchedEffect
        try {
            val group = target.group.ifBlank { BrushGroupIds.ALL }
            if (selectedCategory != group) return@LaunchedEffect
            val index = vm.brushPresets.asSequence()
                .filter { group == BrushGroupIds.ALL || it.group == group }
                .indexOfFirst { it.id == target.id }
            if (index < 0) return@LaunchedEffect
            val cat = categories.indexOf(group)
            coroutineScope {
                if (cat >= 0) launch { categoryScrollState.revealBrush(cat) }
                shelfState.revealBrush(index)
            }
            val groupName = brushCategoryDisplayName(context, group)
            val message = context.getString(R.string.brush_located_toast, groupName)
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        } finally {
            if (locating == target) locating = null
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

    LaunchedEffect(view) {
        vm.brushPanelDetailIndex = (view as? BrushView.Detail)?.index
        vm.persistBrushPanelState()
    }
    val panelShape = Theme.cornerShape(16.dp)
    val density = LocalDensity.current
    val baseStartOffsetPx = remember(density) { with(density) { 48.dp.roundToPx() } }
    @Composable
    fun GroupMenu(category: String, expanded: Boolean, dismiss: () -> Unit) {
        val pinned = category in BrushGroupIds.PINNED
        val index = categories.indexOf(category)
        CategoryDropdownMenu(
            expanded = expanded,
            categoryName = category,
            isBuiltIn = pinned || vm.isBuiltInGroup(category),
            isSpecialPinned = pinned,
            canMoveUp = !pinned && index > BrushGroupIds.PINNED.size,
            canMoveDown = !pinned && index in BrushGroupIds.PINNED.size until categories.lastIndex,
            onDismiss = dismiss,
            onMoveUp = { vm.moveCategoryUp(category, categories) },
            onMoveDown = { vm.moveCategoryDown(category, categories) },
            onExportGroup = { exportSelection = vm.brushExportSelection(category) },
            onBatchManage = {
                if (category != selectedCategory) vm.updateBrushPanelCategory(category)
                switchMode(BrushShelfMode.Batch)
            },
            onRename = { renameCategoryTarget = category },
            onDelete = {
                deleteGroupWithPresets = true
                groupPendingDelete = category
            },
        )
    }

    @Composable
    fun Library(panel: RevoFlightScope, linkDetail: Boolean) {
        val filtered = rememberBrushResults(vm, selectedCategory, searchQuery)
        val all = isBatchMode && filtered.isNotEmpty() && filtered.all { it.id in selectedPresets }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                BrushCategoryRail(
                    categories, selectedCategory, categoryScrollState,
                    onSelect = {
                        vm.updateBrushPanelCategory(it)
                        if (isBatchMode) switchMode(BrushShelfMode.Browse)
                    },
                    onReorder = vm::commitCategoryOrder,
                ) { category, expanded, dismiss ->
                    GroupMenu(category, expanded, dismiss)
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    BrushShelfHeader(
                        mode = mode, autoFocus = focusSearch, query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        count = selectedPresets.size, allSelected = all,
                        toggleAll = { selectedPresets = if (all) emptySet() else filtered.map { it.id }.toSet() },
                        done = { switchMode(BrushShelfMode.Browse) },
                    ) {
                        BrushShelfTitle(
                            category = selectedCategory,
                            view = vm.brushPanelViewMode,
                            onSearch = { switchMode(BrushShelfMode.Search) },
                            onLayout = { layout ->
                                if (layout != vm.brushPanelViewMode) {
                                    shelfState.preserveBrushPosition(layout, currentActivePreset)
                                    vm.updateBrushPanelViewMode(layout)
                                }
                            },
                        ) { expanded, dismiss -> GroupMenu(selectedCategory, expanded, dismiss) }
                    }
                    val area = Modifier.fillMaxWidth().weight(1f)
                    if (filtered.isEmpty()) {
                        EmptyBrushShelf(vm, selectedCategory, searchQuery, area)
                    } else {
                        BrushPresetShelf(
                            vm = vm,
                            presets = filtered,
                            state = shelfState,
                            canReorder = mode == BrushShelfMode.Browse && selectedCategory != BrushGroupIds.RECENT,
                            showGroup = searchQuery.isNotBlank() && selectedCategory == BrushGroupIds.ALL,
                            batch = isBatchMode,
                            checkedIds = selectedPresets,
                            panel = panel,
                            detailIndex = (view as? BrushView.Detail)?.index,
                            linkDetail = linkDetail,
                            onClick = { preset ->
                                when {
                                    isBatchMode -> selectedPresets = if (preset.id in selectedPresets) {
                                        selectedPresets - preset.id
                                    } else selectedPresets + preset.id
                                    preset.index == vm.brushPresetIndex -> {
                                        if (mode == BrushShelfMode.Search) {
                                            focusSearch = false
                                            focus.clearFocus()
                                        }
                                        view = BrushView.Detail(preset.index)
                                    }
                                    else -> vm.selectBrushPreset(preset.index)
                                }
                            },
                            onMenu = { reorderPresetId = it },
                            modifier = area,
                        )
                    }
                }
            }
            BrushShelfFooter(
                batch = isBatchMode,
                opacity = opacity,
                count = filtered.size,
                located = selectedCategory == activePresetCategory && activePresetCategory != BrushGroupIds.ALL,
                onNewBrush = { showNewBrushDialog = true },
                onImport = { importBrushLauncher.launch(arrayOf("*/*")) },
                onLocate = locateCurrentPreset,
                onNewGroup = { showNewGroupDialog = true },
            ) {
                BrushBatchFooter(
                    enabled = isBatchMode && selectedPresets.isNotEmpty(),
                    onMove = { showBatchMoveDialog = true },
                    onExport = {
                        val targets = vm.brushPresets.filter { it.id in selectedPresets }
                        exportSelection = BrushExportSelection(selectedCategory, targets)
                    },
                    onDelete = { showBatchDeleteConfirm = true },
                )
            }
        }
    }

    @Composable
    fun Pages() {
        RevoFlightHost(Modifier.fillMaxSize().clipToBounds()) {
            val panel = this
            val linkDetail = vm.brushPanelViewMode.showsPresetIcon &&
                vm.brushPropertyScrollValue < with(density) { 86.dp.roundToPx() }
            PanelContent(
                targetState = view,
                depth = { if (it is BrushView.Detail) 1 else 0 },
                label = "brushPages",
                resize = false,
            ) { page ->
                when (page) {
                    BrushView.List -> Library(panel, linkDetail)
                    is BrushView.Detail -> {
                        BrushPropertyPage(
                            vm = vm,
                            presetIndex = page.index,
                            onBack = { view = BrushView.List },
                            onReset = { pendingAction = BrushPresetAction.Reset(it) },
                            thumbnail = { preset ->
                                if (linkDetail && page.index == vm.brushPresetIndex) {
                                    Modifier.brushThumb(panel, preset.id, mode = null, active = view == page)
                                } else Modifier
                            },
                            onOpenStudio = {
                                if (vm.brushPresetIndex != page.index) vm.selectBrushPreset(page.index)
                                vm.brushStudioOpen = true
                                onClose()
                            },
                        )
                    }
                }
            }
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
                Pages()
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
                    vm.updateBrushPanelCategory(name)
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
                if (vm.renameBrushGroup(cat, newName) && selectedCategory == cat) {
                    vm.updateBrushPanelCategory(newName)
                }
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
            onDismiss = { reorderPresetId = null },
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
                            if (ok && vm.brushPanelSelectedCategory == grp) {
                                vm.updateBrushPanelCategory(BrushGroupIds.ALL)
                            }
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
        val targets = remember(selectedPresets, vm.brushPresets) {
            vm.brushPresets.filter { it.id in selectedPresets }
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
                switchMode(BrushShelfMode.Browse)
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
                val names = vm.brushPresets.filter { it.id in selectedPresets }.map { it.name }
                vm.moveBrushPresetsBatch(names, g)
                val appContext = context.applicationContext
                val groupName = brushCategoryDisplayName(appContext, g)
                android.widget.Toast.makeText(
                    appContext,
                    appContext.getString(R.string.brush_batch_move_success, selectedPresets.size, groupName),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                vm.updateBrushPanelCategory(g)
                showBatchMoveDialog = false
                switchMode(BrushShelfMode.Browse)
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
                vm.updateBrushPanelCategory(g)
                movePresetName = null
            },
        )
    }
}
