/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.Project
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoFlightScope

/**
 * 画廊卡片入场级联的一次性记录器。
 *
 * 旧实现把入场动画的进度 remember 在网格项的键上: LazyGrid 回收复用后每次滚回原位都会
 * 从 0 重播 (缩放 0.74 + 倾斜 + 淡入), 上下滑动时卡片反复闪烁。这里把"已入场"记在画集
 * 级别的集合里 (普通 HashSet, 不参与快照读, 不会在读取时触发重组), 只有真正首次出现的
 * 键才播放入场。
 */
internal class GalleryEntranceTracker {
    private val entered = HashSet<String>(64)

    fun hasEntered(key: String): Boolean = entered.contains(key)

    /** 标记为已入场; 返回 true 表示这是第一次出现 (调用方应当播放入场动画) */
    fun markEntered(key: String): Boolean = entered.add(key)
}

/**
 * 画廊卡片入场进度 (0f -> 1f)。
 *
 * 只有首屏的前 [ENTRANCE_CASCADE_LIMIT] 张卡片参与错峰级联, 其余卡片直接就位 —— 快速滑动
 * 时不会出现"滚到哪里哪里补间"的拖影。动效曲线走 [Motion], 用户把界面动效设为"关闭"时
 * 直接瞬时到位。
 */
@Composable
internal fun rememberGalleryEntrance(
    tracker: GalleryEntranceTracker,
    key: String,
    index: Int,
    skipAnimation: Boolean = false,
): Animatable<Float, AnimationVector1D> {
    val speed = Motion.currentSpeed
    val instant = skipAnimation || speed == UiAnimationSpeed.OFF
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
            UiAnimationSpeed.FAST -> (index * ENTRANCE_STAGGER_FAST_MS).coerceAtMost(ENTRANCE_MAX_STAGGER_FAST_MS)
            UiAnimationSpeed.NORMAL -> (index * ENTRANCE_STAGGER_MS).coerceAtMost(ENTRANCE_MAX_STAGGER_MS)
            UiAnimationSpeed.OFF -> 0
        }
        if (delayMs > 0) delay(delayMs.toLong())
        progress.animateTo(1f, Motion.spatial(275))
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

/** 顶栏位于玻璃采样层外，和内容共享方向、位移与速度。 */
internal fun homeTabTravel(from: Int, to: Int, direction: LayoutDirection, distancePx: Int): Int {
    if (from == to || distancePx <= 0) return 0
    return if ((to > from) == (direction == LayoutDirection.Ltr)) distancePx else -distancePx
}

internal fun homeTabEnter(distancePx: Int): EnterTransition {
    if (!Motion.enabled) return EnterTransition.None
    return slideInHorizontally(Motion.spatial(285)) { distancePx } + fadeIn(Motion.effects(160))
}

internal fun homeTabExit(distancePx: Int): ExitTransition {
    if (!Motion.enabled) return ExitTransition.None
    return slideOutHorizontally(Motion.spatial(235)) { -distancePx } + fadeOut(Motion.effects(130))
}

/** 两页重叠期间，旧网格继续展示它离场前的内容和滚动位置。 */
internal class GalleryPage(
    val folderPath: String?,
    val projects: List<Project>,
    val grid: LazyGridState,
    val coverPath: String?,
) {
    val covers = mutableStateMapOf<String, String>()
}

/** 仅画集最上面的一张与对应作品共享图层，普通作品滚动时不需要额外的图层。 */
internal fun Project.galleryCoverKey(coverPath: String?): String? {
    val artwork = if (isFolder) items.firstOrNull() else takeIf { filePath == coverPath }
    if (artwork == null || artwork.previewPath.isBlank()) return null
    return artwork.filePath.takeIf { it.isNotBlank() }
}

@Composable
internal fun Modifier.galleryCover(
    flights: RevoFlightScope,
    page: GalleryPage,
    target: GalleryPage,
    item: Project,
): Modifier {
    if (!Motion.enabled) return this
    val key = item.galleryCoverKey(page.coverPath) ?: return this
    if (page.folderPath != target.folderPath) {
        // 过滤、滚动或空画集可能让目标缺席。只在新网格已接手时隐藏旧封面。
        return drawWithContent {
            val destination = target.covers[key]
            if (destination == null || target.grid.layoutInfo.visibleItemsInfo.none { it.key == destination }) {
                drawContent()
            }
        }
    }
    DisposableEffect(page, key, item.filePath) {
        page.covers[key] = item.filePath
        onDispose { page.covers.remove(key) }
    }
    return with(flights) {
        this@galleryCover.flightItem(key, slot = page.folderPath.orEmpty(), durationMillis = 335, arcHeight = 10.dp)
    }
}

@Composable
internal fun GalleryPages(
    current: GalleryPage,
    origin: TransformOrigin,
    content: @Composable RevoFlightScope.(GalleryPage, Boolean) -> Unit,
) {
    RevoFlightHost(Modifier.fillMaxSize()) {
        val flights = this
        AnimatedContent(
            targetState = current,
            contentKey = { it.folderPath },
            transitionSpec = { galleryFolderTransition(origin) },
            modifier = Modifier.fillMaxSize(),
            label = "FolderTransition",
        ) { page ->
            if (Motion.enabled || page.folderPath == current.folderPath) {
                flights.content(page, transition.currentState != transition.targetState)
            }
        }
    }
}

internal fun opensGalleryFolder(from: String?, to: String?): Boolean =
    to != null && to != from && from?.startsWith("$to/") != true

/** 从实际点击的画集展开，返回时沿同一锚点收回。 */
private fun AnimatedContentTransitionScope<GalleryPage>.galleryFolderTransition(
    origin: TransformOrigin,
): ContentTransform {
    if (!Motion.enabled) return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    val opening = opensGalleryFolder(initialState.folderPath, targetState.folderPath)
    val enter = fadeIn(Motion.effects(170)) + if (opening) {
        scaleIn(Motion.spatial(315), initialScale = 0.82f, transformOrigin = origin)
    } else {
        scaleIn(Motion.spatial(270), initialScale = 1.04f)
    }
    val exit = fadeOut(Motion.effects(140)) + if (opening) {
        scaleOut(Motion.spatial(225), targetScale = 1.04f)
    } else {
        scaleOut(Motion.spatial(265), targetScale = 0.82f, transformOrigin = origin)
    }
    return (enter togetherWith exit).using(null)
}

/**
 * 标题随已加载的网格切换。退场时继续显示原路径与计数，同一页内数量变化只滚动数字。
 */
internal data class GalleryTitle(val folderPath: String?, val selecting: Boolean, val count: Int) {
    val key = folderPath to selecting
    val depth = if (selecting || folderPath == null) 0 else 1 + folderPath.count { it == '/' }
}

/** 搜索和选择状态从触发按钮这一侧打开，保持顶栏外沿稳定。 */
internal fun AnimatedContentTransitionScope<Boolean>.galleryHeaderTransition(pivotX: Float): ContentTransform {
    if (!Motion.enabled) return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    val pivot = TransformOrigin(pivotX, 0.5f)
    return (Motion.popupEnterTransition(pivot) togetherWith Motion.popupExitTransition(pivot))
        .using(SizeTransform(clip = false) { _, _ -> Motion.spatial(245) })
}

internal fun AnimatedContentTransitionScope<Int>.galleryCountTransition(): ContentTransform {
    if (!Motion.enabled) return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    val sign = if (targetState > initialState) -1 else 1
    val enter = slideInVertically(Motion.spatial(230)) { sign * it / 3 } + fadeIn(Motion.effects(125))
    val exit = slideOutVertically(Motion.spatial(195)) { -sign * it / 3 } + fadeOut(Motion.effects(95))
    return (enter togetherWith exit).using(SizeTransform { _, _ -> Motion.spatial(235) })
}
