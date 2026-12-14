/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.glassBorder
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import com.reverie.paint.ui.painting.TextInputGuard
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.ui.painting.FloatingEdgeAnchorRebaseEffect
import com.reverie.paint.ui.painting.clampFloatingDragOffset
import com.reverie.paint.ui.painting.computeFloatingRestOrigin
import com.reverie.paint.ui.painting.topCenteredPillGrip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.mutableStateListOf
import android.widget.Toast
import com.reverie.paint.ui.components.DragPillHandle
import com.reverie.paint.ui.components.PanelCloseButton
import com.reverie.paint.ui.components.PinButton
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.systemHoverIcon
import kotlin.math.abs
import kotlin.math.roundToInt


private fun Boolean?.orFalse() = this ?: false

internal enum class DropMode { Above, OnGroup }

/** Panel sub-view: the detail page replaces the list inside the same panel. */
private sealed interface LayerView {
    data object List : LayerView

    data class Detail(
        val index: Int,
    ) : LayerView

    data class BlendModes(
        val index: Int,
        /** true = 从图层列表行内标签直接进来, 返回时回列表而不是图层详情页 */
        val fromList: Boolean = false,
    ) : LayerView

    data class Filters(
        val indices: kotlin.collections.List<Int>,
    ) : LayerView {
        constructor(index: Int) : this(kotlin.collections.listOf(index))
        val index: Int get() = indices.firstOrNull() ?: 0
    }

    data class FilterAdjust(
        val indices: kotlin.collections.List<Int>,
        val filterId: Int,
        val filterName: String,
    ) : LayerView {
        constructor(index: Int, filterId: Int, filterName: String) : this(kotlin.collections.listOf(index), filterId, filterName)
        val index: Int get() = indices.firstOrNull() ?: 0
    }

    /** 创建流: 先选滤镜再建层 (避免全零参数建层即污染画布)。 */
    data object FiltersCreate : LayerView
}

private fun LayerView.navDepth(): Int = when (this) {
    is LayerView.List -> 0
    is LayerView.Detail -> 1
    is LayerView.FiltersCreate -> 1
    is LayerView.BlendModes -> if (fromList) 1 else 2
    is LayerView.Filters -> if (indices.size <= 1) 2 else 1
    is LayerView.FilterAdjust -> 3
}

/**
 * Layer panel (画世界 Pro style)
 *
 * Sub-page navigation inside one panel:
 * - list page: layer rows, top actions, swipe drawer
 * - detail page (tap the selected layer): blend mode row, opacity slider,
 *   vertical operation list
 * - blend-modes / filters sub pages
 *
 * UI is driven by [PaintViewModel.layers] (Compose state mirrored from C++)
 * so every structure change is immediately visible.
 */

@Composable
fun LayerPanel(
    vm: PaintViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    opacity: Float = 0.95f,
    hazeState: HazeState? = null,
    initialTargetFilters: List<Int>? = null,
    initialFilterCategoryId: String? = null,
    onStartFilterSession: ((FilterSession) -> Unit)? = null,
    initialDetailLayerId: Long? = null,
    onInitialDetailConsumed: () -> Unit = {},
    /** 未钉住时是否处于无遮罩 (画布可落笔) 的滤镜调节页; 宿主据此决定是否挡真墨按住。 */
    onCanvasPassThroughChanged: (Boolean) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    var view by remember(initialTargetFilters) {
        mutableStateOf<LayerView>(
            if (initialTargetFilters != null && initialTargetFilters.isNotEmpty()) {
                LayerView.Filters(initialTargetFilters)
            } else {
                LayerView.List
            }
        )
    }
    var renameTarget by remember { mutableStateOf<LayerRenameTarget?>(null) }
    var openedDirectlyToDetail by remember { mutableStateOf(false) }

    // One-shot navigation from Quick Layers, also while this panel is already pinned open.
    // Resolve by ID here rather than retaining an index across an asynchronous layer refresh.
    LaunchedEffect(initialDetailLayerId) {
        val id = initialDetailLayerId ?: return@LaunchedEffect
        val target = vm.layers.firstOrNull { it.id == id }
        if (target != null) {
            openedDirectlyToDetail = true
            view = LayerView.Detail(target.index)
        } else {
            openedDirectlyToDetail = false
            view = LayerView.List
        }
        onInitialDetailConsumed()
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val config = LocalConfiguration.current
    val panelShape = Theme.cornerShape(14.dp)
    val density = LocalDensity.current
    val baseEndOffsetPx = remember(density) { with(density) { (-8).dp.roundToPx() } }
    val baseTopOffsetPx = remember(density) { with(density) { 44.dp.roundToPx() } }

    val isFilterAdjust = view is LayerView.FilterAdjust
    val latestPassThroughCb by rememberUpdatedState(onCanvasPassThroughChanged)
    // 先登记孔径 (本帧布局), 再放开按住 (效果在布局后执行, 宿主下一帧重组)。
    LaunchedEffect(isFilterAdjust) { latestPassThroughCb(isFilterAdjust) }
    DisposableEffect(Unit) {
        onDispose {
            latestPassThroughCb(false)
            vm.layerPanelMeasuredBounds = null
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
            modifier =
                cardModifier
                    .systemHoverIcon(context)
                    .width(300.dp)
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 3 / 4).dp)
                    .clip(panelShape)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached && vm.onboardingActive) {
                            val bounds = coords.boundsInRoot()
                            if (bounds.width > 20f && bounds.height > 20f) {
                                val prev = vm.layerPanelMeasuredBounds
                                if (prev == null ||
                                    kotlin.math.abs(prev.left - bounds.left) > 0.5f ||
                                    kotlin.math.abs(prev.top - bounds.top) > 0.5f ||
                                    kotlin.math.abs(prev.right - bounds.right) > 0.5f ||
                                    kotlin.math.abs(prev.bottom - bounds.bottom) > 0.5f
                                ) {
                                    vm.layerPanelMeasuredBounds = bounds
                                }
                            }
                        }
                    }
                    .evadablePanelSurface(
                        vm = vm,
                        slot = UiPanelSlot.PINNED_LAYER_PANEL,
                        shape = panelShape,
                        baseOpacity = opacity,
                        hazeState = hazeState,
                        isBarStyle = true,
                        drawBorder = vm.panelPinningEnabled && vm.isLayerPanelPinned,
                    )
                    .evadablePanelContent(vm, UiPanelSlot.PINNED_LAYER_PANEL)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
        ) {
            // Header Bar: Drag Handle Pill in center, Pin Button & Close Button on right (only when enabled)
            if (vm.panelPinningEnabled) {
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

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
                ) {
                    DragPillHandle(
                        onDragStart = { isDraggingPanel = true },
                        onDrag = { dragAmount ->
                            topCenteredPillGrip(panelW, panelH, density.density, pillGripRect)
                            val nextOffset = clampFloatingDragOffset(
                                restX = restX,
                                restY = restY,
                                currentOffset = vm.layerPanelOffset,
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
                            vm.setLayerPanelOffsetResolved(nextOffset)
                        },
                        onDragEnd = {
                            isDraggingPanel = false
                            if (hostW > 0f && hostH > 0f && panelW > 0f && panelH > 0f) {
                                captureEdgeAnchor(
                                    restX + vm.layerPanelOffset.x,
                                    restY + vm.layerPanelOffset.y,
                                    panelW,
                                    panelH,
                                    hostW,
                                    hostH,
                                )?.let { vm.layerPanelAnchors.setForOrientation(vm.isLandscapeMode, it) }
                            }
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PinButton(
                            isPinned = vm.isLayerPanelPinned,
                            onClick = {
                                vm.isLayerPanelPinned = !vm.isLayerPanelPinned
                                if (!vm.isLayerPanelPinned) {
                                    vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                                }
                                Toast.makeText(
                                    context,
                                    if (vm.isLayerPanelPinned) context.getString(R.string.layer_pin_hint) else context.getString(R.string.layer_unpin_hint),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                        if (vm.isLayerPanelPinned) {
                            PanelCloseButton(onClose = onClose)
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = view,
                transitionSpec = {
                    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        val targetDepth = targetState.navDepth()
                        val initialDepth = initialState.navDepth()
                        when {
                            targetDepth > initialDepth ->
                                (slideInHorizontally(Motion.enterSpring()) { it } + fadeIn(Motion.enterSpring()))
                                    .togetherWith(slideOutHorizontally(Motion.exitTween(150)) { -it / 3 } + fadeOut(Motion.exitTween(120)))
                            targetDepth < initialDepth ->
                                (slideInHorizontally(Motion.enterSpring()) { -it / 3 } + fadeIn(Motion.enterSpring()))
                                    .togetherWith(slideOutHorizontally(Motion.exitTween(150)) { it } + fadeOut(Motion.exitTween(120)))
                            else ->
                                fadeIn(Motion.enterSpring()) togetherWith fadeOut(Motion.exitTween(120))
                        }
                    }
                },
                label = "layerPages",
            ) { v ->
                when (v) {
                    is LayerView.List -> {
                        LayerListView(
                            vm = vm,
                            onOpenDetail = { view = LayerView.Detail(it) },
                            onOpenFilters = { view = LayerView.Filters(it) },
                            onOpenCreateFilter = { view = LayerView.FiltersCreate },
                            onRenameLayer = { idx, name -> renameTarget = LayerRenameTarget(idx, name) },
                            onOpenBlendModes = { view = LayerView.BlendModes(it, fromList = true) },
                            listState = listState,
                        )
                    }

                    is LayerView.Detail -> {
                        LayerDetailPage(
                            vm = vm,
                            index = v.index,
                            onBack = {
                                if (openedDirectlyToDetail) {
                                    openedDirectlyToDetail = false
                                    onClose()
                                } else {
                                    view = LayerView.List
                                }
                            },
                            onOpenBlendModes = { view = LayerView.BlendModes(v.index) },
                            onOpenFilters = { view = LayerView.Filters(v.index) },
                            onOpenFilterAdjust = { filterId, filterName ->
                                if (onStartFilterSession != null) {
                                    onStartFilterSession(FilterSession(listOf(v.index), filterId, filterName))
                                    onClose()
                                } else {
                                    view = LayerView.FilterAdjust(listOf(v.index), filterId, filterName)
                                }
                            },
                            onRename = { renameTarget = LayerRenameTarget(v.index, it) },
                        )
                    }

                    is LayerView.BlendModes -> {
                        BlendModesPage(
                            vm = vm,
                            index = v.index,
                            // 从列表行内标签进来时回列表; 从详情页进来时回详情页
                            onBack = {
                                view = if (v.fromList) LayerView.List else LayerView.Detail(v.index)
                            },
                        )
                    }

                    is LayerView.Filters -> {
                        FiltersPage(
                            vm = vm,
                            indices = v.indices,
                            initialCategoryId = initialFilterCategoryId,
                            onClosePanel = onClose,
                            onBack = {
                                if (v.indices.size == 1) {
                                    view = LayerView.Detail(v.index)
                                } else {
                                    view = LayerView.List
                                }
                            },
                            onSelectFilter = { filterId, filterName ->
                                if (onStartFilterSession != null) {
                                    onStartFilterSession(FilterSession(v.indices, filterId, filterName))
                                    onClose()
                                } else {
                                    view = LayerView.FilterAdjust(v.indices, filterId, filterName)
                                }
                            }
                        )
                    }

                    is LayerView.FilterAdjust -> {
                        FilterAdjustPage(
                            vm = vm,
                            indices = v.indices,
                            filterId = v.filterId,
                            filterName = v.filterName,
                            onBack = { view = LayerView.Filters(v.indices) },
                            onDone = {
                                openedDirectlyToDetail = false
                                view = LayerView.List
                            }
                        )
                    }

                    is LayerView.FiltersCreate -> {
                        FiltersPage(
                            vm = vm,
                            indices = emptyList(),
                            initialCategoryId = initialFilterCategoryId,
                            onBack = { view = LayerView.List },
                            onSelectFilter = { filterId, filterName ->
                                val st = FilterAdjustState()
                                val ap = adjustParamsOf(st, filterId)
                                val lut: ByteArray? = when (filterId) {
                                    13 -> st.buildAdjustmentCurvesLut()
                                    30 -> st.buildAdjustmentGradientLut()
                                    else -> null
                                }
                                vm.addAdjustmentLayer(
                                    name = "${context.getString(R.string.layer_tag_filter_prefix)}$filterName",
                                    filterType = filterId,
                                    p1 = ap?.p1 ?: 0.0,
                                    p2 = ap?.p2 ?: 0.0,
                                    p3 = ap?.p3 ?: 0.0,
                                    p4 = ap?.p4 ?: 0.0,
                                    lut = lut,
                                ) { newIdx ->
                                    if (onStartFilterSession != null) {
                                        onStartFilterSession(FilterSession(listOf(newIdx), filterId, filterName))
                                        onClose()
                                    } else {
                                        view = LayerView.FilterAdjust(listOf(newIdx), filterId, filterName)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    val isPinned = vm.panelPinningEnabled && vm.isLayerPanelPinned
    val offsetX = if (vm.panelPinningEnabled) vm.layerPanelOffset.x else 0f
    val offsetY = if (vm.panelPinningEnabled) vm.layerPanelOffset.y else 0f

    if (panelW > 0f && panelH > 0f) {
        topCenteredPillGrip(panelW, panelH, density.density, pillGripRect)
    }
    FloatingEdgeAnchorRebaseEffect(
        enabled = vm.panelPinningEnabled,
        isDragging = isDraggingPanel,
        anchor = vm.layerPanelAnchors.active,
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
        currentOffset = vm.layerPanelOffset,
        out = panelClampOut,
        onApplyOffset = { vm.setLayerPanelOffsetResolved(it) },
    )

    val (baseAlign, basePaddingModifier) = if (vm.floatingUiConfig.enabled) {
        val hostPos = vm.floatingUiConfig.topBarPosition
        val mDp = vm.floatingUiConfig.popupInwardMarginDp(hostPos).dp
        when (hostPos.edge) {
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
        }
    } else {
        (if (vm.leftHandMode) Alignment.TopStart else Alignment.TopEnd) to
            (if (vm.leftHandMode) Modifier.padding(start = 8.dp, top = 44.dp) else Modifier.padding(end = 8.dp, top = 44.dp))
    }

    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        if (!isPinned && !isFilterAdjust) {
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
                        Offset(offsetX, offsetY),
                    )
                    restX = rest.x
                    restY = rest.y
                    hasRestOrigin = true
                }
                .then(
                    if (isPinned) Modifier.reportUiSlot(vm, UiPanelSlot.PINNED_LAYER_PANEL)
                    else if (isFilterAdjust) Modifier.reportUiSlot(vm, UiPanelSlot.LAYER_FILTER_ADJUST_CARD)
                    else Modifier
                )
        )
    }

    renameTarget?.let { target ->
        RenameDialog(
            vm = vm,
            initial = target.name,
            onConfirm = { newName ->
                if (target.index >= 0) vm.renameLayer(target.index, newName)
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }

    if (vm.show3DModelPicker) {
        Model3DPickerSheet(
            vm = vm,
            onDismiss = { vm.show3DModelPicker = false },
        )
    }
}

// ---------------------------------------------------------------------------
// List page
// ---------------------------------------------------------------------------


@Composable
internal fun TopIcon(
    resId: Int,
    desc: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clip(Theme.cornerShape(8.dp))
                .background(if (active) Morandi.accent.copy(alpha = 0.20f) else Color.Transparent)
                .then(
                    if (active) Modifier.border(1.dp, Morandi.accent.copy(alpha = 0.35f), Theme.cornerShape(8.dp))
                    else Modifier
                )
                .noRippleClickable { if (enabled) onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(resId),
            contentDescription = desc,
            tint = if (!enabled) Morandi.subText.copy(alpha = 0.35f)
                   else if (active) Morandi.accent
                   else Morandi.icon,
            modifier = Modifier.size(17.dp),
        )
    }
}


/** Light checkerboard: white background with faint light-gray grid lines. */
@Composable
internal fun LightCheckerboard(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        drawRect(Color(0xFFF5F3EF))
        val cell = size.width / 4f
        val line = Color(0xFFDCD8D0)
        for (i in 0..4) {
            val x = i * cell
            drawLine(line, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            val y = i * cell
            drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
    }
}

@Composable
internal fun layerLabelColor(label: Int): Color =
    when (label) {
        1 -> Color(0xFFEF5350)
        2 -> Color(0xFFFFA726)
        3 -> Color(0xFFFFEE58)
        4 -> Color(0xFF66BB6A)
        5 -> Color(0xFF42A5F5)
        6 -> Color(0xFFAB47BC)
        7 -> Color(0xFF8D6E63)
        8 -> Color(0xFF78909C)
        else -> Color.Transparent
    }

// ---------------------------------------------------------------------------
// Detail page (replaces the list inside the same panel)
// ---------------------------------------------------------------------------


private data class LayerRenameTarget(val index: Int, val name: String)

@Composable
private fun RenameDialog(
    vm: PaintViewModel,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputGuard(vm)
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = initial,
                selection = TextRange(0, initial.length)
            )
        )
    }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(50)
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    val trimmed = textFieldValue.text.trim()
    val isValid = trimmed.isNotBlank()
    val submit = {
        if (isValid) {
            onConfirm(trimmed)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Morandi.scrim)
                    .noRippleClickable(onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .width(320.dp)
                        .clip(Theme.cornerShape(16.dp))
                        .background(Morandi.panel)
                        .border(0.75.dp, Morandi.hairline, Theme.cornerShape(16.dp))
                        .noRippleClickable { /* block click pass-through */ }
                        .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.layer_rename_dialog_title),
                        color = Morandi.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${textFieldValue.text.length}/40",
                        color = if (textFieldValue.text.length >= 40) Morandi.accent else Morandi.subText,
                        fontSize = 12.sp,
                    )
                }

                OutlinedTextField(
                    value = textFieldValue,
                    onValueChange = { newValue ->
                        if (newValue.text.length <= 40) {
                            textFieldValue = newValue
                        }
                    },
                    singleLine = true,
                    placeholder = {
                        Text(
                            stringResource(R.string.layer_rename_dialog_hint),
                            color = Morandi.subText,
                            fontSize = 14.sp,
                        )
                    },
                    textStyle = TextStyle(fontSize = 14.sp, color = Morandi.text),
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Morandi.text,
                            unfocusedTextColor = Morandi.text,
                            focusedBorderColor = Morandi.accent,
                            unfocusedBorderColor = Morandi.hairline,
                            focusedContainerColor = Morandi.panelHi,
                            unfocusedContainerColor = Morandi.panelHi,
                            cursorColor = Morandi.accent,
                        ),
                    trailingIcon = {
                        if (textFieldValue.text.isNotEmpty()) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Morandi.subText.copy(alpha = 0.15f))
                                        .clickable {
                                            textFieldValue = TextFieldValue("", TextRange.Zero)
                                        },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_x),
                                    contentDescription = stringResource(R.string.common_cancel),
                                    tint = Morandi.text,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    },
                    keyboardOptions =
                        KeyboardOptions(
                            imeAction = ImeAction.Done,
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
                        ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.Enter, Key.NumPadEnter -> {
                                            if (isValid) {
                                                submit()
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                        Key.Escape -> {
                                            onDismiss()
                                            true
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .clip(Theme.cornerShape(10.dp))
                                .background(Morandi.panelHi)
                                .noRippleClickable(onDismiss)
                                .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.common_cancel),
                            color = Morandi.subText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .clip(Theme.cornerShape(10.dp))
                                .background(if (isValid) Morandi.accent else Morandi.accent.copy(alpha = 0.35f))
                                .then(if (isValid) Modifier.noRippleClickable(submit) else Modifier)
                                .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.common_confirm),
                            color = if (isValid) Morandi.onAccent else Morandi.onAccent.copy(alpha = 0.5f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
