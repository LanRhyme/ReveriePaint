/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationAddBlankKeyframeAt
import com.reverie.paint.core.animationCopyCurrentFrameTo
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationToggleFrameSelection
import com.reverie.paint.core.frameThumbKey
import com.reverie.paint.core.refreshFrameThumbs
import com.reverie.paint.core.setCurrentLayer
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme

private val FLIPBOOK_CARD_W = 84.dp
private val FLIPBOOK_CARD_H = 62.dp
private val FLIPBOOK_ADD_W = 54.dp

/**
 * 翻书视图 (Flipbook Mode):
 * 横向大卡片条带展示当前活动轨道的关键帧缩略图, 适合单手快速浏览与翻帧作画。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TimelineFlipbookBar(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val activeTrack = if (vm.anim.selectedTrack >= 0) vm.anim.selectedTrack else vm.currentLayerIndex
    val times = vm.anim.keyframeCache[activeTrack].orEmpty()
    val lastHold = vm.anim.lastFrameHold[activeTrack] ?: 1
    val currentTime = vm.anim.currentTime
    val thumbImages = vm.anim.frameThumbImages
    val emptyKeyframes = vm.anim.emptyKeyframes
    val showThumbs = vm.anim.showThumbnails
    val isMulti = vm.anim.isMultiSelectMode
    val selectedFrames = vm.anim.selectedFrames

    val listState = rememberLazyListState()
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var containerLeftInWindow by remember { mutableFloatStateOf(0f) }
    var containerTopInWindow by remember { mutableFloatStateOf(0f) }
    var frameMenu by remember { mutableStateOf<FrameMenuState?>(null) }

    val cardHeightPx = with(density) { FLIPBOOK_CARD_H.toPx() }
    val dashStroke = remember(density) {
        val dash = with(density) { 4.dp.toPx() }
        val gap = with(density) { 3.dp.toPx() }
        Stroke(
            width = with(density) { 1.3.dp.toPx() },
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, gap), 0f),
        )
    }
    val circleStroke = remember(density) {
        Stroke(width = with(density) { 1.4.dp.toPx() })
    }

    // 长动画只取可见卡片。滑动结束再刷新, 不在播放或拖动期间逐帧排入渲染队列。
    LaunchedEffect(listState, activeTrack, showThumbs) {
        if (!showThumbs || activeTrack < 0) return@LaunchedEffect
        snapshotFlow {
            if (vm.anim.isPlaying || listState.isScrollInProgress) return@snapshotFlow null
            val items = listState.layoutInfo.visibleItemsInfo
            if (items.isEmpty()) null else items.first().index..items.last().index
        }.collect { indices ->
            if (indices != null) {
                vm.anim.thumbRefresh.flipbookTrack = activeTrack
                vm.anim.thumbRefresh.flipbookIndices = indices
                vm.refreshFrameThumbs()
            }
        }
    }

    // 跟随当前播放帧自动滚动卡片到可见区
    val activeIdx = remember(times, currentTime, lastHold) {
        if (times.isEmpty()) -1
        else {
            var found = -1
            for (i in times.indices) {
                val t = times[i]
                val next = if (i + 1 < times.size) times[i + 1] else t + lastHold
                if (currentTime in t until next) {
                    found = i
                    break
                }
            }
            found
        }
    }
    LaunchedEffect(activeIdx) {
        if (activeIdx in times.indices) {
            val visible = listState.layoutInfo.visibleItemsInfo
            val isVisible = visible.any { it.index == activeIdx }
            if (!isVisible) {
                listState.animateScrollToItem(activeIdx)
            }
        }
    }

    val tailFrame = if (times.isEmpty()) 0 else (times.last() + lastHold).coerceAtLeast(0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                containerLeftInWindow = pos.x
                containerTopInWindow = pos.y
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(
                items = times,
                key = { _, t -> frameThumbKey(activeTrack, t) },
            ) { idx, t ->
                val next = if (idx + 1 < times.size) times[idx + 1] else t + lastHold
                val span = (next - t).coerceAtLeast(1)
                val key = frameThumbKey(activeTrack, t)
                val isBlank = key in emptyKeyframes
                val thumb = if (showThumbs && !isBlank) thumbImages[key] else null
                val isActive = currentTime in t until next
                val isMultiSelected = isMulti && t in selectedFrames
                val tag = vm.anim.keyframeTags[key] ?: 0

                var cardCenterX by remember { mutableFloatStateOf(0f) }
                var cardTopY by remember { mutableFloatStateOf(0f) }

                FlipbookFrameCard(
                    frameTime = t,
                    span = span,
                    thumb = thumb,
                    isBlank = isBlank,
                    isActive = isActive,
                    isMultiSelected = isMultiSelected,
                    tag = tag,
                    dashStroke = dashStroke,
                    circleStroke = circleStroke,
                    modifier = Modifier.onGloballyPositioned { coords ->
                        val pos = coords.positionInWindow()
                        cardCenterX = pos.x - containerLeftInWindow + coords.size.width / 2f
                        cardTopY = pos.y - containerTopInWindow
                    },
                    onTap = {
                        if (activeTrack >= 0) {
                            vm.setCurrentLayer(activeTrack)
                            vm.anim.selectedTrack = activeTrack
                        }
                        if (isMulti) {
                            vm.animationToggleFrameSelection(t)
                        }
                        vm.animationSeek(t)
                    },
                    onLongPress = {
                        if (!vm.anim.isPlaying && activeTrack >= 0) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            frameMenu = FrameMenuState(
                                layer = activeTrack,
                                time = t,
                                anchorX = cardCenterX,
                                anchorY = cardTopY,
                                onBlock = true,
                            )
                        }
                    },
                )
            }

            // 末尾快捷 "+" 卡片 (点击新增空白帧, 长按复制末帧到末尾)
            item(key = "flipbook_tail_add") {
                FlipbookTailAddCard(
                    dashStroke = dashStroke,
                    onTap = {
                        if (!vm.anim.isPlaying && activeTrack >= 0) {
                            vm.setCurrentLayer(activeTrack)
                            vm.anim.selectedTrack = activeTrack
                            vm.animationAddBlankKeyframeAt(activeTrack, tailFrame, exactSlot = true)
                            vm.animationSeek(tailFrame)
                        }
                    },
                    onLongPress = {
                        if (!vm.anim.isPlaying && activeTrack >= 0) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.setCurrentLayer(activeTrack)
                            vm.anim.selectedTrack = activeTrack
                            if (times.isNotEmpty()) {
                                vm.animationCopyCurrentFrameTo(
                                    tailFrame,
                                    activeTrack,
                                    share = false,
                                    fromTime = times.last(),
                                )
                            } else {
                                vm.animationAddBlankKeyframeAt(activeTrack, tailFrame, exactSlot = true)
                            }
                            vm.animationSeek(tailFrame)
                        }
                    },
                )
            }
        }

        FrameMenuPopup(
            menu = frameMenu,
            vm = vm,
            canvasWpx = containerWidthPx,
            trackAreaTopInWindow = containerTopInWindow,
            rowPx = cardHeightPx,
            haptics = haptics,
            onDismiss = { frameMenu = null },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlipbookFrameCard(
    frameTime: Int,
    span: Int,
    thumb: ImageBitmap?,
    isBlank: Boolean,
    isActive: Boolean,
    isMultiSelected: Boolean,
    tag: Int,
    dashStroke: Stroke,
    circleStroke: Stroke,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val cardShape = Theme.cornerShape(10.dp)
    val borderColor = when {
        isMultiSelected -> Morandi.accentHi
        isActive -> Morandi.accent
        else -> Morandi.border.copy(alpha = 0.55f)
    }
    val borderWidth = if (isActive || isMultiSelected) 2.2.dp else 1.dp
    // 与多轨时间轴帧块底色统一 (subText 0.30 / 当前 0.42 / 多选 accent 0.38)
    val bgColor = when {
        isMultiSelected -> Morandi.accent.copy(alpha = 0.38f)
        isActive -> Morandi.subText.copy(alpha = 0.42f)
        else -> Morandi.subText.copy(alpha = 0.30f)
    }
    val tagColor = when (tag) {
        1 -> Color(0xFFE55D42)
        2 -> Color(0xFF3F77B0)
        3 -> Color(0xFF4FA06B)
        else -> null
    }
    val hatchColor = Morandi.subText.copy(alpha = 0.22f)
    val dashColor = Morandi.subText.copy(alpha = 0.50f)

    Box(
        modifier = modifier
            .width(FLIPBOOK_CARD_W)
            .height(FLIPBOOK_CARD_H)
            .clip(cardShape)
            .background(bgColor)
            .border(width = borderWidth, color = borderColor, shape = cardShape)
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress,
            ),
    ) {
        if (thumb != null && !isBlank) {
            Image(
                bitmap = thumb,
                contentDescription = "#${frameTime + 1}",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            )
        } else {
            // 显式空白帧指示: 虚线内框 + 细斜纹 + 空心小圆
            Canvas(modifier = Modifier.fillMaxSize().padding(5.dp)) {
                val cr = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                drawRoundRect(
                    color = dashColor,
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = cr,
                    style = dashStroke,
                )
                val step = 10.dp.toPx()
                var sx = -size.height
                while (sx < size.width) {
                    val x1 = sx.coerceAtLeast(0f)
                    val y1 = (x1 - sx).coerceIn(0f, size.height)
                    val x2 = (sx + size.height).coerceAtMost(size.width)
                    val y2 = (x2 - sx).coerceIn(0f, size.height)
                    if (x2 > x1 && y2 > y1) {
                        drawLine(
                            color = hatchColor,
                            start = Offset(x1, y1),
                            end = Offset(x2, y2),
                            strokeWidth = 1f,
                        )
                    }
                    sx += step
                }
                drawCircle(
                    color = Morandi.subText.copy(alpha = 0.55f),
                    radius = 5.dp.toPx(),
                    center = Offset(size.width / 2f, size.height / 2f),
                    style = circleStroke,
                )
            }
        }

        // 左上角: 1-based 帧号徽标 (#1, #2...)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .clip(Theme.cornerShape(4.dp))
                .background(if (isActive) Morandi.accent else Morandi.panel.copy(alpha = 0.80f))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        ) {
            Text(
                text = "#${frameTime + 1}",
                color = if (isActive) Morandi.onAccent else Morandi.text,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        // 右上角: 关键帧色标圆点
        if (tagColor != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(tagColor),
            )
        }

        // 右下角: 曝光跨度徽标 (×2, ×3)
        if (span > 1) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(Theme.cornerShape(4.dp))
                    .background(Morandi.panel.copy(alpha = 0.82f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "×$span",
                    color = Morandi.accent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlipbookTailAddCard(
    dashStroke: Stroke,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val shape = Theme.cornerShape(10.dp)
    val dashColor = Morandi.subText.copy(alpha = 0.55f)
    val plusColor = Morandi.accent

    Box(
        modifier = Modifier
            .width(FLIPBOOK_ADD_W)
            .height(FLIPBOOK_CARD_H)
            .clip(shape)
            .background(Morandi.panelHi.copy(alpha = 0.45f))
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(3.dp)) {
            drawRoundRect(
                color = dashColor,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = dashStroke,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val sw = 2.dp.toPx()
                drawLine(plusColor, Offset(size.width * 0.5f, size.height * 0.16f), Offset(size.width * 0.5f, size.height * 0.84f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(plusColor, Offset(size.width * 0.16f, size.height * 0.5f), Offset(size.width * 0.84f, size.height * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.timeline_add_tail_frame),
                color = Morandi.subText,
                fontSize = 9.sp,
                maxLines = 1,
            )
        }
    }
}
