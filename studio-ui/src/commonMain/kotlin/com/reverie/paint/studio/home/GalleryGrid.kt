// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.*

val GALLERY_TOP = 72.dp
val GALLERY_BOTTOM = 110.dp

/** Match the Android header's 16 physical pixel threshold, including on high density screens. */
@Composable
fun rememberGalleryScrolled(grid: LazyGridState): State<Boolean> = remember(grid) {
    derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 16 }
}

class GalleryLayout(val cardSize: String, containerWidth: Dp) {
    val isTabletWidth = containerWidth >= 600.dp
    val horizontalPadding = when (cardSize) {
        "COMPACT" -> if (isTabletWidth) 16.dp else 12.dp
        "LARGE" -> if (isTabletWidth) 22.dp else 16.dp
        else -> if (isTabletWidth) 18.dp else 16.dp
    }
    val horizontalSpacing = when (cardSize) {
        "COMPACT" -> if (isTabletWidth) 16.dp else 10.dp
        "LARGE" -> if (isTabletWidth) 22.dp else 16.dp
        else -> if (isTabletWidth) 18.dp else 14.dp
    }
    val verticalSpacing = when (cardSize) {
        "COMPACT" -> if (isTabletWidth) 18.dp else 14.dp
        "LARGE" -> if (isTabletWidth) 24.dp else 22.dp
        else -> if (isTabletWidth) 20.dp else 18.dp
    }
    private val gridWidth = (containerWidth - horizontalPadding * 2).coerceAtLeast(1.dp)
    private val phoneColumns = if (isTabletWidth) {
        0
    } else {
        val desired = when (cardSize) {
            "COMPACT" -> 3
            "LARGE" -> 1
            else -> 2
        }
        val maxColumns = ((gridWidth + horizontalSpacing) / (88.dp + horizontalSpacing)).toInt().coerceAtLeast(1)
        desired.coerceAtMost(maxColumns)
    }
    val denseCard = !isTabletWidth && phoneColumns >= 3
}

@Composable
fun GalleryGrid(
    layout: GalleryLayout,
    state: LazyGridState,
    top: Dp = GALLERY_TOP,
    bottom: Dp = GALLERY_BOTTOM,
    content: LazyGridScope.() -> Unit,
) {
    LazyVerticalGrid(
        columns = GalleryGridCells(layout.cardSize, layout.isTabletWidth),
        state = state,
        modifier = Modifier.fillMaxSize().padding(horizontal = layout.horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(layout.horizontalSpacing),
        verticalArrangement = Arrangement.spacedBy(layout.verticalSpacing),
        contentPadding = PaddingValues(top = top, bottom = bottom),
        content = content,
    )
}

/**
 * 画廊网格列分配:
 * - 平板/宽窗口 (`isTabletWidth == true`): 与 [GridCells.Adaptive] 同源, 在测量阶段按真实容器宽度与预设最小单元宽自适应列数,
 *   不依赖外层配置重组, 旋转/分屏时卡片大小立即随宽度重算
 * - 手机窄屏 (`isTabletWidth == false`): 按三档直接定列数 (紧凑 3 / 标准 2 / 大 1), 极窄分屏按 88dp 最小可读宽回退
 */
private data class GalleryGridCells(
    val cardSize: String,
    val isTabletWidth: Boolean,
) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(
        availableSize: Int,
        spacing: Int,
    ): List<Int> {
        val count = if (isTabletWidth) {
            val minCellPx = when (cardSize) {
                "COMPACT" -> 156.dp
                "LARGE" -> 224.dp
                else -> 182.dp
            }.roundToPx().coerceAtLeast(1)
            ((availableSize + spacing) / (minCellPx + spacing)).coerceAtLeast(1)
        } else {
            val desired = when (cardSize) {
                "COMPACT" -> 3
                "LARGE" -> 1
                else -> 2
            }
            val minReadablePx = 88.dp.roundToPx().coerceAtLeast(1)
            val maxColumns = ((availableSize + spacing) / (minReadablePx + spacing)).coerceAtLeast(1)
            desired.coerceAtMost(maxColumns)
        }
        val totalSpacing = spacing * (count - 1)
        val availableWithoutSpacing = (availableSize - totalSpacing).coerceAtLeast(0)
        val slotSize = availableWithoutSpacing / count
        val remainder = availableWithoutSpacing % count
        return List(count) { index ->
            slotSize + if (index < remainder) 1 else 0
        }
    }
}

/**
 * 画廊卡片入场级联的一次性记录器。
 *
 * 旧实现把入场动画的进度 remember 在网格项的键上: LazyGrid 回收复用后每次滚回原位都会
 * 从 0 重播 (缩放 0.74 + 倾斜 + 淡入), 上下滑动时卡片反复闪烁。这里把"已入场"记在画集
 * 级别的集合里 (普通 HashSet, 不参与快照读, 不会在读取时触发重组), 只有真正首次出现的
 * 键才播放入场。
 */
class GalleryEntranceTracker {
    private val entered = HashSet<String>(64)
    fun hasEntered(key: String): Boolean = entered.contains(key)
    /** 标记为已入场; 返回 true 表示这是第一次出现 (调用方应当播放入场动画) */
    fun markEntered(key: String): Boolean = entered.add(key)
}

/**
 * 画廊卡片入场进度 (0f -> 1f)。
 *
 * 只有首屏的前 [ENTRANCE_CASCADE_LIMIT] 张卡片参与错峰级联, 其余卡片直接就位 —— 快速滑动
 * 时不会出现"滚到哪里哪里补间"的拖影。动效曲线走 [RevoMotion], 用户把界面动效设为"关闭"时
 * 直接瞬时到位。
 */
@Composable
fun rememberGalleryEntrance(
    tracker: GalleryEntranceTracker,
    key: String,
    index: Int,
    skipAnimation: Boolean = false,
): Animatable<Float, AnimationVector1D> {
    val speed = RevoTheme.motion
    val instant = skipAnimation || speed == RevoMotion.Off
    val cascade = !instant && index < ENTRANCE_CASCADE_LIMIT
    val progress = remember(key) {
        Animatable(if (cascade && !tracker.hasEntered(key)) 0f else 1f)
    }
    LaunchedEffect(key, instant) {
        if (instant) {
            tracker.markEntered(key)
            if (progress.value < 1f) progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (!cascade || !tracker.markEntered(key)) return@LaunchedEffect
        val delayMs = when (speed) {
            RevoMotion.Fast -> (index * ENTRANCE_STAGGER_FAST_MS).coerceAtMost(ENTRANCE_MAX_STAGGER_FAST_MS)
            RevoMotion.Smooth -> (index * ENTRANCE_STAGGER_MS).coerceAtMost(ENTRANCE_MAX_STAGGER_MS)
            RevoMotion.Off -> 0
        }
        if (delayMs > 0) progress.animateTo(progress.value, snap(delayMillis = delayMs))
        progress.animateTo(1f, speed.spatial(275))
    }
    return progress
}

/** 首屏参与入场级联的最大索引 */
private const val ENTRANCE_CASCADE_LIMIT = 14
/** 相邻卡片入场的时间差 (毫秒) */
private const val ENTRANCE_STAGGER_MS = 20
/** 整批入场的最大错峰时长 (毫秒) */
private const val ENTRANCE_MAX_STAGGER_MS = 145
/** 极速模式下相邻卡片入场时间差 (毫秒) */
private const val ENTRANCE_STAGGER_FAST_MS = 10
/** 极速模式下最大错峰时长 (毫秒) */
private const val ENTRANCE_MAX_STAGGER_FAST_MS = 70
