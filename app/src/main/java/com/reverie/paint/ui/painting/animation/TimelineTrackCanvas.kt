/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.painting.layers.layerDisplayName
import com.reverie.paint.core.FRAME_THUMB_H
import com.reverie.paint.core.FRAME_THUMB_W
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PerfTrace
import com.reverie.paint.core.animationAddBlankKeyframeAt
import com.reverie.paint.core.animationBatchAdjustExposure
import com.reverie.paint.core.animationRippleMoveFrame
import com.reverie.paint.core.animationRippleResizeFrame
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationToggleFrameSelection
import com.reverie.paint.core.animationToggleLayerOnionMode
import com.reverie.paint.core.frameThumbKey
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.setCurrentLayer
import com.reverie.paint.core.toggleLayerVisible
import com.reverie.paint.model.AnimationLayerOps
import com.reverie.paint.model.TimelineReorderHelper
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

private val TRACK_HEADER_W = 104.dp

/**
 * 动画背景帧 / 前景帧在时间轴上的标识色 (整行底纹 + 帧格底色 + 角标)。
 * 色相与关键帧色标 (原画橙红 / 中割群青 / 草稿青绿) 刻意错开, 避免混淆。
 */
internal val MarkerBackgroundColor = Color(0xFFB8860B) // 深金 = 常驻所有帧之下
internal val MarkerForegroundColor = Color(0xFF7E5AA0) // 深紫 = 常驻所有帧之上

/**
 * 该图层的标记标识色; 不是前景/背景帧时返回 null。
 * 前景/背景帧是常驻层 —— 帧时间对它没有意义, 因此它的帧块在所有帧上都算"当前",
 * 且不允许移动/拉伸 (唯一入口是轨道菜单)。
 */
private fun markerColorOf(vm: PaintViewModel, layerIndex: Int): Color? = when (layerIndex) {
    vm.anim.backgroundLayerIndex -> MarkerBackgroundColor
    vm.anim.foregroundLayerIndex -> MarkerForegroundColor
    else -> null
}

/** 帧边缘拉伸状态: 目标图层 + 帧号 + 原始跨度 + 当前拖拽增量 (帧数) */
internal class TrimDragState(
    val layer: Int,
    val frameTime: Int,
    val origSpan: Int,
    var currentDeltaFrames: Int = 0,
)

/** 帧块拖拽态: 被拖的图层索引 + 块起始帧 + 快照缩略图 */
internal class FrameDragState(
    val layer: Int,
    val fromTime: Int,
    val thumbBitmap: ImageBitmap? = null,
)

// ============================================================
// 轨道区 (轨道头 + 帧块 + 播放头, 可缩放平移, 支持推挤与多选)
// ============================================================

@Composable
internal fun TimelineTrackArea(
    vm: PaintViewModel,
    rowPx: Float,
    scrollY: Float,
    onScrollYChange: (Float) -> Unit,
    maxScrollY: Float = Float.MAX_VALUE,
    modifier: Modifier = Modifier,
    trackHeaderW: Dp = TRACK_HEADER_W,
    timelineTracks: List<PaintViewModel.LayerUiState>? = null,
    onTrackHeaderWChange: ((Dp) -> Unit)? = null,
) {
    val liveScrollY = rememberUpdatedState(scrollY)
    val liveMaxScrollY = rememberUpdatedState(maxScrollY)
    val layers = timelineTracks ?: remember(vm.layers, vm.anim.timelineCollapsedGroups) {
        AnimationLayerOps.buildTimelineTracks(
            allLayers = vm.layers,
            depthOf = { it.depth },
            isGroupOf = { it.isGroup },
            nameOf = { it.name },
            collapsedNames = vm.anim.timelineCollapsedGroups,
        )
    }

    // 组与其包含的非组子图层列表映射 (组 index -> 子图层列表, 保持自底向上堆叠顺序)
    val groupChildrenMap = remember(layers, vm.layers) {
        val map = mutableMapOf<Int, List<PaintViewModel.LayerUiState>>()
        for (l in layers) {
            if (l.isGroup) {
                map[l.index] = AnimationLayerOps.findChildLayers(
                    allLayers = vm.layers,
                    groupIndex = l.index,
                    depthOf = { it.depth },
                    isGroupOf = { it.isGroup },
                )
            }
        }
        map
    }

    // 组在时间轴上的聚合关键帧映射 (组 index -> 该组内全部子层关键帧并集, 已排序去重)
    val groupAggregatedKeyframes = remember(layers, groupChildrenMap, vm.anim.keyframeCache) {
        val map = mutableMapOf<Int, List<Int>>()
        for (l in layers) {
            if (l.isGroup) {
                val children = groupChildrenMap[l.index].orEmpty()
                val times = children.flatMap { vm.anim.keyframeCache[it.index].orEmpty() }
                    .distinct()
                    .sorted()
                map[l.index] = times
            }
        }
        map
    }

    val density = LocalDensity.current
    val context = LocalContext.current
    val eyePainter = painterResource(R.drawable.ic_eye)
    val eyeOffPainter = painterResource(R.drawable.ic_eye_off)
    val headerW = with(density) { trackHeaderW.toPx() }
    val isCompactHeader = trackHeaderW < 84.dp
    val headPadPx = with(density) { (if (isCompactHeader) 3.dp else 5.dp).toPx() }
    val eyeZonePx = with(density) { (if (isCompactHeader) 18.dp else 22.dp).toPx() }
    val eyeIconSizePx = with(density) { (if (isCompactHeader) 14.dp else 16.dp).toPx() }
    val eyeBgSizePx = with(density) { (if (isCompactHeader) 17.dp else 20.dp).toPx() }
    val onionZonePx = with(density) { (if (isCompactHeader) 16.dp else 20.dp).toPx() }
    val onionIconSizePx = with(density) { (if (isCompactHeader) 13.dp else 15.dp).toPx() }
    val moreZonePx = with(density) { (if (isCompactHeader) 18.dp else 20.dp).toPx() }
    val moreIconSizePx = with(density) { (if (isCompactHeader) 13.dp else 15.dp).toPx() }
    val textGapPx = with(density) { (if (isCompactHeader) 2.dp else 4.dp).toPx() }

    val textMeasurer = rememberTextMeasurer()
    val childIndentStepPx = with(density) { 8.dp.toPx() }
    val childIndentOffsetPx = with(density) { 9.dp.toPx() }
    val groupIndentPx = with(density) { 14.dp.toPx() }
    val rightControlsReservePx = moreZonePx + headPadPx
    val bgMarkerIdx = vm.anim.backgroundLayerIndex
    val fgMarkerIdx = vm.anim.foregroundLayerIndex
    // Localize only display text. Group folding and editing still use the document name.
    val configuration = LocalConfiguration.current
    val nameLayouts = remember(
        layers, textMeasurer, density, headerW, bgMarkerIdx, fgMarkerIdx, context, configuration,
    ) {
        layers.associate { layer ->
            val hasOnionBtn = !layer.isGroup && layer.index != bgMarkerIdx && layer.index != fgMarkerIdx
            val leftIconsEnd = headPadPx + eyeZonePx + if (hasOnionBtn) onionZonePx else 0f
            val curTextX = if (layer.isGroup) {
                leftIconsEnd + groupIndentPx
            } else if (layer.depth > 0) {
                leftIconsEnd + (layer.depth.coerceAtMost(3) - 0.5f) * childIndentStepPx + childIndentOffsetPx
            } else {
                leftIconsEnd + textGapPx
            }
            val availW = (headerW - curTextX - rightControlsReservePx).coerceAtLeast(1f)
            layer.index to textMeasurer.measure(
                text = layerDisplayName(context, layer.name),
                style = TextStyle(
                    fontSize = 11.sp,
                    fontWeight = if (layer.isGroup) FontWeight.SemiBold else FontWeight.Normal,
                ),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = availW.roundToInt()),
            )
        }
    }

    // 前景/背景帧角标文字 (first = 背景, second = 前景), 只 measure 一次
    val markerBadgeLayouts = remember(textMeasurer, density, context, configuration) {
        val style = TextStyle(color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        textMeasurer.measure(
            text = context.getString(R.string.anim_marker_badge_background),
            style = style,
        ) to
            textMeasurer.measure(
                text = context.getString(R.string.anim_marker_badge_foreground),
                style = style,
            )
    }

    val liveLayers = rememberUpdatedState(layers)
    val liveRowPx = rememberUpdatedState(rowPx)
    val liveHeaderW = rememberUpdatedState(headerW)
    val liveEyeEndX = rememberUpdatedState(headPadPx + eyeZonePx)
    val liveOnionEndX = rememberUpdatedState(headPadPx + eyeZonePx + onionZonePx)
    val liveMoreStartX = rememberUpdatedState(headerW - rightControlsReservePx)

    // 预构建 Stroke 避免 Canvas 绘制循环内每帧分配
    val blankDashStroke = remember(density) {
        val dash = with(density) { 4.dp.toPx() }
        val gap = with(density) { 3.dp.toPx() }
        Stroke(
            width = with(density) { 1.3.dp.toPx() },
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, gap), 0f),
        )
    }
    val blankCircleStroke = remember(density) {
        Stroke(width = with(density) { 1.3.dp.toPx() })
    }
    val tailDashStroke = remember(density) {
        val dash = with(density) { 4.dp.toPx() }
        val gap = with(density) { 3.5.dp.toPx() }
        Stroke(
            width = with(density) { 1.2.dp.toPx() },
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, gap), 0f),
        )
    }
    val bulbStroke = remember(density) {
        Stroke(width = with(density) { 1.35.dp.toPx() }, cap = StrokeCap.Round)
    }
    val thinBorderStroke = remember { Stroke(width = 1f) }
    val gapOutlineStroke = remember { Stroke(width = 1.8f) }
    val tipOutlineStroke = remember { Stroke(width = 1.2f) }
    val multiSelStroke = remember(density) { Stroke(width = with(density) { 2.5.dp.toPx() } * 1.2f) }

    var frameMenu by remember { mutableStateOf<FrameMenuState?>(null) }
    var trackMenu by remember { mutableStateOf<TrackMenuState?>(null) }
    var frameDrag by remember { mutableStateOf<FrameDragState?>(null) }
    var trimDrag by remember { mutableStateOf<TrimDragState?>(null) }
    var isDraggingSplitter by remember { mutableStateOf(false) }
    var dragDx by remember { mutableFloatStateOf(0f) }
    var canvasWpx by remember { mutableFloatStateOf(0f) }
    var trackAreaTopInWindow by remember { mutableFloatStateOf(0f) }
    val liveHaptics = rememberUpdatedState(LocalHapticFeedback.current)

    val coroutineScope = rememberCoroutineScope()
    val dragLift = remember { Animatable(0f) }
    val dragGhostDx = remember { Animatable(0f) }
    var isDropping by remember { mutableStateOf(false) }
    val blockAnimOffsets = remember { mutableMapOf<Int, Animatable<Float, AnimationVector1D>>() }
    // 落位/取消瞬间把其余帧块的缓动偏移重基到新时间轴: 视觉位置连续, 消除"闪一下"
    fun rebaseBlockOffsets(targets: Map<Int, Int>) {
        val rebased = HashMap<Int, Animatable<Float, AnimationVector1D>>()
        for ((origT, targetF) in targets) {
            val cur = blockAnimOffsets[origT]?.value ?: 0f
            val visual = origT + cur
            val anim = Animatable(visual - targetF)
            rebased[targetF] = anim
            coroutineScope.launch {
                anim.animateTo(0f, Motion.spatial(245))
            }
        }
        blockAnimOffsets.clear()
        blockAnimOffsets.putAll(rebased)
    }
    val gapAnimFrame = remember { Animatable(0f) }

    val trimSnapDx = remember { Animatable(0f) }
    var isSnappingTrim by remember { mutableStateOf(false) }

    val frameW = vm.anim.frameWidthPx
    val scrollX = vm.anim.scrollPx
    val currentTime = vm.anim.currentTime
    val cache = vm.anim.keyframeCache
    val thumbImages = vm.anim.frameThumbImages
    val showThumbs = vm.anim.showThumbnails
    // 前景/背景帧的条要铺到哪一帧为止 (动画长度与播放终点取大)
    val markerSpanEndFrame = maxOf(vm.anim.length, vm.playbackEndFrame() + 1, vm.anim.currentTime + 1)
    val thumbAspect = FRAME_THUMB_W.toFloat() / FRAME_THUMB_H.toFloat()
    val selBorderPx = with(density) { 2.5.dp.toPx() }
    val selGlowPx = with(density) { 6.dp.toPx() }
    val trimHandleVisualW = with(density) { 5.dp.toPx() }
    val trimHandleRadius = with(density) { 2.5.dp.toPx() }
    val trimTouchRadius = with(density) { 22.dp.toPx() }
    val trimOverflowRightPx = with(density) { 8.dp.toPx() }

    val selPop = remember { Animatable(1f) }
    // 播放时逐帧跟随播放头，避免每一帧都把选框重新缩小。
    val selectedKey = if (vm.anim.isPlaying || !Motion.enabled) null else currentTime to vm.anim.selectedTrack
    LaunchedEffect(selectedKey, Motion.currentSpeed) {
        if (selectedKey == null) {
            selPop.snapTo(1f)
        } else {
            selPop.snapTo(0.35f)
            selPop.animateTo(1f, Motion.snapBouncy)
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                trackAreaTopInWindow = coords.positionInWindow().y
            },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { sz ->
                    canvasWpx = sz.width.toFloat()
                    vm.anim.viewportWidthPx = sz.width.toFloat()
                }
                .pointerInput(Unit) {
                    val liveScroll = liveScrollY
                    val liveMax = liveMaxScrollY
                    val slop = viewConfiguration.touchSlop
                    val longPressMs = viewConfiguration.longPressTimeoutMillis

                    fun hitTest(x: Float, y: Float): Triple<Int, Int, Boolean>? {
                        val ls = liveLayers.value
                        val rpx = liveRowPx.value
                        val hw = liveHeaderW.value
                        val row = ((y + liveScroll.value) / rpx).toInt()
                        if (row !in ls.indices) return null
                        if (x < hw) return null
                        val layer = ls[row].index
                        val frame = ((vm.anim.scrollPx + x - hw) / vm.anim.frameWidthPx).toInt()
                        // 图层组不能直接作为单层拖拽/拉伸关键帧
                        if (ls[row].isGroup) {
                            return Triple(layer, frame, false)
                        }
                        val times = vm.anim.keyframeCache[layer].orEmpty()
                        var hit = -1
                        var inBlock = false
                        for (i in times.indices) {
                            val t = times[i]
                            val nxt = if (i + 1 < times.size) times[i + 1] else (t + (vm.anim.lastFrameHold[layer] ?: 1))
                            if (frame in t until nxt) {
                                hit = t
                                inBlock = true
                                break
                            } else if (t <= frame) {
                                hit = t
                            }
                        }
                        // 前景/背景帧是常驻层, 整行视为一条带: 不做帧块命中 (不弹帧菜单、不启动拖拽),
                        // 但仍返回所在帧号, 保证点击能正常定位播放头。
                        if (markerColorOf(vm, layer) != null) return Triple(layer, frame, false)
                        return if (inBlock) Triple(layer, hit, true) else Triple(layer, frame, false)
                    }

                    // 检查是否命中帧右边缘的拉伸手柄 (单选及多选均支持)
                    fun hitTestTrimHandle(x: Float, y: Float): TrimDragState? {
                        if (vm.anim.isPlaying) return null
                        val ls = liveLayers.value
                        val rpx = liveRowPx.value
                        val hw = liveHeaderW.value
                        val row = ((y + liveScroll.value) / rpx).toInt()
                        if (row !in ls.indices) return null
                        if (ls[row].isGroup) return null
                        val layer = ls[row].index
                        // 常驻层不能拉伸 (曝光对整行常驻的层没有意义)
                        if (markerColorOf(vm, layer) != null) return null
                        val activeTrack = if (vm.anim.selectedTrack >= 0) vm.anim.selectedTrack else vm.currentLayerIndex
                        if (layer != activeTrack) return null

                        val times = vm.anim.keyframeCache[layer].orEmpty()
                        if (times.isEmpty()) return null

                        val activeTime = vm.anim.currentTime
                        for (i in times.indices) {
                            val t = times[i]
                            val nxt = if (i + 1 < times.size) times[i + 1] else (t + (vm.anim.lastFrameHold[layer] ?: 1))
                            val isTarget = if (vm.anim.isMultiSelectMode) {
                                vm.anim.selectedFrames.contains(t)
                            } else {
                                activeTime in t until nxt
                            }
                            if (isTarget) {
                                val span = (nxt - t).coerceAtLeast(1)
                                val rightEdgeX = hw + (t + span) * vm.anim.frameWidthPx - vm.anim.scrollPx
                                val touchMinX = rightEdgeX - trimTouchRadius
                                val touchMaxX = rightEdgeX + trimOverflowRightPx
                                if (x in touchMinX..touchMaxX) {
                                    return TrimDragState(layer, t, span)
                                }
                            }
                        }
                        return null
                    }

                    fun doTap(x: Float, y: Float) {
                        val ls = liveLayers.value
                        val rpx = liveRowPx.value
                        val hw = liveHeaderW.value
                        val row = ((y + liveScroll.value) / rpx).toInt()
                        if (x < hw) {
                            if (row in ls.indices) {
                                val layer = ls[row]
                                val hasOnionBtn = !layer.isGroup && markerColorOf(vm, layer.index) == null
                                val moreStart = liveMoreStartX.value
                                val eyeEnd = liveEyeEndX.value
                                val onionEnd = liveOnionEndX.value
                                when {
                                    x >= moreStart -> {
                                        if (!vm.anim.isPlaying) {
                                            val rowTop = row * rpx - liveScroll.value
                                            trackMenu = TrackMenuState(layer.index, layer.name, moreStart, rowTop)
                                        }
                                    }
                                    x < eyeEnd -> {
                                        vm.toggleLayerVisible(layer.index)
                                    }
                                    hasOnionBtn && x < onionEnd -> {
                                        vm.animationToggleLayerOnionMode(layer.index)
                                    }
                                    layer.isGroup -> {
                                        vm.anim.selectedTrack = layer.index
                                        // 点击组头行: 直接切换该组展开/折叠
                                        val isCollapsed = layer.name in vm.anim.timelineCollapsedGroups
                                        vm.anim.timelineCollapsedGroups = if (isCollapsed) {
                                            vm.anim.timelineCollapsedGroups - layer.name
                                        } else {
                                            vm.anim.timelineCollapsedGroups + layer.name
                                        }
                                        vm.setCurrentLayer(layer.index)
                                    }
                                    else -> {
                                        vm.setCurrentLayer(layer.index)
                                        vm.anim.selectedTrack = layer.index
                                    }
                                }
                            }
                        } else {
                            val frame = ((vm.anim.scrollPx + x - hw) / vm.anim.frameWidthPx).toInt().coerceAtLeast(0)
                            if (row in ls.indices) {
                                val layer = ls[row]
                                val lIdx = layer.index
                                val prevActiveTrack = if (vm.anim.selectedTrack >= 0) vm.anim.selectedTrack else vm.currentLayerIndex
                                vm.setCurrentLayer(lIdx)
                                vm.anim.selectedTrack = lIdx
                                if (!layer.isGroup && vm.anim.isMultiSelectMode) {
                                    val times = vm.anim.keyframeCache[lIdx].orEmpty()
                                    var hit = -1
                                    for (t in times) {
                                        if (t <= frame) hit = t else break
                                    }
                                    val targetT = if (hit >= 0) hit else frame
                                    vm.animationToggleFrameSelection(targetT)
                                    vm.animationSeek(targetT)
                                    return
                                }
                                // 点击当前活动轨道末尾 "+" 快捷建帧槽
                                if (!vm.anim.motionEditor && lIdx == prevActiveTrack && !layer.isGroup && !vm.anim.isPlaying &&
                                    markerColorOf(vm, lIdx) == null
                                ) {
                                    val times = vm.anim.keyframeCache[lIdx].orEmpty()
                                    val tailFrame = if (times.isEmpty()) 0 else times.last() + (vm.anim.lastFrameHold[lIdx] ?: 1)
                                    if (frame == tailFrame) {
                                        vm.animationAddBlankKeyframeAt(lIdx, tailFrame, exactSlot = true)
                                        vm.animationSeek(tailFrame)
                                        return
                                    }
                                }
                            }
                            // #239 修复: 点击任意轨道格仅定位播放头与活动层, 绝不暗中建帧
                            vm.animationSeek(frame)
                        }
                    }

                    awaitPointerEventScope {
                        gesture@ while (true) {
                            val first = awaitFirstDown(requireUnconsumed = false)
                            val downPos = first.position
                            var lastCentroid = Offset.Zero
                            var lastDistance = 0f
                            var multiTouch = false
                            var axisLocked = 0
                            var travelX = 0f
                            var travelY = 0f
                            var pendingX = 0f
                            var pendingY = 0f

                            val menuWasOpen = frameMenu != null || trackMenu != null

                            // 优先检测是否直接触摸了边缘拉伸手柄或轨道头分隔线
                            val potentialTrim = hitTestTrimHandle(downPos.x, downPos.y)
                            val splitterTouchRadius = with(density) { 14.dp.toPx() }
                            val isNearSplitter = onTrackHeaderWChange != null && abs(downPos.x - liveHeaderW.value) <= splitterTouchRadius

                            val phase: Int? = withTimeoutOrNull(longPressMs) {
                                var r = 0
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) { r = 0; break }
                                    if (pressed.size >= 2) { r = 2; break }
                                    val c = pressed.firstOrNull { it.id == first.id } ?: pressed.first()
                                    pendingX += c.positionChange().x
                                    pendingY += c.positionChange().y
                                    if (abs(pendingX) > slop || abs(pendingY) > slop) {
                                        r = 1
                                        break
                                    }
                                }
                                r
                            }

                            if (phase == 0) {
                                if (menuWasOpen) {
                                    frameMenu = null
                                    trackMenu = null
                                } else doTap(downPos.x, downPos.y)
                                continue@gesture
                            }

                            if ((phase == 1 || phase == 2) && menuWasOpen) {
                                frameMenu = null
                                trackMenu = null
                            }

                            // 分隔线水平拖拽调整轨道头宽度
                            if (isNearSplitter && abs(pendingX) > abs(pendingY) * 0.8f) {
                                if (menuWasOpen) {
                                    frameMenu = null
                                    trackMenu = null
                                }
                                isDraggingSplitter = true
                                liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val startW = liveHeaderW.value
                                var lastW = startW
                                while (true) {
                                    val dev = awaitPointerEvent()
                                    val pressed = dev.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) {
                                        isDraggingSplitter = false
                                        break
                                    }
                                    val c = pressed.firstOrNull { it.id == first.id } ?: pressed.first()
                                    val deltaX = c.position.x - downPos.x
                                    val minW = with(density) { 76.dp.toPx() }
                                    val maxW = (canvasWpx * 0.48f).coerceIn(with(density) { 160.dp.toPx() }, with(density) { 260.dp.toPx() })
                                    val targetPx = (startW + deltaX).coerceIn(minW, maxW)
                                    if (abs(targetPx - lastW) >= 1f) {
                                        lastW = targetPx
                                        onTrackHeaderWChange?.invoke(with(density) { targetPx.toDp() })
                                    }
                                    for (cc in dev.changes) cc.consume()
                                }
                                continue@gesture
                            }

                            // 边缘手柄直接拖动拉伸曝光 (无需等待长按, 支持快速拉伸或停顿后拉伸)
                            if (potentialTrim != null) {
                                if (phase == 0) {
                                    if (menuWasOpen) {
                                        frameMenu = null
                                        trackMenu = null
                                    } else doTap(downPos.x, downPos.y)
                                    continue@gesture
                                }

                                if (menuWasOpen) {
                                    frameMenu = null
                                    trackMenu = null
                                }

                                // 确保被拉伸帧及所在轨道处于当前选中与播放头位置
                                if (vm.anim.currentTime !in potentialTrim.frameTime until (potentialTrim.frameTime + potentialTrim.origSpan)) {
                                    vm.animationSeek(potentialTrim.frameTime)
                                    vm.setCurrentLayer(potentialTrim.layer)
                                    vm.anim.selectedTrack = potentialTrim.layer
                                }

                                trimDrag = potentialTrim
                                dragDx = pendingX
                                isSnappingTrim = false
                                var lastHapticDelta = (dragDx / vm.anim.frameWidthPx).roundToInt()

                                while (true) {
                                    val dev = awaitPointerEvent()
                                    val pressed = dev.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) {
                                        val td = trimDrag
                                        if (td != null) {
                                            val deltaF = (dragDx / vm.anim.frameWidthPx).roundToInt()
                                            val finalSpan = (td.origSpan + deltaF).coerceAtLeast(1)
                                            val targetSnapDx = (finalSpan - td.origSpan) * vm.anim.frameWidthPx
                                            isSnappingTrim = true
                                            coroutineScope.launch {
                                                trimSnapDx.snapTo(dragDx)
                                                trimSnapDx.animateTo(
                                                    targetValue = targetSnapDx,
                                                    animationSpec = Motion.spatial(205, 0f, 0.5f),
                                                )
                                                if (finalSpan != td.origSpan) {
                                                    if (vm.anim.isMultiSelectMode) {
                                                        vm.animationBatchAdjustExposure(td.layer, deltaF)
                                                        trimDrag = null
                                                        isSnappingTrim = false
                                                        dragDx = 0f
                                                    } else {
                                                        vm.animationRippleResizeFrame(td.layer, td.frameTime, finalSpan) {
                                                            trimDrag = null
                                                            isSnappingTrim = false
                                                            dragDx = 0f
                                                        }
                                                    }
                                                } else {
                                                    trimDrag = null
                                                    isSnappingTrim = false
                                                    dragDx = 0f
                                                }
                                            }
                                        } else {
                                            dragDx = 0f
                                        }
                                        break
                                    }
                                    val c = pressed.firstOrNull { it.id == first.id } ?: pressed.first()
                                    dragDx = c.position.x - downPos.x
                                    val currentDelta = (dragDx / vm.anim.frameWidthPx).roundToInt()
                                    if (currentDelta != lastHapticDelta) {
                                        lastHapticDelta = currentDelta
                                        liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    for (cc in dev.changes) cc.consume()
                                }
                                continue@gesture
                            }

                            if (phase == null) {
                                val ls = liveLayers.value
                                val rpx = liveRowPx.value
                                val hw = liveHeaderW.value
                                val row = ((downPos.y + liveScroll.value) / rpx).toInt()

                                if (!vm.anim.isPlaying && downPos.x < hw && row in ls.indices) {
                                    val layer = ls[row]
                                    liveHaptics.value.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val rowTop = row * rpx - liveScroll.value
                                    trackMenu = TrackMenuState(layer.index, layer.name, hw / 2f, rowTop)
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val pressed = ev.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break
                                    }
                                    continue@gesture
                                }

                                val hit = if (!vm.anim.isPlaying) hitTest(downPos.x, downPos.y) else null
                                if (hit == null) {
                                    if (menuWasOpen) {
                                        frameMenu = null
                                        trackMenu = null
                                    }
                                } else {
                                    val (hitLayer, hitTime, hitOnBlock) = hit
                                    liveHaptics.value.performHapticFeedback(HapticFeedbackType.LongPress)

                                    var b = 0
                                    var lastChangePos = downPos
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val pressed = ev.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) { b = 0; break }
                                        if (pressed.size >= 2) { b = 2; break }
                                        val c = pressed.firstOrNull { it.id == first.id } ?: pressed.first()
                                        lastChangePos = c.position
                                        pendingX += c.positionChange().x
                                        pendingY += c.positionChange().y
                                        if (abs(pendingX) > slop || abs(pendingY) > slop) { b = 1; break }
                                    }
                                    if (b == 0) {
                                        val rowTop = row * rpx - liveScroll.value
                                        // 前景/背景帧整行是一条常驻带: 长按给轨道菜单 (含取消标记入口),
                                        // 不弹帧菜单 —— 新建帧/粘贴对常驻层是破坏性的
                                        if (markerColorOf(vm, hitLayer) != null) {
                                            frameMenu = null
                                            trackMenu = TrackMenuState(
                                                hitLayer,
                                                ls.firstOrNull { it.index == hitLayer }?.name.orEmpty(),
                                                hw / 2f,
                                                rowTop,
                                            )
                                            continue@gesture
                                        }
                                        val times = vm.anim.keyframeCache[hitLayer].orEmpty()
                                        val idx = times.indexOf(hitTime)
                                        val hold = if (idx >= 0 && idx + 1 < times.size) {
                                            (times[idx + 1] - hitTime).coerceAtLeast(1)
                                        } else {
                                            (vm.anim.lastFrameHold[hitLayer] ?: 1)
                                        }
                                        val span = if (hitOnBlock) hold else 1
                                        val cellStartX = hw + hitTime * vm.anim.frameWidthPx - vm.anim.scrollPx
                                        val cellCenterX = cellStartX + (span * vm.anim.frameWidthPx) / 2f
                                        frameMenu = FrameMenuState(
                                            hitLayer, hitTime, cellCenterX, rowTop, hitOnBlock,
                                        )
                                        continue@gesture
                                    }
                                    if (b == 2) {
                                        frameMenu = null
                                    } else {
                                        frameMenu = null
                                        if (hitOnBlock && !vm.anim.isMultiSelectMode) {
                                            // 切换选中图层/轨道与播放头至被拖拽的帧, 保持 UI 与引擎完全一致
                                            vm.setCurrentLayer(hitLayer)
                                            vm.anim.selectedTrack = hitLayer
                                            vm.animationSeek(hitTime)

                                            val key = frameThumbKey(hitLayer, hitTime)
                                            val capturedThumb = vm.anim.frameThumbImages[key]
                                            val initialDx = lastChangePos.x - downPos.x
                                            dragDx = initialDx
                                            isDropping = false
                                            frameDrag = FrameDragState(hitLayer, hitTime, capturedThumb)

                                            val initTimes = vm.anim.keyframeCache[hitLayer].orEmpty()
                                            val initHold = vm.anim.lastFrameHold[hitLayer] ?: 1
                                            val initLayout = TimelineReorderHelper.computeDragLayout(
                                                times = initTimes,
                                                fromTime = hitTime,
                                                dragDx = initialDx,
                                                frameW = vm.anim.frameWidthPx,
                                                lastHold = initHold,
                                            )
                                            for ((origT, targetF) in initLayout.blockTargetFrames) {
                                                val targetOffset = (targetF - origT).toFloat()
                                                val anim = blockAnimOffsets.getOrPut(origT) { Animatable(0f) }
                                                coroutineScope.launch {
                                                    anim.animateTo(targetOffset, Motion.spatial(245))
                                                }
                                            }
                                            coroutineScope.launch {
                                                dragLift.snapTo(0f)
                                                gapAnimFrame.snapTo(initLayout.targetStartFrame.toFloat())
                                                dragLift.animateTo(1f, Motion.spatial(215, bounce = 0.20f))
                                            }

                                            while (true) {
                                                val dev = awaitPointerEvent()
                                                val pressed = dev.changes.filter { it.pressed }
                                                if (pressed.isEmpty()) {
                                                    val dr = frameDrag
                                                    if (dr != null) {
                                                        val times = vm.anim.keyframeCache[dr.layer].orEmpty()
                                                        val lastHold = vm.anim.lastFrameHold[dr.layer] ?: 1
                                                        val layout = TimelineReorderHelper.computeDragLayout(
                                                            times = times,
                                                            fromTime = dr.fromTime,
                                                            dragDx = dragDx,
                                                            frameW = vm.anim.frameWidthPx,
                                                            lastHold = lastHold,
                                                        )
                                                        val finalTargetDx = (layout.targetStartFrame - dr.fromTime) * vm.anim.frameWidthPx
                                                        liveHaptics.value.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        coroutineScope.launch {
                                                            dragGhostDx.snapTo(dragDx)
                                                            isDropping = true
                                                            launch {
                                                                dragLift.animateTo(0f, Motion.spatial(205))
                                                            }
                                                            dragGhostDx.animateTo(
                                                                targetValue = finalTargetDx,
                                                                animationSpec = Motion.spatial(205, 0f, 0.5f),
                                                            )
                                                            if (layout.targetSlot >= 0) {
                                                                vm.animationRippleMoveFrame(dr.layer, dr.fromTime, layout.targetSlot) {
                                                                    rebaseBlockOffsets(layout.blockTargetFrames)
                                                                    frameDrag = null
                                                                    isDropping = false
                                                                    dragDx = 0f
                                                                }
                                                            } else {
                                                                rebaseBlockOffsets(layout.blockTargetFrames)
                                                                frameDrag = null
                                                                isDropping = false
                                                                dragDx = 0f
                                                            }
                                                        }
                                                    } else {
                                                        dragDx = 0f
                                                    }
                                                    break
                                                }
                                                val c = pressed.firstOrNull { it.id == first.id } ?: pressed.first()
                                                val newDx = c.position.x - downPos.x
                                                if (newDx != dragDx) {
                                                    dragDx = newDx
                                                    val times = vm.anim.keyframeCache[hitLayer].orEmpty()
                                                    val lastHold = vm.anim.lastFrameHold[hitLayer] ?: 1
                                                    val layout = TimelineReorderHelper.computeDragLayout(
                                                        times = times,
                                                        fromTime = hitTime,
                                                        dragDx = dragDx,
                                                        frameW = vm.anim.frameWidthPx,
                                                        lastHold = lastHold,
                                                    )
                                                    for ((origT, targetF) in layout.blockTargetFrames) {
                                                        val targetOffset = (targetF - origT).toFloat()
                                                        val anim = blockAnimOffsets.getOrPut(origT) { Animatable(0f) }
                                                        if (anim.targetValue != targetOffset) {
                                                            coroutineScope.launch {
                                                                anim.animateTo(targetOffset, Motion.spatial(245))
                                                            }
                                                        }
                                                    }
                                                    if (gapAnimFrame.targetValue != layout.targetStartFrame.toFloat()) {
                                                        coroutineScope.launch {
                                                            gapAnimFrame.animateTo(
                                                                layout.targetStartFrame.toFloat(),
                                                                Motion.spatial(245),
                                                            )
                                                        }
                                                    }
                                                }
                                                for (cc in dev.changes) cc.consume()
                                            }
                                            continue@gesture
                                        }
                                    }
                                }
                            }

                            // 主循环: 单指滚动/平移 + 双指缩放
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                if (pressed.size >= 2) {
                                    multiTouch = true
                                    axisLocked = 0
                                    val p0 = pressed[0].position
                                    val p1 = pressed[1].position
                                    val centroid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                                    val dx = p0.x - p1.x
                                    val dy = p0.y - p1.y
                                    val dist = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)

                                    if (lastDistance > 0f) {
                                        val factor = (dist / lastDistance).coerceIn(0.85f, 1.15f)
                                        val oldW = vm.anim.frameWidthPx
                                        val newW = (oldW * factor).coerceIn(96f, 480f)
                                        val trackPivotX = centroid.x - liveHeaderW.value
                                        if (trackPivotX > 0f) {
                                            val frameAtPivot = (vm.anim.scrollPx + trackPivotX) / oldW
                                            vm.anim.scrollPx = (frameAtPivot * newW - trackPivotX).coerceAtLeast(0f)
                                        }
                                        vm.anim.frameWidthPx = newW

                                        val pan = centroid - lastCentroid
                                        vm.anim.scrollPx = (vm.anim.scrollPx - pan.x).coerceAtLeast(0f)
                                        val nextY = (liveScroll.value - pan.y).coerceIn(0f, liveMax.value)
                                        onScrollYChange(nextY)
                                    }
                                    lastCentroid = centroid
                                    lastDistance = dist
                                    for (c in ev.changes) c.consume()
                                    continue
                                }

                                if (multiTouch) continue

                                val c = pressed.firstOrNull { it.id == first.id } ?: pressed.first()
                                val dx = c.positionChange().x
                                val dy = c.positionChange().y
                                travelX += dx
                                travelY += dy
                                c.consume()

                                if (axisLocked == 0) {
                                    travelX += pendingX
                                    travelY += pendingY
                                    pendingX = 0f
                                    pendingY = 0f
                                    val ax = abs(travelX)
                                    val ay = abs(travelY)
                                    if (ax > slop || ay > slop) {
                                        axisLocked = if (ay > ax * 1.2f) 1 else 2
                                    }
                                }

                                if (axisLocked == 1) {
                                    val next = (liveScroll.value - travelY).coerceIn(0f, liveMax.value)
                                    onScrollYChange(next)
                                    travelY = 0f
                                } else {
                                    vm.anim.scrollPx = (vm.anim.scrollPx - travelX).coerceAtLeast(0f)
                                    travelX = 0f
                                }
                            }
                        }
                    }
                },
        ) {
            val trackW = (size.width - headerW).coerceAtLeast(0f)

            // —— 右侧轨道区 ——
            clipRect(left = headerW, top = 0f, right = size.width, bottom = size.height) {
                translate(left = headerW - scrollX, top = -scrollY) {
                    val contentH = (layers.size * rowPx).coerceAtLeast(size.height + scrollY)
                    val thumbInset = 3.dp.toPx()

                    val firstRow = (scrollY / rowPx).toInt().coerceAtLeast(0)
                    val lastRow = ((scrollY + size.height) / rowPx).toInt().coerceAtMost(layers.size - 1)
                    val firstFrame = (scrollX / frameW).toInt().coerceAtLeast(0)
                    val lastFrame = ((scrollX + trackW) / frameW).toInt().coerceAtLeast(0) + 1

                    for (i in firstRow..lastRow) {
                        val layer = layers[i]
                        val top = i * rowPx
                        val groupChildren = if (layer.isGroup) groupChildrenMap[layer.index].orEmpty() else emptyList()
                        val times = if (layer.isGroup) groupAggregatedKeyframes[layer.index] else cache[layer.index]

                        if (layer.isGroup) {
                            // 组轨道发丝分隔线
                            drawLine(
                                color = Morandi.hairline.copy(alpha = Morandi.hairline.alpha * 0.6f),
                                start = Offset(scrollX, top),
                                end = Offset(scrollX + trackW, top),
                                strokeWidth = 1f,
                            )
                            drawLine(
                                color = Morandi.hairline.copy(alpha = Morandi.hairline.alpha * 0.6f),
                                start = Offset(scrollX, top + rowPx),
                                end = Offset(scrollX + trackW, top + rowPx),
                                strokeWidth = 1f,
                            )
                        }

                        // 前景/背景帧: 整行铺一层淡色底, 与普通轨道一眼区分 (在帧格之前绘制)
                        val markerColor = markerColorOf(vm, layer.index)
                        if (markerColor != null) {
                            drawRect(
                                color = markerColor.copy(alpha = 0.10f),
                                topLeft = Offset(scrollX, top + 1f),
                                size = Size(trackW, (rowPx - 2f).coerceAtLeast(1f)),
                            )
                        }

                        if (!times.isNullOrEmpty()) {
                            var start = times.binarySearch(firstFrame)
                            if (start < 0) start = -(start + 1)
                            start = (start - 1).coerceAtLeast(0)
                            // 前景/背景帧整行只有一条常驻条: 始终从它自己的起点画, 不受横向裁剪影响,
                            // 也不会因为该层被弄出多余关键帧而画出第二条
                            if (markerColor != null) start = 0

                            val isDraggingThisLayer = !layer.isGroup && frameDrag?.layer == layer.index
                            val dragFrom = frameDrag?.fromTime ?: -1
                            val isTrimmingThisLayer = !layer.isGroup && trimDrag?.layer == layer.index
                            val trimTime = trimDrag?.frameTime ?: -1
                            val effectiveTrimDx = if (isSnappingTrim) trimSnapDx.value else dragDx

                            for (idx in start until times.size) {
                                val t = times[idx]
                                if (t > lastFrame + 12) break
                                // 常驻条只画一条
                                if (markerColor != null && idx > 0) break

                                val lastHold = if (layer.isGroup) {
                                    groupChildren.maxOfOrNull { vm.anim.lastFrameHold[it.index] ?: 1 } ?: 1
                                } else {
                                    vm.anim.lastFrameHold[layer.index] ?: 1
                                }
                                val next = if (idx + 1 < times.size) times[idx + 1] else t + lastHold
                                var span = (next - t).coerceAtLeast(1)
                                val isBlankKeyframe = !layer.isGroup && markerColor == null &&
                                    frameThumbKey(layer.index, t) in vm.anim.emptyKeyframes
                                // 前景/背景帧: 强制铺到动画末尾, 画出来就是一条贯穿整行的常驻条。
                                // 但**不必超过可视范围**: 画布已经 clip 过, 画到视口外只是白白让 Skia
                                // 每次重绘都去构造一个几百万像素宽的圆角矩形路径 —— 那是纯浪费。
                                if (markerColor != null) {
                                    val spanEnd = minOf(markerSpanEndFrame, lastFrame + 1)
                                    span = (spanEnd - t).coerceAtLeast(1)
                                }

                                // 正在被拖拽的块跳过本体绘制 (由浮空 ghost 块绘制)
                                if (isDraggingThisLayer && t == dragFrom) {
                                    continue
                                }

                                var visualT = t.toFloat()
                                var cellW = (span * frameW - 4f).coerceAtLeast(2f)

                                if (isTrimmingThisLayer) {
                                    if (t == trimTime) {
                                        val continuousSpanPx = (span * frameW + effectiveTrimDx).coerceAtLeast(frameW * 0.4f)
                                        cellW = (continuousSpanPx - 4f).coerceAtLeast(2f)
                                    } else if (t > trimTime) {
                                        val origSpanPx = (cache[layer.index]?.let { lTimes ->
                                            val trIdx = lTimes.indexOf(trimTime)
                                            if (trIdx in lTimes.indices && trIdx + 1 < lTimes.size) lTimes[trIdx + 1] - lTimes[trIdx] else (vm.anim.lastFrameHold[layer.index] ?: 1)
                                        } ?: 1) * frameW
                                        val continuousSpanPx = (origSpanPx + effectiveTrimDx).coerceAtLeast(frameW * 0.4f)
                                        val pushPx = (continuousSpanPx - origSpanPx).coerceAtLeast(-origSpanPx + frameW * 0.4f)
                                        visualT += pushPx / frameW
                                    }
                                } else if (isDraggingThisLayer) {
                                    // 阻尼弹簧平滑避让位移动效
                                    val animOffset = blockAnimOffsets[t]?.value ?: 0f
                                    visualT += animOffset
                                }

                                val activeTrack = if (vm.anim.selectedTrack >= 0) vm.anim.selectedTrack else vm.currentLayerIndex
                                // 前景/背景帧的条铺满整行, 在它铺到的范围内都算"当前"
                                val blockEnd = if (markerColor != null) t + span else next
                                val active = layer.index == activeTrack && currentTime >= t && currentTime < blockEnd
                                val isMultiSelected = vm.anim.isMultiSelectMode && vm.anim.selectedFrames.contains(t)
                                val cellX = visualT * frameW + 2f
                                val cellY = top + 4f
                                val cellH = rowPx - 8f

                                // 底色 (前景/背景帧用各自的标识色, 多选高亮优先级最高; 空白关键帧显式淡底)
                                val baseColor = when {
                                    isMultiSelected -> Morandi.accent.copy(alpha = 0.38f)
                                    markerColor != null -> markerColor.copy(alpha = if (active) 0.52f else 0.34f)
                                    isBlankKeyframe -> Morandi.panelHi.copy(alpha = if (active) 0.62f else 0.38f)
                                    active -> Morandi.subText.copy(alpha = 0.42f)
                                    else -> Morandi.subText.copy(alpha = 0.30f)
                                }
                                drawRoundRectCompat(
                                    color = baseColor,
                                    topLeft = Offset(cellX, cellY),
                                    size = Size(cellW, cellH),
                                )

                                // 显式空白关键帧绘制: 虚线外框 + 细斜纹 + 空心圆 (绝不隐形)
                                if (isBlankKeyframe) {
                                    val dashInset = 1.5f
                                    drawRoundRect(
                                        color = if (active) Morandi.accent.copy(alpha = 0.72f) else Morandi.subText.copy(alpha = 0.55f),
                                        topLeft = Offset(cellX + dashInset, cellY + dashInset),
                                        size = Size((cellW - dashInset * 2f).coerceAtLeast(1f), (cellH - dashInset * 2f).coerceAtLeast(1f)),
                                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                                        style = blankDashStroke,
                                    )
                                    val hatchColor = Morandi.subText.copy(alpha = 0.16f)
                                    val hatchStep = 12.dp.toPx()
                                    val hLeft = cellX + 3f
                                    val hRight = cellX + cellW - 3f
                                    val hTop = cellY + 3f
                                    val hBot = cellY + cellH - 3f
                                    val hH = (hBot - hTop).coerceAtLeast(0f)
                                    if (hRight > hLeft && hH > 2f) {
                                        var hx = hLeft - hH
                                        while (hx < hRight) {
                                            val x1 = hx.coerceAtLeast(hLeft)
                                            val y1 = (hTop + (x1 - hx)).coerceIn(hTop, hBot)
                                            val x2 = (hx + hH).coerceAtMost(hRight)
                                            val y2 = (hTop + (x2 - hx)).coerceIn(hTop, hBot)
                                            if (x2 > x1 && y2 > y1) {
                                                drawLine(
                                                    color = hatchColor,
                                                    start = Offset(x1, y1),
                                                    end = Offset(x2, y2),
                                                    strokeWidth = 1f,
                                                )
                                            }
                                            hx += hatchStep
                                        }
                                    }
                                    val circleR = (minOf(frameW, cellH) * 0.14f).coerceIn(3.5f, 7.dp.toPx())
                                    val circleCx = cellX + minOf(frameW - 4f, cellW) / 2f
                                    val circleCy = cellY + cellH / 2f
                                    drawCircle(
                                        color = if (active) Morandi.accent.copy(alpha = 0.85f) else Morandi.subText.copy(alpha = 0.62f),
                                        radius = circleR,
                                        center = Offset(circleCx, circleCy),
                                        style = blankCircleStroke,
                                    )
                                }

                                // 缩略图 (空白关键帧已由上方虚线+斜纹+空心圆指示, 不叠画缩略图)
                                if (showThumbs && !isBlankKeyframe) {
                                    val slotW = frameW - 4f
                                    val iw = slotW - thumbInset * 2f
                                    val ih = cellH - thumbInset * 2f
                                    var tw = iw
                                    var th = tw / thumbAspect
                                    if (th > ih) {
                                        th = ih
                                        tw = th * thumbAspect
                                    }
                                    val numSlots = when {
                                        // 前景/背景帧只在条首铺一张缩略图, 其余留作纯色带
                                        markerColor != null -> 1
                                        isTrimmingThisLayer && t == trimTime ->
                                            ((cellW + 4f) / frameW).roundToInt().coerceAtLeast(1)
                                        else -> span
                                    }
                                    for (f in 0 until numSlots) {
                                        val slotX = cellX + f * frameW
                                        if (slotX + tw * 0.4f <= cellX + cellW) {
                                            val dstOff = IntOffset(
                                                (slotX + (slotW - tw) / 2f).roundToInt(),
                                                (cellY + (cellH - th) / 2f).roundToInt(),
                                            )
                                            val dstSz = IntSize(
                                                tw.roundToInt().coerceAtLeast(1),
                                                th.roundToInt().coerceAtLeast(1),
                                            )
                                            if (layer.isGroup) {
                                                // 组轨道: 沿图层从底到顶堆叠绘制每个可见子层在当前时刻 t 的活动帧缩略图
                                                for (child in groupChildren) {
                                                    if (!child.visible) continue
                                                    val cTimes = cache[child.index].orEmpty()
                                                    val activeCt = AnimationLayerOps.findActiveKeyframe(cTimes, t)
                                                    if (activeCt != null) {
                                                        val cImg = thumbImages[frameThumbKey(child.index, activeCt)]
                                                        if (cImg != null) {
                                                            drawImage(
                                                                image = cImg,
                                                                dstOffset = dstOff,
                                                                dstSize = dstSz,
                                                                alpha = child.opacity.toFloat().coerceIn(0f, 1f),
                                                                filterQuality = FilterQuality.Medium,
                                                            )
                                                        }
                                                    }
                                                }
                                            } else {
                                                val img = thumbImages[frameThumbKey(layer.index, t)]
                                                if (img != null) {
                                                    drawImage(
                                                        image = img,
                                                        dstOffset = dstOff,
                                                        dstSize = dstSz,
                                                        filterQuality = FilterQuality.Medium,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // 选中高亮
                                if (isMultiSelected) {
                                    drawRoundRect(
                                        color = Morandi.accent,
                                        topLeft = Offset(cellX, cellY),
                                        size = Size(cellW, cellH),
                                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                        style = multiSelStroke,
                                    )
                                } else if (active) {
                                    val tFactor = selPop.value
                                    val bw = selBorderPx * (0.8f + 0.6f * tFactor)
                                    val glowW = selGlowPx * (0.5f + 0.7f * tFactor)
                                    val glowA = 0.12f + 0.20f * tFactor
                                    drawRoundRect(
                                        color = Morandi.accent.copy(alpha = glowA),
                                        topLeft = Offset(cellX, cellY),
                                        size = Size(cellW, cellH),
                                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                        style = Stroke(width = glowW),
                                    )
                                    drawRoundRect(
                                        color = Morandi.accent,
                                        topLeft = Offset(cellX + bw / 2f, cellY + bw / 2f),
                                        size = Size(
                                            (cellW - bw).coerceAtLeast(1f),
                                            (cellH - bw).coerceAtLeast(1f),
                                        ),
                                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                                        style = Stroke(width = bw),
                                    )
                                }

                                // 关键帧色标标签 (在选中框顶层绘制, 配合边框内缩, 绝不被遮挡)
                                val tag = if (layer.isGroup) {
                                    groupChildren.firstNotNullOfOrNull {
                                        vm.anim.keyframeTags[frameThumbKey(it.index, t)]?.takeIf { tg -> tg > 0 }
                                    } ?: 0
                                } else {
                                    vm.anim.keyframeTags[frameThumbKey(layer.index, t)] ?: 0
                                }
                                if (tag > 0) {
                                    val tagColor = when (tag) {
                                        1 -> Color(0xFFE55D42) // 原画 Key (橙红)
                                        2 -> Color(0xFF3F77B0) // 中割 Breakdown (群青)
                                        3 -> Color(0xFF4FA06B) // 草稿 Guide (青绿)
                                        else -> Color.Transparent
                                    }
                                    val borderInset = if (active || isMultiSelected) selBorderPx + 1.5f else 2.5f
                                    val stripH = 3.5f.dp.toPx()
                                    val tagTop = cellY + borderInset
                                    val tagLeft = cellX + borderInset + 1f
                                    val tagW = (cellW - (borderInset + 1f) * 2f).coerceAtLeast(1f)
                                    // 微暗衬底增强对比度, 使色标在任何明暗底色与高亮边框内均清晰醒目
                                    drawRoundRect(
                                        color = Color.Black.copy(alpha = 0.35f),
                                        topLeft = Offset(tagLeft - 0.5f, tagTop - 0.5f),
                                        size = Size(tagW + 1f, stripH + 1f),
                                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                    )
                                    drawRoundRect(
                                        color = tagColor,
                                        topLeft = Offset(tagLeft, tagTop),
                                        size = Size(tagW, stripH),
                                        cornerRadius = CornerRadius(1.8f.dp.toPx(), 1.8f.dp.toPx()),
                                    )
                                }

                                // 前景/背景帧角标 (帧格左下角, 实底 + 白字, 压在最上层不会被缩略图或高亮边框吃掉)
                                if (markerColor != null) {
                                    val badge = if (layer.index == vm.anim.backgroundLayerIndex) {
                                        markerBadgeLayouts.first
                                    } else {
                                        markerBadgeLayouts.second
                                    }
                                    val borderInset = if (active || isMultiSelected) selBorderPx + 1.5f else 2.5f
                                    val padH = 4.dp.toPx()
                                    val padV = 1.5.dp.toPx()
                                    val badgeW = badge.size.width + padH * 2f
                                    val badgeH = badge.size.height + padV * 2f
                                    val badgeLeft = cellX + borderInset + 1f
                                    val innerW = cellW - (borderInset + 1f) * 2f
                                    val innerH = cellH - borderInset * 2f
                                    // 帧格太窄/太矮时不画, 宁可不显示也不越出帧格
                                    if (badgeW <= innerW && badgeH <= innerH) {
                                        val badgeTop = cellY + cellH - borderInset - 1f - badgeH
                                        drawRoundRect(
                                            color = Color.Black.copy(alpha = 0.28f),
                                            topLeft = Offset(badgeLeft - 0.5f, badgeTop - 0.5f),
                                            size = Size(badgeW + 1f, badgeH + 1f),
                                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                                        )
                                        drawRoundRect(
                                            color = markerColor,
                                            topLeft = Offset(badgeLeft, badgeTop),
                                            size = Size(badgeW, badgeH),
                                            cornerRadius = CornerRadius(2.6.dp.toPx(), 2.6.dp.toPx()),
                                        )
                                        drawText(
                                            textLayoutResult = badge,
                                            topLeft = Offset(badgeLeft + padH, badgeTop + padV),
                                        )
                                    }
                                }

                                // 右边缘拉伸手柄 (单选及多选均展示; 组轨道与前景/背景帧无单帧拉伸边缘)
                                val showTrimHandle = !layer.isGroup && !vm.anim.isPlaying && markerColor == null && (
                                    (!vm.anim.isMultiSelectMode && active) ||
                                        (vm.anim.isMultiSelectMode && isMultiSelected)
                                )
                                if (showTrimHandle) {
                                    val handleX = cellX + cellW - trimHandleVisualW / 2f
                                    val handleH = (cellH * 0.52f).coerceAtLeast(with(density) { 14.dp.toPx() })
                                    val handleY = cellY + (cellH - handleH) / 2f
                                    drawRoundRect(
                                        color = Morandi.accent,
                                        topLeft = Offset(handleX, handleY),
                                        size = Size(trimHandleVisualW, handleH),
                                        cornerRadius = CornerRadius(trimHandleRadius, trimHandleRadius),
                                    )
                                    drawRoundRect(
                                        color = Color.White.copy(alpha = 0.90f),
                                        topLeft = Offset(handleX + 0.5f, handleY + 0.5f),
                                        size = Size(
                                            (trimHandleVisualW - 1f).coerceAtLeast(1f),
                                            (handleH - 1f).coerceAtLeast(1f),
                                        ),
                                        cornerRadius = CornerRadius(trimHandleRadius, trimHandleRadius),
                                        style = thinBorderStroke,
                                    )
                                }
                            }

                            // 实时重排避让预览: 绘制当前腾出的目标插入槽 (平滑滑移动画)
                            if (isDraggingThisLayer && frameDrag != null) {
                                val movingSpan = (cache[layer.index]?.let { lTimes ->
                                    val mIdx = lTimes.indexOf(dragFrom)
                                    if (mIdx in lTimes.indices && mIdx + 1 < lTimes.size) {
                                        lTimes[mIdx + 1] - lTimes[mIdx]
                                    } else {
                                        vm.anim.lastFrameHold[layer.index] ?: 1
                                    }
                                } ?: 1).coerceAtLeast(1)
                                val gapFrame = gapAnimFrame.value
                                val gapX = gapFrame * frameW + 2f
                                val gapW = (movingSpan * frameW - 4f).coerceAtLeast(2f)
                                val gapY = top + 4f
                                val gapH = rowPx - 8f

                                val liftAlpha = dragLift.value.coerceIn(0f, 1f)
                                if (liftAlpha > 0.02f) {
                                    drawRoundRect(
                                        color = Morandi.accent.copy(alpha = 0.20f * liftAlpha),
                                        topLeft = Offset(gapX, gapY),
                                        size = Size(gapW, gapH),
                                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                    )
                                    drawRoundRect(
                                        color = Morandi.accent.copy(alpha = 0.85f * liftAlpha),
                                        topLeft = Offset(gapX, gapY),
                                        size = Size(gapW, gapH),
                                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                        style = gapOutlineStroke,
                                    )
                                }
                            }
                        }

                        for (key in vm.anim.motionTracks[layer.id].orEmpty()) {
                            if (key.frame !in firstFrame..lastFrame) continue
                            val p = Offset((key.frame + 0.5f) * frameW, top + 7.dp.toPx())
                            val side = minOf(frameW * 0.55f, 7.dp.toPx())
                            rotate(45f, p) {
                                drawRect(Morandi.panel, p - Offset(side / 2 + 1f, side / 2 + 1f),
                                    Size(side + 2f, side + 2f))
                                drawRect(if (key.frame == currentTime) Morandi.text else Morandi.accent,
                                    p - Offset(side / 2, side / 2), Size(side, side))
                            }
                        }
                        // 末尾 "+" 快捷建帧槽 (仅在当前活动且非组/非常驻轨道末帧之后绘制)
                        val activeTrackForTail = if (vm.anim.selectedTrack >= 0) vm.anim.selectedTrack else vm.currentLayerIndex
                        if (!vm.anim.motionEditor && layer.index == activeTrackForTail && !layer.isGroup && markerColor == null &&
                            !vm.anim.isPlaying && !vm.anim.isMultiSelectMode &&
                            frameDrag == null && trimDrag == null
                        ) {
                            val tailEndFrame = if (times.isNullOrEmpty()) {
                                0
                            } else {
                                times.last() + (vm.anim.lastFrameHold[layer.index] ?: 1)
                            }
                            if (tailEndFrame in (firstFrame - 1)..(lastFrame + 1)) {
                                val slotX = tailEndFrame * frameW + 2f
                                val slotW = (frameW - 4f).coerceAtLeast(2f)
                                val slotY = top + 4f
                                val slotH = rowPx - 8f
                                val slotCorner = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                                drawRoundRect(
                                    color = Morandi.panelHi.copy(alpha = 0.24f),
                                    topLeft = Offset(slotX, slotY),
                                    size = Size(slotW, slotH),
                                    cornerRadius = slotCorner,
                                )
                                drawRoundRect(
                                    color = Morandi.subText.copy(alpha = 0.48f),
                                    topLeft = Offset(slotX + 1f, slotY + 1f),
                                    size = Size((slotW - 2f).coerceAtLeast(1f), (slotH - 2f).coerceAtLeast(1f)),
                                    cornerRadius = slotCorner,
                                    style = tailDashStroke,
                                )
                                val plusCx = slotX + slotW / 2f
                                val plusCy = slotY + slotH / 2f
                                val plusHalf = (minOf(slotW, slotH) * 0.16f).coerceIn(4f, 8.dp.toPx())
                                val plusStrokeW = 1.6.dp.toPx()
                                val plusColor = Morandi.accent.copy(alpha = 0.85f)
                                drawLine(
                                    color = plusColor,
                                    start = Offset(plusCx - plusHalf, plusCy),
                                    end = Offset(plusCx + plusHalf, plusCy),
                                    strokeWidth = plusStrokeW,
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = plusColor,
                                    start = Offset(plusCx, plusCy - plusHalf),
                                    end = Offset(plusCx, plusCy + plusHalf),
                                    strokeWidth = plusStrokeW,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }

                    val headX = currentTime * frameW + frameW / 2f
                    drawLine(
                        color = Morandi.accent,
                        start = Offset(headX, 0f),
                        end = Offset(headX, contentH),
                        strokeWidth = 2f,
                    )

                    // 拖拽跟随 ghost 块 (支持浮空放大微动效、投影光晕、缩略图与松手吸附落槽)
                    frameDrag?.let { drg ->
                        val row = layers.indexOfFirst { it.index == drg.layer }
                        if (row >= 0) {
                            val t = drg.fromTime
                            val lastHold = vm.anim.lastFrameHold[drg.layer] ?: 1
                            val next = cache[drg.layer]?.firstOrNull { it > t } ?: (t + lastHold)
                            val span = (next - t).coerceAtLeast(1)
                            val baseW = (span * frameW - 4f).coerceAtLeast(2f)
                            val baseH = rowPx - 8f

                            val lift = dragLift.value
                            val scale = 1f + 0.06f * lift
                            val gw = baseW * scale
                            val gh = baseH * scale

                            val effectiveGhostDx = if (isDropping) dragGhostDx.value else dragDx
                            val baseY = row * rowPx + 4f
                            val gy = baseY - 4.dp.toPx() * lift - (gh - baseH) / 2f
                            val baseX = t * frameW + 2f + effectiveGhostDx
                            val gx = baseX - (gw - baseW) / 2f

                            // 浮空阴影
                            if (lift > 0.05f) {
                                drawRoundRect(
                                    color = Color.Black.copy(alpha = 0.25f * lift),
                                    topLeft = Offset(gx + 2.dp.toPx() * lift, gy + 4.dp.toPx() * lift),
                                    size = Size(gw, gh),
                                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                )
                            }

                            drawRoundRect(
                                color = Morandi.subText.copy(alpha = 0.45f),
                                topLeft = Offset(gx, gy),
                                size = Size(gw, gh),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            )
                            drawRoundRect(
                                color = Morandi.accent,
                                topLeft = Offset(gx, gy),
                                size = Size(gw, gh),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                style = Stroke(width = selBorderPx * (1f + 0.3f * lift)),
                            )

                            // 缩略图
                            val img = drg.thumbBitmap ?: thumbImages[frameThumbKey(drg.layer, t)]
                            if (showThumbs && img != null) {
                                val slotW = frameW - 4f
                                val iw = slotW - thumbInset * 2f
                                val ih = baseH - thumbInset * 2f
                                var tw = iw
                                var th = tw / thumbAspect
                                if (th > ih) {
                                    th = ih
                                    tw = th * thumbAspect
                                }
                                tw *= scale
                                th *= scale
                                for (f in 0 until span) {
                                    val slotX = gx + f * frameW * scale
                                    drawImage(
                                        image = img,
                                        dstOffset = IntOffset(
                                            (slotX + (gw / span - tw) / 2f).roundToInt(),
                                            (gy + (gh - th) / 2f).roundToInt(),
                                        ),
                                        dstSize = IntSize(
                                            tw.roundToInt().coerceAtLeast(1),
                                            th.roundToInt().coerceAtLeast(1),
                                        ),
                                        filterQuality = FilterQuality.Medium,
                                    )
                                }
                            }
                        }
                    }

                    // 边缘拉伸时的气泡提示 (跟随连续拉伸边缘并平滑吸附)
                    trimDrag?.let { td ->
                        val row = layers.indexOfFirst { it.index == td.layer }
                        if (row >= 0) {
                            val effectiveTrimDx = if (isSnappingTrim) trimSnapDx.value else dragDx
                            val curSpan = (td.origSpan + (effectiveTrimDx / frameW).roundToInt()).coerceAtLeast(1)
                            val tipText = context.resources.getQuantityString(R.plurals.timeline_span_tip, curSpan, curSpan, curSpan)
                            val tipLayout = textMeasurer.measure(
                                text = tipText,
                                style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            )
                            val bubbleW = tipLayout.size.width + 16f
                            val bubbleH = tipLayout.size.height + 8f
                            val continuousSpanPx = (td.origSpan * frameW + effectiveTrimDx).coerceAtLeast(frameW * 0.4f)
                            val bx = td.frameTime * frameW + continuousSpanPx - bubbleW / 2f
                            val by = if (row * rowPx - bubbleH - 6f < scrollY) (row + 1) * rowPx + 6f else row * rowPx - bubbleH - 6f

                            drawRoundRect(
                                color = Morandi.panelHi.copy(alpha = 0.96f),
                                topLeft = Offset(bx, by),
                                size = Size(bubbleW, bubbleH),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            )
                            drawRoundRect(
                                color = Morandi.accent.copy(alpha = 0.8f),
                                topLeft = Offset(bx, by),
                                size = Size(bubbleW, bubbleH),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                style = tipOutlineStroke,
                            )
                            drawText(
                                textLayoutResult = tipLayout,
                                topLeft = Offset(bx + 8f, by + 4f),
                            )
                        }
                    }
                }
            }

            // —— 左侧轨道头 (显式控件: 眼睛 + 每轨道洋葱皮灯泡 + 图层名 + ⋮ 菜单按钮) ——
            if (layers.isNotEmpty()) {
                val onionModes = vm.anim.layerOnionModes
                val globalOnionOn = vm.anim.onionSkin || vm.anim.isTemporaryOnionSkin
                clipRect(left = 0f, top = 0f, right = headerW, bottom = size.height) {
                    translate(top = -scrollY) {
                        val firstRow = (scrollY / rowPx).toInt().coerceAtLeast(0)
                        val lastRow = ((scrollY + size.height) / rowPx).toInt().coerceAtMost(layers.size - 1)
                        for (i in firstRow..lastRow) {
                            val layer = layers[i]
                            val rowCenterY = i * rowPx + rowPx / 2f
                            val isCurLayer = (layer.index == vm.currentLayerIndex)
                            val headerMarkerColor = markerColorOf(vm, layer.index)
                            val hasOnionBtn = !layer.isGroup && headerMarkerColor == null
                            val leftIconsEnd = headPadPx + eyeZonePx + if (hasOnionBtn) onionZonePx else 0f

                            if (layer.isGroup) {
                                // 组头底色与上下发丝边框
                                drawRect(
                                    color = if (isCurLayer) Morandi.panelHi.copy(alpha = 0.85f) else Morandi.panelHi.copy(alpha = 0.50f),
                                    topLeft = Offset(0f, i * rowPx),
                                    size = Size(headerW, rowPx),
                                )
                                drawLine(
                                    color = Morandi.hairline,
                                    start = Offset(0f, i * rowPx),
                                    end = Offset(headerW, i * rowPx),
                                    strokeWidth = 1f,
                                )
                                drawLine(
                                    color = Morandi.hairline,
                                    start = Offset(0f, i * rowPx + rowPx),
                                    end = Offset(headerW, i * rowPx + rowPx),
                                    strokeWidth = 1f,
                                )

                                // 展开/折叠折线箭头 (零分配 drawLine)
                                val isCollapsed = layer.name in vm.anim.timelineCollapsedGroups
                                val triCx = leftIconsEnd + 5.dp.toPx()
                                val triR = 3.2f.dp.toPx()
                                val triSw = 1.6f.dp.toPx()
                                if (isCollapsed) {
                                    drawLine(
                                        color = Morandi.accent,
                                        start = Offset(triCx - triR * 0.45f, rowCenterY - triR),
                                        end = Offset(triCx + triR * 0.65f, rowCenterY),
                                        strokeWidth = triSw,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        color = Morandi.accent,
                                        start = Offset(triCx + triR * 0.65f, rowCenterY),
                                        end = Offset(triCx - triR * 0.45f, rowCenterY + triR),
                                        strokeWidth = triSw,
                                        cap = StrokeCap.Round,
                                    )
                                } else {
                                    drawLine(
                                        color = Morandi.subText,
                                        start = Offset(triCx - triR, rowCenterY - triR * 0.45f),
                                        end = Offset(triCx, rowCenterY + triR * 0.65f),
                                        strokeWidth = triSw,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        color = Morandi.subText,
                                        start = Offset(triCx, rowCenterY + triR * 0.65f),
                                        end = Offset(triCx + triR, rowCenterY - triR * 0.45f),
                                        strokeWidth = triSw,
                                        cap = StrokeCap.Round,
                                    )
                                }
                            } else if (layer.depth > 0) {
                                // 子图层树形引导线 (直角拐角连接)
                                val guideX = leftIconsEnd + (layer.depth.coerceAtMost(3) - 0.5f) * childIndentStepPx
                                val branchEndX = guideX + 5.dp.toPx()
                                val guideColor = Morandi.subText.copy(alpha = 0.35f)
                                val lw = 1.2f.dp.toPx()
                                drawLine(
                                    color = guideColor,
                                    start = Offset(guideX, i * rowPx),
                                    end = Offset(guideX, rowCenterY),
                                    strokeWidth = lw,
                                )
                                drawLine(
                                    color = guideColor,
                                    start = Offset(guideX, rowCenterY),
                                    end = Offset(branchEndX, rowCenterY),
                                    strokeWidth = lw,
                                )
                            }

                            // 1. 可见性眼睛图标
                            if (!layer.visible) {
                                drawRoundRect(
                                    color = Morandi.panel.copy(alpha = 0.7f),
                                    topLeft = Offset(
                                        headPadPx + (eyeZonePx - eyeBgSizePx) / 2f,
                                        rowCenterY - eyeBgSizePx / 2f,
                                    ),
                                    size = Size(eyeBgSizePx, eyeBgSizePx),
                                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                                )
                            }
                            val icon = if (layer.visible) eyePainter else eyeOffPainter
                            val iconTint = if (layer.visible) Morandi.icon else Morandi.subText.copy(alpha = 0.45f)
                            translate(
                                left = headPadPx + (eyeZonePx - eyeIconSizePx) / 2f,
                                top = rowCenterY - eyeIconSizePx / 2f,
                            ) {
                                with(icon) {
                                    draw(
                                        size = Size(eyeIconSizePx, eyeIconSizePx),
                                        colorFilter = ColorFilter.tint(iconTint),
                                    )
                                }
                            }

                            // 2. 每轨道独立洋葱皮灯泡图标 (仅可动画非组/非常驻图层)
                            if (hasOnionBtn) {
                                val mode = onionModes[layer.index] ?: 0
                                val bulbCx = headPadPx + eyeZonePx + onionZonePx / 2f
                                val bulbFilled: Boolean
                                val bulbCrossed: Boolean
                                val bulbColor: Color
                                when {
                                    mode > 0 -> {
                                        // 固定开启 (Pinned ON)
                                        bulbFilled = true
                                        bulbCrossed = false
                                        bulbColor = if (globalOnionOn) Morandi.accent else Morandi.accent.copy(alpha = 0.55f)
                                    }
                                    mode < 0 -> {
                                        // 固定关闭 (Pinned OFF)
                                        bulbFilled = false
                                        bulbCrossed = true
                                        bulbColor = Morandi.subText.copy(alpha = 0.45f)
                                    }
                                    isCurLayer && globalOnionOn -> {
                                        // 自动跟随当前层激活 (Auto active)
                                        bulbFilled = true
                                        bulbCrossed = false
                                        bulbColor = Morandi.accent.copy(alpha = 0.68f)
                                    }
                                    else -> {
                                        // 未激活 (Inactive subtle outline)
                                        bulbFilled = false
                                        bulbCrossed = false
                                        bulbColor = Morandi.subText.copy(alpha = 0.38f)
                                    }
                                }
                                drawOnionBulbAt(
                                    cx = bulbCx,
                                    cy = rowCenterY,
                                    iconSize = onionIconSizePx,
                                    color = bulbColor,
                                    filled = bulbFilled,
                                    crossed = bulbCrossed,
                                    stroke = bulbStroke,
                                )
                            }

                            // 前景/背景帧: 轨道头右缘竖条, 与轨道区整行底纹连成一体
                            if (headerMarkerColor != null) {
                                val barW = 3.dp.toPx()
                                drawRoundRect(
                                    color = headerMarkerColor,
                                    topLeft = Offset(headerW - barW, i * rowPx + 3f),
                                    size = Size(barW, (rowPx - 6f).coerceAtLeast(1f)),
                                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                                )
                            }

                            // 3. 图层名称
                            if (rowPx > 32f) {
                                nameLayouts[layer.index]?.let { layout ->
                                    val curTextX = if (layer.isGroup) {
                                        leftIconsEnd + groupIndentPx
                                    } else if (layer.depth > 0) {
                                        leftIconsEnd + (layer.depth.coerceAtMost(3) - 0.5f) * childIndentStepPx + childIndentOffsetPx
                                    } else {
                                        leftIconsEnd + textGapPx
                                    }
                                    drawText(
                                        textLayoutResult = layout,
                                        color = if (isCurLayer) Morandi.accent else if (layer.isGroup) Morandi.text else Morandi.text.copy(alpha = 0.88f),
                                        topLeft = Offset(curTextX, rowCenterY - layout.size.height / 2f),
                                    )
                                }
                            }

                            // 4. 轨道右侧可见 "⋮" 轨道菜单按钮
                            val moreCx = headerW - headPadPx - moreZonePx / 2f
                            drawMoreDotsAt(
                                cx = moreCx,
                                cy = rowCenterY,
                                iconSize = moreIconSizePx,
                                color = if (isCurLayer) Morandi.text.copy(alpha = 0.78f) else Morandi.subText.copy(alpha = 0.60f),
                            )
                        }
                    }
                }
            }

            // —— 轨道头与轨道区分界线及宽度调整拖拽手柄 ——
            val isSplitterActive = isDraggingSplitter
            val splitLineColor = if (isSplitterActive) Morandi.accent else Morandi.hairline
            val splitLineWidth = if (isSplitterActive) 2.dp.toPx() else 1.dp.toPx()
            drawLine(
                color = splitLineColor,
                start = Offset(headerW, 0f),
                end = Offset(headerW, size.height),
                strokeWidth = splitLineWidth,
            )
            if (onTrackHeaderWChange != null) {
                val handleH = with(density) { 32.dp.toPx() }
                val handleW = with(density) { (if (isSplitterActive) 4.5f else 3.5f).dp.toPx() }
                val handleY = (size.height - handleH) / 2f
                val handleColor = if (isSplitterActive) Morandi.accent else Morandi.subText.copy(alpha = 0.45f)
                drawRoundRect(
                    color = handleColor,
                    topLeft = Offset(headerW - handleW / 2f, handleY),
                    size = Size(handleW, handleH),
                    cornerRadius = CornerRadius(handleW / 2f, handleW / 2f),
                )
                if (isSplitterActive) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.90f),
                        topLeft = Offset(headerW - handleW / 2f + 0.5f, handleY + 0.5f),
                        size = Size(handleW - 1f, handleH - 1f),
                        cornerRadius = CornerRadius(handleW / 2f, handleW / 2f),
                        style = thinBorderStroke,
                    )
                }
            }

            PerfTrace.tickNanos(
                name = "timeline.draw",
                nanos = android.os.SystemClock.elapsedRealtimeNanos(),
            )
        }

        // 上下文弹出菜单
        FrameMenuPopup(
            menu = frameMenu,
            vm = vm,
            canvasWpx = canvasWpx,
            trackAreaTopInWindow = trackAreaTopInWindow,
            rowPx = rowPx,
            haptics = liveHaptics.value,
            onDismiss = { frameMenu = null },
        )

        TrackMenuPopup(
            menu = trackMenu,
            vm = vm,
            canvasWpx = canvasWpx,
            trackAreaTopInWindow = trackAreaTopInWindow,
            rowPx = rowPx,
            onDismiss = { trackMenu = null },
        )
    }
}
