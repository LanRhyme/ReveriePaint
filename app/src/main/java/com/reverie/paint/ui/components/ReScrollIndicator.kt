/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.ScrollIndicatorMath
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 抽象滚动容器适配器: 让 [ReScrollIndicator] 以统一代码路径驱动 ScrollState / LazyListState / LazyGridState。
 */
@Stable
private interface ReScrollAdapter {
    val isScrollInProgress: Boolean
    val canScroll: Boolean
    val progress: Float
    val viewportPx: Float
    val scrollablePx: Float
    suspend fun scrollToProgress(progress: Float)
    suspend fun animateToProgress(progress: Float)
}

@Composable
private fun rememberScrollStateAdapter(state: ScrollState): ReScrollAdapter {
    return remember(state) {
        object : ReScrollAdapter {
            override val isScrollInProgress: Boolean
                get() = state.isScrollInProgress
            override val canScroll: Boolean
                get() = state.canScrollForward || state.canScrollBackward
            override val progress: Float
                get() = ScrollIndicatorMath.computeScrollProgress(state.value, state.maxValue)
            override val viewportPx: Float
                get() = state.viewportSize.toFloat().coerceAtLeast(0f)
            override val scrollablePx: Float
                get() = state.maxValue.toFloat().coerceAtLeast(0f)

            override suspend fun scrollToProgress(progress: Float) {
                val target = (progress.coerceIn(0f, 1f) * state.maxValue).toInt()
                state.scrollTo(target)
            }

            override suspend fun animateToProgress(progress: Float) {
                val target = (progress.coerceIn(0f, 1f) * state.maxValue).toInt()
                state.animateScrollTo(target)
            }
        }
    }
}

private data class LazyListMetrics(
    val avgSize: Float,
    val total: Int,
    val firstIndex: Int,
    val firstScrolledOffset: Int,
    val spacing: Float,
    val beforePadding: Float,
    val afterPadding: Float,
)

@Composable
private fun rememberLazyListAdapter(state: LazyListState): ReScrollAdapter {
    return remember(state) {
        object : ReScrollAdapter {
            override val isScrollInProgress: Boolean
                get() = state.isScrollInProgress
            override val canScroll: Boolean
                get() = state.canScrollForward || state.canScrollBackward
            override val viewportPx: Float
                get() = state.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(0f)

            private fun metrics(): LazyListMetrics? {
                val info = state.layoutInfo
                val total = info.totalItemsCount
                val visible = info.visibleItemsInfo
                if (total <= 0 || visible.isEmpty()) return null
                val avgSize = (visible.sumOf { it.size } / visible.size.toFloat()).coerceAtLeast(1f)
                val first = visible.first()
                return LazyListMetrics(
                    avgSize = avgSize,
                    total = total,
                    firstIndex = first.index.coerceAtLeast(0),
                    firstScrolledOffset = (-first.offset).coerceAtLeast(0),
                    spacing = info.mainAxisItemSpacing.toFloat().coerceAtLeast(0f),
                    beforePadding = info.beforeContentPadding.toFloat().coerceAtLeast(0f),
                    afterPadding = info.afterContentPadding.toFloat().coerceAtLeast(0f),
                )
            }

            override val progress: Float
                get() {
                    val m = metrics() ?: return 0f
                    return ScrollIndicatorMath.computeLazyProgress(
                        firstVisibleLineIndex = m.firstIndex,
                        firstVisibleLineOffsetPx = m.firstScrolledOffset,
                        avgLineSizePx = m.avgSize,
                        totalLines = m.total,
                        viewportPx = viewportPx,
                        canScrollBackward = state.canScrollBackward,
                        canScrollForward = state.canScrollForward,
                        mainAxisSpacingPx = m.spacing,
                        beforeContentPaddingPx = m.beforePadding,
                        afterContentPaddingPx = m.afterPadding,
                    )
                }

            override val scrollablePx: Float
                get() {
                    val m = metrics() ?: return 0f
                    val total = ScrollIndicatorMath.estimateLazyContentHeightPx(
                        avgLineSizePx = m.avgSize,
                        totalLines = m.total,
                        mainAxisSpacingPx = m.spacing,
                        beforeContentPaddingPx = m.beforePadding,
                        afterContentPaddingPx = m.afterPadding,
                    )
                    return (total - viewportPx).coerceAtLeast(0f)
                }

            override suspend fun scrollToProgress(progress: Float) {
                val m = metrics() ?: return
                val (index, offset) = ScrollIndicatorMath.progressToLazyTarget(
                    progress = progress,
                    totalItems = m.total,
                    itemsPerLine = 1,
                    avgLineSizePx = m.avgSize,
                    viewportPx = viewportPx,
                    mainAxisSpacingPx = m.spacing,
                    beforeContentPaddingPx = m.beforePadding,
                    afterContentPaddingPx = m.afterPadding,
                )
                state.scrollToItem(index, offset)
            }

            override suspend fun animateToProgress(progress: Float) {
                val m = metrics() ?: return
                val (index, offset) = ScrollIndicatorMath.progressToLazyTarget(
                    progress = progress,
                    totalItems = m.total,
                    itemsPerLine = 1,
                    avgLineSizePx = m.avgSize,
                    viewportPx = viewportPx,
                    mainAxisSpacingPx = m.spacing,
                    beforeContentPaddingPx = m.beforePadding,
                    afterContentPaddingPx = m.afterPadding,
                )
                state.animateScrollToItem(index, offset)
            }
        }
    }
}

private data class LazyGridMetrics(
    val avgRowSize: Float,
    val totalRows: Int,
    val itemsPerRow: Int,
    val firstVisibleRow: Int,
    val firstRowOffsetPx: Int,
    val spacing: Float,
    val beforePadding: Float,
    val afterPadding: Float,
)

@Composable
private fun rememberLazyGridAdapter(state: LazyGridState): ReScrollAdapter {
    return remember(state) {
        object : ReScrollAdapter {
            override val isScrollInProgress: Boolean
                get() = state.isScrollInProgress
            override val canScroll: Boolean
                get() = state.canScrollForward || state.canScrollBackward
            override val viewportPx: Float
                get() = state.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(0f)

            private fun metrics(): LazyGridMetrics? {
                val info = state.layoutInfo
                val total = info.totalItemsCount
                val visible = info.visibleItemsInfo
                if (total <= 0 || visible.isEmpty()) return null

                var distinctRows = 0
                var rowHeightSum = 0
                var lastRow = Int.MIN_VALUE
                var currentRowMax = 0
                var maxCol = 0
                for (item in visible) {
                    if (item.column > maxCol) maxCol = item.column
                    if (item.row != lastRow) {
                        if (lastRow != Int.MIN_VALUE) {
                            rowHeightSum += currentRowMax
                            distinctRows++
                        }
                        lastRow = item.row
                        currentRowMax = item.size.height
                    } else if (item.size.height > currentRowMax) {
                        currentRowMax = item.size.height
                    }
                }
                if (lastRow != Int.MIN_VALUE) {
                    rowHeightSum += currentRowMax
                    distinctRows++
                }

                val avgRowSize = (rowHeightSum.toFloat() / distinctRows.coerceAtLeast(1)).coerceAtLeast(1f)
                val cols = (maxCol + 1).coerceAtLeast(1)
                val lastVisible = visible.last()
                val remainingItems = (total - 1 - lastVisible.index).coerceAtLeast(0)
                val totalRows = (lastVisible.row + 1 + ((remainingItems + cols - 1) / cols)).coerceAtLeast(1)
                val firstVisible = visible.first()
                val firstRow = firstVisible.row.coerceAtLeast(0)
                val firstOffset = (-firstVisible.offset.y).coerceAtLeast(0)

                return LazyGridMetrics(
                    avgRowSize = avgRowSize,
                    totalRows = totalRows,
                    itemsPerRow = cols,
                    firstVisibleRow = firstRow,
                    firstRowOffsetPx = firstOffset,
                    spacing = info.mainAxisItemSpacing.toFloat().coerceAtLeast(0f),
                    beforePadding = info.beforeContentPadding.toFloat().coerceAtLeast(0f),
                    afterPadding = info.afterContentPadding.toFloat().coerceAtLeast(0f),
                )
            }

            override val progress: Float
                get() {
                    val m = metrics() ?: return 0f
                    return ScrollIndicatorMath.computeLazyProgress(
                        firstVisibleLineIndex = m.firstVisibleRow,
                        firstVisibleLineOffsetPx = m.firstRowOffsetPx,
                        avgLineSizePx = m.avgRowSize,
                        totalLines = m.totalRows,
                        viewportPx = viewportPx,
                        canScrollBackward = state.canScrollBackward,
                        canScrollForward = state.canScrollForward,
                        mainAxisSpacingPx = m.spacing,
                        beforeContentPaddingPx = m.beforePadding,
                        afterContentPaddingPx = m.afterPadding,
                    )
                }

            override val scrollablePx: Float
                get() {
                    val m = metrics() ?: return 0f
                    val total = ScrollIndicatorMath.estimateLazyContentHeightPx(
                        avgLineSizePx = m.avgRowSize,
                        totalLines = m.totalRows,
                        mainAxisSpacingPx = m.spacing,
                        beforeContentPaddingPx = m.beforePadding,
                        afterContentPaddingPx = m.afterPadding,
                    )
                    return (total - viewportPx).coerceAtLeast(0f)
                }

            override suspend fun scrollToProgress(progress: Float) {
                val m = metrics() ?: return
                val total = state.layoutInfo.totalItemsCount
                val (index, offset) = ScrollIndicatorMath.progressToLazyTarget(
                    progress = progress,
                    totalItems = total,
                    itemsPerLine = m.itemsPerRow,
                    avgLineSizePx = m.avgRowSize,
                    viewportPx = viewportPx,
                    mainAxisSpacingPx = m.spacing,
                    beforeContentPaddingPx = m.beforePadding,
                    afterContentPaddingPx = m.afterPadding,
                )
                state.scrollToItem(index, offset)
            }

            override suspend fun animateToProgress(progress: Float) {
                val m = metrics() ?: return
                val total = state.layoutInfo.totalItemsCount
                val (index, offset) = ScrollIndicatorMath.progressToLazyTarget(
                    progress = progress,
                    totalItems = total,
                    itemsPerLine = m.itemsPerRow,
                    avgLineSizePx = m.avgRowSize,
                    viewportPx = viewportPx,
                    mainAxisSpacingPx = m.spacing,
                    beforeContentPaddingPx = m.beforePadding,
                    afterContentPaddingPx = m.afterPadding,
                )
                state.animateScrollToItem(index, offset)
            }
        }
    }
}

/**
 * 置于可滚动容器右上角的无边框悬浮发光滚动指示器（[ScrollState] 版）。
 */
@Composable
fun ReScrollIndicator(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLength: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) {
    ReScrollIndicatorCore(
        adapter = rememberScrollStateAdapter(scrollState),
        modifier = modifier,
        topPadding = topPadding,
        endPadding = endPadding,
        trackLengthOverride = trackLength,
        minOverflowRatio = minOverflowRatio,
        minOverflowDp = minOverflowDp,
    )
}

/**
 * 置于可滚动容器右上角的无边框悬浮发光滚动指示器（[LazyListState] 版）。
 */
@Composable
fun ReScrollIndicator(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLength: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) {
    ReScrollIndicatorCore(
        adapter = rememberLazyListAdapter(listState),
        modifier = modifier,
        topPadding = topPadding,
        endPadding = endPadding,
        trackLengthOverride = trackLength,
        minOverflowRatio = minOverflowRatio,
        minOverflowDp = minOverflowDp,
    )
}

/**
 * 置于可滚动容器右上角的无边框悬浮发光滚动指示器（[LazyGridState] 版）。
 */
@Composable
fun ReScrollIndicator(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLength: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) {
    ReScrollIndicatorCore(
        adapter = rememberLazyGridAdapter(gridState),
        modifier = modifier,
        topPadding = topPadding,
        endPadding = endPadding,
        trackLengthOverride = trackLength,
        minOverflowRatio = minOverflowRatio,
        minOverflowDp = minOverflowDp,
    )
}

/**
 * BoxScope 便捷扩展: 自动对齐页面/容器右上角（`Alignment.TopEnd`）。
 */
@Composable
fun BoxScope.ReTopRightScrollIndicator(
    scrollState: ScrollState,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLength: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) = ReScrollIndicator(
    scrollState = scrollState,
    modifier = Modifier.align(Alignment.TopEnd),
    topPadding = topPadding,
    endPadding = endPadding,
    trackLength = trackLength,
    minOverflowRatio = minOverflowRatio,
    minOverflowDp = minOverflowDp,
)

@Composable
fun BoxScope.ReTopRightScrollIndicator(
    listState: LazyListState,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLength: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) = ReScrollIndicator(
    listState = listState,
    modifier = Modifier.align(Alignment.TopEnd),
    topPadding = topPadding,
    endPadding = endPadding,
    trackLength = trackLength,
    minOverflowRatio = minOverflowRatio,
    minOverflowDp = minOverflowDp,
)

@Composable
fun BoxScope.ReTopRightScrollIndicator(
    gridState: LazyGridState,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLength: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) = ReScrollIndicator(
    gridState = gridState,
    modifier = Modifier.align(Alignment.TopEnd),
    topPadding = topPadding,
    endPadding = endPadding,
    trackLength = trackLength,
    minOverflowRatio = minOverflowRatio,
    minOverflowDp = minOverflowDp,
)

private fun Modifier.pillGlow(
    color: Color,
    cornerRadius: Dp,
    blurRadius: Dp,
    alpha: Float,
): Modifier = drawBehind {
    val shadowColor = color.copy(alpha = alpha).toArgb()
    val transparent = color.copy(alpha = 0f).toArgb()
    drawIntoCanvas { canvas ->
        val paint = Paint()
        val frameworkPaint = paint.asFrameworkPaint()
        frameworkPaint.color = transparent
        frameworkPaint.setShadowLayer(blurRadius.toPx(), 0f, 0f, shadowColor)
        val radiusPx = cornerRadius.toPx()
        canvas.drawRoundRect(
            0f,
            0f,
            size.width,
            size.height,
            radiusPx,
            radiusPx,
            paint,
        )
    }
}

@Composable
private fun ReScrollIndicatorCore(
    adapter: ReScrollAdapter,
    modifier: Modifier = Modifier,
    topPadding: Dp = 8.dp,
    endPadding: Dp = 6.dp,
    trackLengthOverride: Dp? = null,
    minOverflowRatio: Float = 0f,
    minOverflowDp: Dp = 0.dp,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val motionOff = Motion.currentSpeed == UiAnimationSpeed.OFF

    val minOverflowPx = with(density) { minOverflowDp.toPx() }
    val viewportPx by remember(adapter) { derivedStateOf { adapter.viewportPx } }
    val canScroll by remember(adapter, minOverflowRatio, minOverflowPx) {
        derivedStateOf {
            ScrollIndicatorMath.meetsScrollOverflowThreshold(
                canScroll = adapter.canScroll,
                viewportPx = adapter.viewportPx,
                scrollablePx = adapter.scrollablePx,
                minOverflowRatio = minOverflowRatio,
                minOverflowPx = minOverflowPx,
            )
        }
    }

    var isVisible by remember { mutableStateOf(false) }
    var isInteracting by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }

    // 合并高频拖拽事件，串行执行 scrollToProgress，避免并发 MutatorMutex 互相取消导致卡死或跳回顶部
    val dragChannel = remember(adapter) { Channel<Float>(Channel.CONFLATED) }
    LaunchedEffect(dragChannel) {
        for (targetProgress in dragChannel) {
            adapter.scrollToProgress(targetProgress)
        }
    }

    LaunchedEffect(adapter.isScrollInProgress, canScroll, isInteracting) {
        if (!canScroll) {
            isVisible = false
            return@LaunchedEffect
        }
        if (adapter.isScrollInProgress || isInteracting) {
            isVisible = true
        } else if (isVisible) {
            delay(1000L)
            if (!isInteracting && !adapter.isScrollInProgress) {
                isVisible = false
            }
        }
    }

    val containerHeightDp = with(density) {
        val usable = (viewportPx - topPadding.toPx()).coerceAtLeast(0f)
        usable.toDp().value
    }
    val resolvedTrackLength = trackLengthOverride
        ?: ScrollIndicatorMath.computeTrackLengthDp(containerHeightDp).dp
    val trackLengthPx = with(density) { resolvedTrackLength.toPx() }
    val preferredThumbPx = with(density) { 32.dp.toPx() }
    val thumbLengthPx = ScrollIndicatorMath.computeCompactThumbLengthPx(
        trackLengthPx = trackLengthPx,
        preferredThumbPx = preferredThumbPx,
    )
    val thumbLengthDp = with(density) { thumbLengthPx.toDp() }

    val alpha by animateFloatAsState(
        targetValue = if (isVisible && canScroll) 1f else 0f,
        animationSpec = Motion.exitTween(if (isVisible) 200 else 380),
        label = "ScrollAlpha",
    )
    if (!canScroll || (alpha <= 0.01f && !isVisible && !isInteracting)) return

    val scale by animateFloatAsState(
        targetValue = if (isInteracting) 1.2f else 1f,
        animationSpec = Motion.springSpec(dampingRatio = 0.9f, stiffness = 600f),
        label = "ScrollExpand",
    )
    val trackWidth = 7.dp * scale

    val currentAdapter by rememberUpdatedState(adapter)
    val currentTrackPx by rememberUpdatedState(trackLengthPx)
    val currentThumbPx by rememberUpdatedState(thumbLengthPx)
    val verticalTouchPad = 6.dp
    val verticalTouchPadPx = with(density) { verticalTouchPad.toPx() }
    val hitEnabled = (isVisible || isInteracting) && canScroll

    var wasAtBoundary by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .padding(top = topPadding, end = endPadding)
            // 使用 requiredSize 锁死热区尺寸，杜绝父级约束或动画容器把它撑成全屏遮罩
            .requiredSize(width = 24.dp, height = resolvedTrackLength + verticalTouchPad * 2)
            .graphicsLayer { this.alpha = if (motionOff) if (isVisible) 1f else 0f else alpha }
            // pointerInput 不以动态尺寸/进度为 key，避免拖拽中途触发重启；仅在显隐切换时挂载/卸载
            .then(
                if (hitEnabled) {
                    Modifier
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    isInteracting = true
                                    val initial = currentAdapter.progress
                                    dragProgress = initial
                                    wasAtBoundary = initial <= 0.005f || initial >= 0.995f
                                    val yOnTrack = offset.y - verticalTouchPadPx
                                    val p = ScrollIndicatorMath.pointerToProgress(
                                        pointerPx = yOnTrack,
                                        trackLengthPx = currentTrackPx,
                                        thumbLengthPx = currentThumbPx,
                                    )
                                    dragProgress = p
                                    dragChannel.trySend(p)
                                },
                                onDragEnd = { isInteracting = false },
                                onDragCancel = { isInteracting = false },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val yOnTrack = change.position.y - verticalTouchPadPx
                                    val p = ScrollIndicatorMath.pointerToProgress(
                                        pointerPx = yOnTrack,
                                        trackLengthPx = currentTrackPx,
                                        thumbLengthPx = currentThumbPx,
                                    )
                                    dragProgress = p
                                    val atBoundary = p <= 0.005f || p >= 0.995f
                                    if (atBoundary && !wasAtBoundary) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    wasAtBoundary = atBoundary
                                    dragChannel.trySend(p)
                                },
                            )
                        }
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                isInteracting = true
                                val yOnTrack = offset.y - verticalTouchPadPx
                                val p = ScrollIndicatorMath.pointerToProgress(
                                    pointerPx = yOnTrack,
                                    trackLengthPx = currentTrackPx,
                                    thumbLengthPx = currentThumbPx,
                                )
                                dragProgress = p
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope.launch {
                                    try {
                                        currentAdapter.animateToProgress(p)
                                    } finally {
                                        isInteracting = false
                                    }
                                }
                            }
                        }
                } else {
                    Modifier
                },
            ),
    ) {
        // 外层容器不裁切，使滑块辉光可以自然向外晕染
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = verticalTouchPad)
                .requiredSize(width = trackWidth, height = resolvedTrackLength),
        ) {
            // 轻薄半透明无边框槽轨
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(colors.text.copy(alpha = if (isInteracting) 0.16f else 0.10f)),
            )

            // 紧凑 32dp 发光主题色胶囊滑块: 在 graphicsLayer 阶段读进度，滚动逐帧不触发重组
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        val progress = if (isInteracting) dragProgress else currentAdapter.progress
                        translationY = ScrollIndicatorMath.progressToThumbOffsetPx(
                            progress = progress,
                            trackLengthPx = currentTrackPx,
                            thumbLengthPx = currentThumbPx,
                        )
                    }
                    .size(width = trackWidth, height = thumbLengthDp)
                    .pillGlow(
                        color = colors.accent,
                        cornerRadius = 100.dp,
                        blurRadius = if (isInteracting) 14.dp else 8.dp,
                        alpha = if (isInteracting) 0.65f else 0.45f,
                    )
                    .background(colors.accent, CircleShape),
            )
        }
    }
}
