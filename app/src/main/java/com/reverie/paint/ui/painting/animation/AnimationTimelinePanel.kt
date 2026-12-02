/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.refreshFrameThumbs
import com.reverie.paint.model.AnimationLayerOps
import com.reverie.paint.model.TimelineViewMode
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.abs
import kotlin.math.roundToInt

private val TRACK_HEADER_W = 118.dp
private val RULER_H = 24.dp
private val HANDLE_H = 20.dp
private val CONTROL_H = 42.dp
private val FLIPBOOK_BAR_H = 74.dp
private const val MIN_PANEL_H = 28f
private const val MAX_PANEL_H = 460f

// 帧格固定比例 7:5 (宽:高), 不随画布变化; 与 FRAME_THUMB_W/H 一致
private const val CELL_RATIO_W = 7f
private const val CELL_RATIO_H = 5f
// 把手拖动松手时, 低于该高度吸附收成小横条
private const val BAR_SNAP_DP = 56f

/**
 * 时间轴面板 (动画画布专用)。
 *
 * 顶部把手上下拖拽调高度, 拖到底自动收起; 轨道区支持双指缩放帧宽与单指平移。
 * 支持单帧曝光右边缘拉伸手柄 (Ripple 推挤)、单帧拖拽实时重排避让预览、以及多选模式批量操作条。
 */
@Composable
internal fun AnimationTimelinePanel(
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val d = density.density
    val config = LocalConfiguration.current
    val isPortrait = config.screenWidthDp < config.screenHeightDp || config.screenWidthDp < 600
    val defaultHeaderW = if (isPortrait) 88.dp else TRACK_HEADER_W
    val trackHeaderW = if (vm.anim.trackHeaderWidthDp > 0f) vm.anim.trackHeaderWidthDp.dp else defaultHeaderW
    val maxPanelHDp = if (isPortrait) (config.screenHeightDp * 0.52f).coerceAtLeast(260f) else MAX_PANEL_H
    val minPx = MIN_PANEL_H * d
    val maxPx = maxPanelHDp * d

    // 四种视图形态 (持久化镜像在 vm.anim.timelineViewMode):
    //   BAR      —— 只留顶部小横条 (把手拖到最底部松手进入, 点击恢复多轨)
    //   FLIPBOOK —— 翻书视图 (紧凑单轨卡片条 + 操作栏)
    //   TIMELINE —— 完整多轨时间轴 (刻度尺 + 轨道区 + 内嵌音频轨 + 操作栏)
    //   XSHEET   —— X-sheet 摄影表 (纵向曝光表 + 操作栏)
    val viewMode = vm.anim.timelineViewMode
    var panelHeightPx by remember { mutableFloatStateOf(240f * d) }
    var scrollY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }

    // 行高 = 帧宽 × 5/7: 帧格固定 7:5, 不随画布宽高比变化
    val rowPx = vm.anim.frameWidthPx * (CELL_RATIO_H / CELL_RATIO_W)

    var trackViewportPx by remember { mutableFloatStateOf(0f) }
    val timelineTracks = remember(vm.layers, vm.anim.timelineCollapsedGroups) {
        AnimationLayerOps.buildTimelineTracks(
            allLayers = vm.layers,
            depthOf = { it.depth },
            isGroupOf = { it.isGroup },
            nameOf = { it.name },
            collapsedNames = vm.anim.timelineCollapsedGroups,
        )
    }
    val contentHeightPx = timelineTracks.size * rowPx
    val maxScrollY = (contentHeightPx - trackViewportPx).coerceAtLeast(0f)

    val mediumHeightDp = with(density) {
        if (isPortrait) {
            (config.screenHeightDp * 0.28f).coerceIn(180f, 240f).dp
        } else {
            if (vm.railSliderPanelHeightPx > 200f) vm.railSliderPanelHeightPx.toDp() else 240.dp
        }
    }

    LaunchedEffect(
        vm.anim.enabled,
        vm.anim.revision,
        vm.anim.thumbRevision,
        vm.anim.thumbGen,
    ) {
        vm.refreshFrameThumbs()
    }

    val vpScroll = vm.anim.scrollPx
    val vpFrameW = vm.anim.frameWidthPx
    val vpWidth = vm.anim.viewportWidthPx
    LaunchedEffect(vpScroll, vpFrameW, vpWidth) {
        kotlinx.coroutines.delay(180L)
        vm.refreshFrameThumbs()
    }

    val panelAlpha = if (vm.uiOpacity >= 0.99f) 0.90f else vm.uiOpacity

    val isFloating = vm.floatingUiConfig.enabled

    val targetHeightDp = when (viewMode) {
        TimelineViewMode.BAR -> if (isFloating) 28.dp else HANDLE_H
        TimelineViewMode.FLIPBOOK -> (if (isFloating) 24.dp else HANDLE_H) + FLIPBOOK_BAR_H + CONTROL_H
        TimelineViewMode.TIMELINE -> (panelHeightPx / d).dp
        TimelineViewMode.XSHEET -> (panelHeightPx / d).dp
    }
    val panelHeight by animateDpAsState(
        targetValue = targetHeightDp,
        animationSpec = if (dragging) snap() else spring(dampingRatio = 0.78f, stiffness = 400f),
        label = "timelinePanelHeight",
    )

    val useHaze = hazeState != null && !dragging
    val navBarModifier = if (isFloating) Modifier else Modifier.navigationBarsPadding()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(navBarModifier),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val maxAvailableWidth = maxWidth
        val targetWidthDp = if (isFloating && viewMode == TimelineViewMode.BAR) 180.dp else maxAvailableWidth
        val panelWidth by animateDpAsState(
            targetValue = targetWidthDp,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 400f),
            label = "timelinePanelWidth",
        )

        Column(
            modifier = Modifier.width(panelWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(
                visible = vm.anim.toolbarExpanded && viewMode != TimelineViewMode.BAR,
                enter = fadeIn(spring(stiffness = 500f)) + slideInHorizontally(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 2 },
                exit = fadeOut(spring(stiffness = 500f)) + slideOutHorizontally(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 2 },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    AnimationSettingsCard(
                        vm = vm,
                        hazeState = hazeState,
                        onClose = { vm.anim.toolbarExpanded = false },
                        // 给时间轴和顶部工具栏留空间，设置内容增多时在卡片内部滚动。
                        maxHeight = (config.screenHeightDp.dp - panelHeight - 64.dp).coerceAtLeast(100.dp),
                    )
                }
            }

            AnimatedVisibility(
                visible = vm.anim.cameraPanelOpen && viewMode != TimelineViewMode.BAR,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    AnimationCameraPanel(
                        vm = vm,
                        hazeState = hazeState,
                        onClose = { vm.anim.cameraPanelOpen = false },
                        maxHeight = (config.screenHeightDp.dp - panelHeight - 64.dp).coerceAtLeast(100.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .reportUiSlot(vm, UiPanelSlot.ANIMATION_TIMELINE),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (viewMode != TimelineViewMode.BAR) {
                    StoryboardReferenceBar(vm)
                }

                TimelinePanelSurface(
                    vm = vm,
                    hazeState = hazeState,
                    panelHeight = panelHeight,
                    useHaze = useHaze,
                    panelAlpha = panelAlpha,
                    rowPx = rowPx,
                    maxScrollY = maxScrollY,
                    scrollY = scrollY,
                    onScrollYChange = { scrollY = it },
                    onTrackViewportChange = { trackViewportPx = it },
                    onToggleSettings = { vm.anim.toolbarExpanded = !vm.anim.toolbarExpanded },
                    viewMode = viewMode,
                    onViewModeChange = { vm.anim.timelineViewMode = it },
                    panelHeightPx = panelHeightPx,
                    onPanelHeightPxChange = { panelHeightPx = it },
                    onDraggingChange = { dragging = it },
                    d = d,
                    minPx = minPx,
                    maxPx = maxPx,
                    mediumHeightDp = mediumHeightDp,
                    trackHeaderW = trackHeaderW,
                    isFloating = isFloating,
                    timelineTracks = timelineTracks,
                    onTrackHeaderWChange = { vm.anim.trackHeaderWidthDp = it.value },
                )
            }
        }
    }
}

/**
 * 时间轴面板本体。
 */
@Composable
private fun TimelinePanelSurface(
    vm: PaintViewModel,
    hazeState: HazeState?,
    panelHeight: Dp,
    useHaze: Boolean,
    panelAlpha: Float,
    rowPx: Float,
    maxScrollY: Float,
    scrollY: Float,
    onScrollYChange: (Float) -> Unit,
    onTrackViewportChange: (Float) -> Unit = {},
    onToggleSettings: () -> Unit,
    viewMode: TimelineViewMode,
    onViewModeChange: (TimelineViewMode) -> Unit,
    panelHeightPx: Float,
    onPanelHeightPxChange: (Float) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    d: Float,
    minPx: Float,
    maxPx: Float,
    mediumHeightDp: Dp,
    trackHeaderW: Dp = TRACK_HEADER_W,
    isFloating: Boolean = false,
    timelineTracks: List<PaintViewModel.LayerUiState>,
    onTrackHeaderWChange: ((Dp) -> Unit)? = null,
) {
    val shape = if (isFloating) RoundedCornerShape(18.dp) else RoundedCornerShape(0.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(panelHeight)
            .then(
                if (isFloating) {
                    Modifier
                        .clip(shape)
                } else {
                    Modifier
                },
            )
            .then(
                if (useHaze && hazeState != null) {
                    Modifier.hazeEffect(state = hazeState, style = Glass.barStyle(panelAlpha))
                } else {
                    Modifier.background(Morandi.panel.copy(alpha = panelAlpha))
                },
            ),
    ) {
        var dragStartHeightPx by remember { mutableFloatStateOf(0f) }

        TimelineHandle(
            onTap = {
                when (viewMode) {
                    TimelineViewMode.BAR -> {
                        onViewModeChange(TimelineViewMode.TIMELINE)
                        onPanelHeightPxChange((mediumHeightDp.value * d).coerceIn(minPx, maxPx))
                    }
                    TimelineViewMode.FLIPBOOK -> {
                        onViewModeChange(TimelineViewMode.TIMELINE)
                        onPanelHeightPxChange((mediumHeightDp.value * d).coerceIn(minPx, maxPx))
                    }
                    TimelineViewMode.TIMELINE -> {
                        onViewModeChange(TimelineViewMode.FLIPBOOK)
                    }
                    TimelineViewMode.XSHEET -> {
                        onViewModeChange(TimelineViewMode.TIMELINE)
                        onPanelHeightPxChange((mediumHeightDp.value * d).coerceIn(minPx, maxPx))
                    }
                }
            },
            onDragStart = {
                onDraggingChange(true)
                val basePx = if (viewMode != TimelineViewMode.TIMELINE && viewMode != TimelineViewMode.XSHEET) {
                    val oldPx = when (viewMode) {
                        TimelineViewMode.FLIPBOOK -> (HANDLE_H.value + FLIPBOOK_BAR_H.value + CONTROL_H.value) * d
                        else -> HANDLE_H.value * d
                    }
                    val clamped = oldPx.coerceIn(minPx, maxPx).roundToInt().toFloat()
                    onViewModeChange(TimelineViewMode.TIMELINE)
                    onPanelHeightPxChange(clamped)
                    clamped
                } else {
                    panelHeightPx
                }
                dragStartHeightPx = basePx
            },
            onDragEnd = {
                onDraggingChange(false)
                if (panelHeightPx <= BAR_SNAP_DP * d) onViewModeChange(TimelineViewMode.BAR)
            },
            onDragCancel = { onDraggingChange(false) },
            onDrag = { totalTravelY ->
                onPanelHeightPxChange(
                    (dragStartHeightPx - totalTravelY).coerceIn(minPx, maxPx).roundToInt().toFloat(),
                )
            },
            onDoubleTap = {
                onViewModeChange(TimelineViewMode.TIMELINE)
                onPanelHeightPxChange(((MAX_PANEL_H - 60f) * d).coerceIn(minPx, maxPx))
            },
            modifier = Modifier.fillMaxWidth().height(if (isFloating && viewMode == TimelineViewMode.BAR) 28.dp else HANDLE_H),
        )

        when (viewMode) {
            TimelineViewMode.BAR -> Unit

            TimelineViewMode.FLIPBOOK -> {
                TimelineFlipbookBar(
                    vm = vm,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                AnimatedContent(
                    targetState = vm.anim.isMultiSelectMode,
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeIn())
                            .togetherWith(slideOutVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeOut())
                    },
                    label = "flipbookBottomBarTransition",
                ) { isMulti ->
                    if (isMulti) {
                        TimelineBatchBar(vm = vm, modifier = Modifier.fillMaxWidth().height(CONTROL_H))
                    } else {
                        TimelineControls(
                            vm = vm,
                            modifier = Modifier.fillMaxWidth().height(CONTROL_H),
                            onToggleSettings = onToggleSettings,
                        )
                    }
                }
                FramesToLayersProgressOverlay(vm = vm)
            }

            TimelineViewMode.TIMELINE -> {
                Row(modifier = Modifier.fillMaxWidth().height(RULER_H)) {
                    Spacer(modifier = Modifier.width(trackHeaderW))
                    TimelineRuler(vm = vm, modifier = Modifier.weight(1f).fillMaxSize())
                }

                TimelineTrackArea(
                    vm = vm,
                    rowPx = rowPx,
                    scrollY = scrollY,
                    onScrollYChange = onScrollYChange,
                    maxScrollY = maxScrollY,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onSizeChanged { onTrackViewportChange(it.height.toFloat()) },
                    trackHeaderW = trackHeaderW,
                    timelineTracks = timelineTracks,
                    onTrackHeaderWChange = onTrackHeaderWChange,
                )

                TimelineAudioTracks(
                    vm = vm,
                    trackHeaderW = trackHeaderW,
                )

                AnimatedContent(
                    targetState = vm.anim.isMultiSelectMode,
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeIn())
                            .togetherWith(slideOutVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeOut())
                    },
                    label = "bottomBarTransition",
                ) { isMulti ->
                    if (isMulti) {
                        TimelineBatchBar(
                            vm = vm,
                            modifier = Modifier.fillMaxWidth().height(CONTROL_H),
                        )
                    } else {
                        TimelineControls(
                            vm = vm,
                            modifier = Modifier.fillMaxWidth().height(CONTROL_H),
                            onToggleSettings = onToggleSettings,
                        )
                    }
                }

                FramesToLayersProgressOverlay(vm = vm)
            }

            TimelineViewMode.XSHEET -> {
                TimelineXSheet(
                    vm = vm,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )

                AnimatedContent(
                    targetState = vm.anim.isMultiSelectMode,
                    transitionSpec = {
                        val enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeIn()
                        val exit = slideOutVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeOut()
                        enter togetherWith exit
                    },
                    label = "xsheetBottomBarTransition",
                ) { isMulti ->
                    if (isMulti) {
                        TimelineBatchBar(
                            vm = vm,
                            modifier = Modifier.fillMaxWidth().height(CONTROL_H),
                        )
                    } else {
                        TimelineControls(
                            vm = vm,
                            modifier = Modifier.fillMaxWidth().height(CONTROL_H),
                            onToggleSettings = onToggleSettings,
                        )
                    }
                }

                FramesToLayersProgressOverlay(vm = vm)
            }
        }
    }
}

// ============================================================
// 收放把手
// ============================================================

@Composable
private fun TimelineHandle(
    onTap: () -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDrag: (delta: Float) -> Unit,
    onDoubleTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Morandi.subText.copy(alpha = 0.5f)),
        )
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { context ->
                View(context).apply {
                    isClickable = true
                    setOnTouchListener(
                        object : View.OnTouchListener {
                            private var downRawY = 0f
                            private var lastRawY = 0f
                            private var dragging = false
                            private var lastTapMs = 0L
                            private val slop = ViewConfiguration.get(context).scaledTouchSlop

                            override fun onTouch(v: View, e: MotionEvent): Boolean {
                                when (e.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        downRawY = e.rawY
                                        lastRawY = e.rawY
                                        dragging = false
                                        return true
                                    }

                                    MotionEvent.ACTION_MOVE -> {
                                        if (!dragging) {
                                            val acc = e.rawY - downRawY
                                            if (abs(acc) >= slop) {
                                                dragging = true
                                                currentOnDragStart()
                                                currentOnDrag(e.rawY - downRawY)
                                                lastRawY = e.rawY
                                            }
                                        } else {
                                            currentOnDrag(e.rawY - downRawY)
                                            lastRawY = e.rawY
                                        }
                                        return true
                                    }

                                    MotionEvent.ACTION_UP -> {
                                        if (dragging) {
                                            currentOnDragEnd()
                                        } else {
                                            val now = android.os.SystemClock.uptimeMillis()
                                            if (now - lastTapMs < 320L) {
                                                lastTapMs = 0L
                                                currentOnDoubleTap()
                                            } else {
                                                lastTapMs = now
                                                currentOnTap()
                                            }
                                        }
                                        return true
                                    }

                                    MotionEvent.ACTION_CANCEL -> {
                                        if (dragging) currentOnDragCancel()
                                        return true
                                    }
                                }
                                return false
                            }
                        },
                    )
                }
            },
        )
    }
}
