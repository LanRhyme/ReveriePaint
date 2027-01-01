/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.painting.layers.layerDisplayName
import com.reverie.paint.core.FRAME_THUMB_H
import com.reverie.paint.core.FRAME_THUMB_W
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationToggleFrameSelection
import com.reverie.paint.core.frameThumbKey
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.playbackStartFrame
import com.reverie.paint.core.refreshFrameThumbs
import com.reverie.paint.core.setCurrentLayer
import com.reverie.paint.model.AnimationLayerOps
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt

private val XSHEET_ROW_H = 28.dp
private val XSHEET_COL_W = 68.dp
private val XSHEET_FRAME_COL_W = 34.dp
private val XSHEET_HEADER_H = 30.dp

/**
 * X-sheet 摄影表视图 (纵向曝光表, 对标 OpenToonz / TVPaint):
 * 纵轴每行一帧 (1-based 帧号列), 横轴每列一条已开动画的图层轨道。
 * 关键帧格画实心标记 (有缩略图则显示画面), 其后的 hold 延续格用淡底 + 竖线表示,
 * 当前帧整行 accent 高亮并自动滚动到可见区。
 *
 * 点击任意格只定位播放头与活动轨道 (与多轨时间轴点格一致, 绝不暗中建帧)。
 * 引擎调用一律走既有 ViewModel 扩展 (animationSeek / setCurrentLayer), 不直连 JNI。
 */
@Composable
internal fun TimelineXSheet(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val rowPx = with(density) { XSHEET_ROW_H.toPx() }
    val colPx = with(density) { XSHEET_COL_W.toPx() }

    // 轨道来源与多轨时间轴一致 (树形排序 + 组折叠), 只列有 keyframeCache 条目的单层轨道
    val cache = vm.anim.keyframeCache
    val tracks = remember(vm.layers, vm.anim.timelineCollapsedGroups, cache) {
        AnimationLayerOps.buildTimelineTracks(
            allLayers = vm.layers,
            depthOf = { it.depth },
            isGroupOf = { it.isGroup },
            nameOf = { it.name },
            collapsedNames = vm.anim.timelineCollapsedGroups,
        ).filter { !it.isGroup && cache.containsKey(it.index) }
    }

    val currentTime = vm.anim.currentTime
    val playStart = vm.playbackStartFrame()
    val playEnd = vm.playbackEndFrame()
    // 行数覆盖内容长度 / 播放终点 / 当前帧, 与轨道区常驻层的跨度取法一致
    val rowCount = maxOf(vm.anim.length, playEnd + 1, currentTime + 1).coerceAtLeast(1)
    val selectedTrack = if (vm.anim.selectedTrack >= 0) vm.anim.selectedTrack else vm.currentLayerIndex
    val holds = vm.anim.lastFrameHold
    val emptyKeyframes = vm.anim.emptyKeyframes
    val thumbImages = vm.anim.frameThumbImages
    val showThumbs = vm.anim.showThumbnails

    val contentHDp = with(density) { (rowCount * rowPx).toDp() }
    val contentWDp = with(density) { (tracks.size * colPx).toDp() }

    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    var viewportHPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(vScroll, viewportHPx, rowPx, showThumbs) {
        if (!showThumbs || viewportHPx <= 0f || rowPx <= 0f) return@LaunchedEffect
        snapshotFlow {
            if (vm.anim.isPlaying || vScroll.isScrollInProgress) return@snapshotFlow null
            val top = vScroll.value
            (top / rowPx).toInt()..((top + viewportHPx) / rowPx).toInt()
        }.collect { rows ->
            if (rows != null) {
                vm.anim.thumbRefresh.sheetRows = rows
                vm.refreshFrameThumbs()
            }
        }
    }

    // 当前帧变化时自动滚到可见区 (播放中用瞬时滚动, 避免动画追不上帧率)
    LaunchedEffect(currentTime, rowPx, viewportHPx, rowCount, Motion.currentSpeed) {
        if (viewportHPx <= 0f || rowPx <= 0f) return@LaunchedEffect
        val top = currentTime * rowPx
        val viewTop = vScroll.value.toFloat()
        if (top >= viewTop && top + rowPx <= viewTop + viewportHPx) return@LaunchedEffect
        val target = (top - (viewportHPx - rowPx) / 2f).roundToInt().coerceIn(0, vScroll.maxValue)
        if (vm.anim.isPlaying || !Motion.enabled) vScroll.scrollTo(target)
        else vScroll.animateScrollTo(target, Motion.spatial(265))
    }

    val liveTracks = rememberUpdatedState(tracks)
    val liveRowPx = rememberUpdatedState(rowPx)
    val liveColPx = rememberUpdatedState(colPx)
    val liveRowCount = rememberUpdatedState(rowCount)

    val textMeasurer = rememberTextMeasurer()
    val numColor = Morandi.text
    val numDimColor = Morandi.subText.copy(alpha = 0.45f)
    val numCurrentColor = Morandi.onAccent
    val numStyle = remember(numColor) {
        TextStyle(color = numColor, fontSize = 9.5.sp, fontWeight = FontWeight.Medium)
    }
    val numDimStyle = remember(numDimColor) {
        TextStyle(color = numDimColor, fontSize = 9.sp, fontWeight = FontWeight.Normal)
    }
    val numCurrentStyle = remember(numCurrentColor) {
        TextStyle(color = numCurrentColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
    }
    val numTextHPx = remember(textMeasurer, numStyle) {
        textMeasurer.measure("0", numStyle).size.height.toFloat()
    }

    val cellInsetPx = with(density) { 2.dp.toPx() }
    val cellCornerPx = with(density) { 3.dp.toPx() }
    val thumbInsetPx = with(density) { 2.dp.toPx() }
    val markerRadiusPx = with(density) { 3.dp.toPx() }
    val holdLinePx = with(density) { 1.5.dp.toPx() }
    val numPadPx = with(density) { 4.dp.toPx() }
    val keyBorderStroke = remember(density) { Stroke(width = with(density) { 1.2.dp.toPx() }) }
    val currentStroke = remember(density) { Stroke(width = with(density) { 2.dp.toPx() }) }
    val blankCircleStroke = remember(density) { Stroke(width = with(density) { 1.3.dp.toPx() }) }
    val blankDashStroke = remember(density) {
        val dash = with(density) { 3.dp.toPx() }
        val gap = with(density) { 2.5.dp.toPx() }
        Stroke(
            width = with(density) { 1.2.dp.toPx() },
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, gap), 0f),
        )
    }
    val thumbAspect = FRAME_THUMB_W.toFloat() / FRAME_THUMB_H.toFloat()

    if (tracks.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.anim_xsheet_empty_tracks),
                color = Morandi.subText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // 顶部轨道名列: 跟随网格横向平移, 保证列头与列身始终对齐
        Row(modifier = Modifier.fillMaxWidth().height(XSHEET_HEADER_H)) {
            Box(
                modifier = Modifier
                    .width(XSHEET_FRAME_COL_W)
                    .fillMaxHeight()
                    .background(Morandi.panel.copy(alpha = 0.60f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.anim_xsheet_frame_column),
                    color = Morandi.subText,
                    fontSize = 9.sp,
                    maxLines = 1,
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                // 列头跟随网格横向滚动 (只平移图层, 不与网格共享 ScrollState)
                Row(
                    modifier = Modifier.graphicsLayer {
                        translationX = -hScroll.value.toFloat()
                    },
                ) {
                    tracks.forEach { track ->
                        XSheetTrackHeader(
                            name = layerDisplayName(track.name),
                            selected = track.index == selectedTrack,
                            dimmed = !track.visible,
                            onClick = {
                                vm.setCurrentLayer(track.index)
                                vm.anim.selectedTrack = track.index
                            },
                        )
                    }
                }
            }
        }

        // 主体: 帧号列与帧格网格同处一个纵向滚动容器, 行对齐天然一致
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { viewportHPx = it.height.toFloat() },
        ) {
            Row(modifier = Modifier.verticalScroll(vScroll)) {
                Canvas(
                    modifier = Modifier
                        .width(XSHEET_FRAME_COL_W)
                        .height(contentHDp)
                        .pointerInput(vm) {
                            detectTapGestures { pos ->
                                val rpx = liveRowPx.value
                                if (rpx <= 0f) return@detectTapGestures
                                val row = (pos.y / rpx).toInt()
                                if (row < 0 || row >= liveRowCount.value) return@detectTapGestures
                                vm.animationSeek(row)
                            }
                        },
                ) {
                    // 只画可见窗口内的行: 摄影表可能上千行, 整表进 DisplayList 会拖慢滚动
                    val firstRow = (vScroll.value / rowPx).toInt().coerceIn(0, rowCount - 1)
                    val lastRow = ((vScroll.value + viewportHPx) / rowPx).toInt().plus(1)
                        .coerceIn(firstRow, rowCount - 1)
                    val bandTop = firstRow * rowPx
                    val bandH = (lastRow - firstRow + 1) * rowPx
                    drawRect(
                        color = Morandi.panel.copy(alpha = 0.60f),
                        topLeft = Offset(0f, bandTop),
                        size = Size(size.width, bandH),
                    )
                    for (r in firstRow..lastRow) {
                        val y = r * rowPx
                        if (r == currentTime) {
                            drawRect(Morandi.accent, Offset(0f, y), Size(size.width, rowPx))
                        }
                        val style = when {
                            r == currentTime -> numCurrentStyle
                            r in playStart..playEnd -> numStyle
                            else -> numDimStyle
                        }
                        drawText(
                            textMeasurer = textMeasurer,
                            text = (r + 1).toString(),
                            topLeft = Offset(numPadPx, y + (rowPx - numTextHPx) / 2f),
                            style = style,
                        )
                        drawLine(
                            color = Morandi.hairline.copy(alpha = Morandi.hairline.alpha * 0.5f),
                            start = Offset(0f, y + rowPx),
                            end = Offset(size.width, y + rowPx),
                            strokeWidth = 1f,
                        )
                    }
                    drawLine(
                        color = Morandi.hairline,
                        start = Offset(size.width - 0.5f, bandTop),
                        end = Offset(size.width - 0.5f, bandTop + bandH),
                        strokeWidth = 1f,
                    )
                }

                Box(modifier = Modifier.weight(1f).horizontalScroll(hScroll)) {
                    Canvas(
                        modifier = Modifier
                            .width(contentWDp)
                            .height(contentHDp)
                            .pointerInput(vm) {
                                detectTapGestures { pos ->
                                    val rpx = liveRowPx.value
                                    val cpx = liveColPx.value
                                    if (rpx <= 0f || cpx <= 0f) return@detectTapGestures
                                    val row = (pos.y / rpx).toInt()
                                    val col = (pos.x / cpx).toInt()
                                    val list = liveTracks.value
                                    if (row < 0 || col !in list.indices) return@detectTapGestures
                                    val frame = row.coerceAtMost(liveRowCount.value - 1)
                                    val track = list[col]
                                    vm.setCurrentLayer(track.index)
                                    vm.anim.selectedTrack = track.index
                                    if (vm.anim.isMultiSelectMode) {
                                        // 与多轨时间轴一致: 多选时落在该帧所属关键帧上
                                        val times = vm.anim.keyframeCache[track.index].orEmpty()
                                        var hit = -1
                                        for (t in times) {
                                            if (t <= frame) hit = t else break
                                        }
                                        val target = if (hit >= 0) hit else frame
                                        vm.animationToggleFrameSelection(target)
                                        vm.animationSeek(target)
                                    } else {
                                        vm.animationSeek(frame)
                                    }
                                }
                            },
                    ) {
                        val firstRow = (vScroll.value / rowPx).toInt().coerceIn(0, rowCount - 1)
                        val lastRow = ((vScroll.value + viewportHPx) / rowPx).toInt().plus(1)
                            .coerceIn(firstRow, rowCount - 1)
                        val gridW = tracks.size * colPx
                        val bandTop = firstRow * rowPx
                        val bandH = (lastRow - firstRow + 1) * rowPx

                        // 列底纹 (奇偶列微差 + 选中列 accent 淡底)
                        for (c in tracks.indices) {
                            val isSelected = tracks[c].index == selectedTrack
                            drawRect(
                                color = if (isSelected) {
                                    Morandi.accent.copy(alpha = 0.10f)
                                } else {
                                    Morandi.subText.copy(alpha = if (c % 2 == 0) 0.16f else 0.10f)
                                },
                                topLeft = Offset(c * colPx, bandTop),
                                size = Size(colPx, bandH),
                            )
                        }
                        // 当前帧行淡底 (边框在最后画, 保证压在格子之上)
                        if (currentTime in firstRow..lastRow) {
                            drawRect(
                                color = Morandi.accent.copy(alpha = 0.10f),
                                topLeft = Offset(0f, currentTime * rowPx),
                                size = Size(gridW, rowPx),
                            )
                        }

                        // 每轨道: hold 延续段 (淡底 + 竖线) 与关键帧格 (实心标记 / 缩略图)
                        for (c in tracks.indices) {
                            val track = tracks[c]
                            val x = c * colPx
                            val times = cache[track.index].orEmpty()
                            if (times.isEmpty()) continue
                            val hold = (holds[track.index] ?: 1).coerceAtLeast(1)
                            for (i in times.indices) {
                                val t = times[i]
                                val next = if (i + 1 < times.size) times[i + 1] else t + hold
                                val holdFirst = maxOf(t + 1, firstRow)
                                val holdLast = minOf(next - 1, lastRow)
                                if (holdLast >= holdFirst) {
                                    val hy = holdFirst * rowPx
                                    val hh = (holdLast - holdFirst + 1) * rowPx
                                    drawRect(
                                        color = Morandi.subText.copy(alpha = 0.30f),
                                        topLeft = Offset(x + cellInsetPx, hy),
                                        size = Size(colPx - cellInsetPx * 2f, hh),
                                    )
                                    drawLine(
                                        color = Morandi.subText.copy(alpha = 0.45f),
                                        start = Offset(x + colPx / 2f, hy),
                                        end = Offset(x + colPx / 2f, hy + hh),
                                        strokeWidth = holdLinePx,
                                    )
                                }
                                if (t < firstRow || t > lastRow) continue
                                val cellX = x + cellInsetPx
                                val cellY = t * rowPx + cellInsetPx
                                val cellW = colPx - cellInsetPx * 2f
                                val cellH = rowPx - cellInsetPx * 2f
                                val cellSize = Size(cellW, cellH)
                                val corner = CornerRadius(cellCornerPx, cellCornerPx)
                                val key = frameThumbKey(track.index, t)
                                val isBlank = key in emptyKeyframes
                                val img = if (showThumbs && !isBlank) thumbImages[key] else null
                                when {
                                    img != null -> {
                                        drawRoundRect(
                                            color = Morandi.subText.copy(alpha = if (t == currentTime) 0.42f else 0.30f),
                                            topLeft = Offset(cellX, cellY),
                                            size = cellSize,
                                            cornerRadius = corner,
                                        )
                                        var tw = cellW - thumbInsetPx * 2f
                                        var th = tw / thumbAspect
                                        if (th > cellH - thumbInsetPx * 2f) {
                                            th = cellH - thumbInsetPx * 2f
                                            tw = th * thumbAspect
                                        }
                                        drawImage(
                                            image = img,
                                            dstOffset = IntOffset(
                                                (cellX + (cellW - tw) / 2f).roundToInt(),
                                                (cellY + (cellH - th) / 2f).roundToInt(),
                                            ),
                                            dstSize = IntSize(
                                                tw.roundToInt().coerceAtLeast(1),
                                                th.roundToInt().coerceAtLeast(1),
                                            ),
                                            filterQuality = FilterQuality.Medium,
                                        )
                                        drawRoundRect(
                                            color = Morandi.accent.copy(alpha = 0.75f),
                                            topLeft = Offset(cellX, cellY),
                                            size = cellSize,
                                            cornerRadius = corner,
                                            style = keyBorderStroke,
                                        )
                                    }

                                    isBlank -> {
                                        drawRoundRect(
                                            color = Morandi.panelHi.copy(alpha = if (t == currentTime) 0.62f else 0.38f),
                                            topLeft = Offset(cellX, cellY),
                                            size = cellSize,
                                            cornerRadius = corner,
                                            style = blankDashStroke,
                                        )
                                        drawCircle(
                                            color = Morandi.subText.copy(alpha = 0.55f),
                                            radius = markerRadiusPx,
                                            center = Offset(cellX + cellW / 2f, cellY + cellH / 2f),
                                            style = blankCircleStroke,
                                        )
                                    }

                                    else -> {
                                        drawRoundRect(
                                            color = Morandi.accent.copy(alpha = 0.22f),
                                            topLeft = Offset(cellX, cellY),
                                            size = cellSize,
                                            cornerRadius = corner,
                                        )
                                        drawCircle(
                                            color = Morandi.accent,
                                            radius = markerRadiusPx,
                                            center = Offset(cellX + cellW / 2f, cellY + cellH / 2f),
                                        )
                                        drawRoundRect(
                                            color = Morandi.accent.copy(alpha = 0.70f),
                                            topLeft = Offset(cellX, cellY),
                                            size = cellSize,
                                            cornerRadius = corner,
                                            style = keyBorderStroke,
                                        )
                                    }
                                }
                            }
                        }

                        // 行分隔线 (每 5 帧加重, 与刻度尺读数习惯一致)
                        for (r in firstRow..(lastRow + 1)) {
                            val y = r * rowPx
                            drawLine(
                                color = if (r % 5 == 0) Morandi.hairline else Morandi.hairline.copy(alpha = Morandi.hairline.alpha * 0.5f),
                                start = Offset(0f, y),
                                end = Offset(gridW, y),
                                strokeWidth = 1f,
                            )
                        }
                        // 列分隔线
                        for (c in 0..tracks.size) {
                            val x = c * colPx
                            drawLine(
                                color = Morandi.hairline,
                                start = Offset(x, bandTop),
                                end = Offset(x, bandTop + bandH),
                                strokeWidth = 1f,
                            )
                        }
                        // 当前帧行高亮边框
                        if (currentTime in firstRow..lastRow) {
                            val y = currentTime * rowPx
                            drawRect(
                                color = Morandi.accent,
                                topLeft = Offset(0f, y + 1f),
                                size = Size(gridW, (rowPx - 2f).coerceAtLeast(1f)),
                                style = currentStroke,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 轨道列头: 选中态 accent 高亮, 隐藏图层名字弱化 */
@Composable
private fun XSheetTrackHeader(
    name: String,
    selected: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) {
            Morandi.accent.copy(alpha = 0.26f)
        } else {
            Morandi.panelHi.copy(alpha = 0.45f)
        },
        animationSpec = Motion.colorSpec(),
        label = "xsheetTrackHeaderBg",
    )
    Box(
        modifier = Modifier
            .width(XSHEET_COL_W)
            .fillMaxHeight()
            .padding(horizontal = 2.dp, vertical = 3.dp)
            .clip(Theme.cornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = name,
            color = if (selected) Morandi.accent else Morandi.text.copy(alpha = if (dimmed) 0.45f else 1f),
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
