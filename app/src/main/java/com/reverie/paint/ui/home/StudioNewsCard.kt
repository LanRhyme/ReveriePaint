/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * StudioNewsCard.kt - 主页资讯/动态卡片: 支持多条置顶与定时资讯轮播、手势切换与封面缩略图
 */
package com.reverie.paint.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.StudioNewsTone
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.RevoCarousel
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.revoPageWeight
import top.reverienook.revo.ui.revoScrollToPage

private val NewsCoverHeight = 44.dp
private val NewsLineHeight = 17.sp

/** 仅在自动轮播跨过末页时临时接上首页，不改变平时的页数、手动滑动边界或读屏顺序。 */
internal class StudioNewsPages(private val size: Int) {
    var repeatingFirst by mutableStateOf(false)
        private set

    val pageCount: Int get() = if (repeatingFirst) size + 1 else size

    fun next(current: Int, motion: RevoMotion): Int {
        if (size <= 1 || current !in 0 until size) return 0
        val next = current + 1
        repeatingFirst = next == size && motion != RevoMotion.Off && size < Int.MAX_VALUE
        return if (next < pageCount) next else 0
    }

    fun itemIndex(page: Int): Int? = when {
        page in 0 until size -> page
        repeatingFirst && page == size -> 0
        else -> null
    }

    /** 被手势或圆点打断时保留用户最终选中的真实页面。 */
    fun finish(current: Int): Boolean {
        val reset = repeatingFirst && current == size
        repeatingFirst = false
        return reset
    }
}

private fun PagerState.newsWeight(index: Int, size: Int): Float {
    val weight = revoPageWeight(index)
    return if (index == 0 && pageCount > size) maxOf(weight, revoPageWeight(size)) else weight
}

@Composable
internal fun StudioNewsCard(
    colors: AppColors,
    hazeState: HazeState?,
    items: List<StudioNewsItem>,
    carouselIntervalMs: Long,
    coverBitmaps: Map<String, Bitmap>,
    isEditingLayout: Boolean,
    onRequestCover: (String) -> Unit,
    onClickItem: (StudioNewsItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val pages = remember(items.size) { StudioNewsPages(items.size) }
    val pagerState = rememberPagerState(pageCount = { pages.pageCount })
    val hasCovers = remember(items) { items.any { !it.coverUrl.isNullOrBlank() } }
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val scope = rememberCoroutineScope()
    val motion = RevoTheme.motion

    LaunchedEffect(pages, carouselIntervalMs, isDragged, isEditingLayout, motion) {
        if (items.size <= 1 || isDragged) return@LaunchedEffect
        val waitMs = carouselIntervalMs.coerceIn(2500L, 30000L)
        while (true) {
            if (pages.repeatingFirst) {
                // 轻扫或圆点可能接管自动翻页，等它落定再撤掉临时首页。
                snapshotFlow { pagerState.isScrollInProgress }.first { !it }
                if (pages.finish(pagerState.currentPage)) pagerState.requestScrollToPage(0)
            }
            if (isEditingLayout) return@LaunchedEffect
            delay(waitMs)
            if (pagerState.isScrollInProgress) continue
            // 圆点点击可能打断这次翻页，只取消本次滚动，保留下一轮定时器。
            coroutineScope {
                launch {
                    val next = pages.next(pagerState.currentPage, motion)
                    if (pages.repeatingFirst) {
                        // 页数变化后，旧布局的末页仍禁止前进，等新边界生效。
                        snapshotFlow { pagerState.canScrollForward }.first { it }
                        if (pagerState.currentPage != items.lastIndex || pagerState.isScrollInProgress) return@launch
                    }
                    pagerState.revoScrollToPage(next, motion)
                }
            }
        }
    }

    val currentIndex = pages.itemIndex(pagerState.currentPage) ?: 0

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = PaintCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = { onClickItem(items[currentIndex]) },
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            RevoCarousel(
                state = pagerState,
                userScrollEnabled = items.size > 1 && !isEditingLayout,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                val item = items[pages.itemIndex(page) ?: return@RevoCarousel]
                LaunchedEffect(item.coverUrl) {
                    val cover = item.coverUrl
                    if (!cover.isNullOrBlank()) onRequestCover(cover)
                }
                StudioNewsSlide(
                    colors = colors,
                    item = item,
                    coverBitmap = item.coverUrl?.let { coverBitmaps[it] },
                    multiple = items.size > 1,
                    hasCovers = hasCovers,
                )
            }

            if (items.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val inactive = colors.subText.copy(alpha = 0.28f)
                    items.indices.forEach { idx ->
                        // 保留可点击的圆点。尺寸和颜色直接读取翻页进度，不再启动另一段动画。
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .height(5.dp)
                                .layout { measurable, constraints ->
                                    val weight = pagerState.newsWeight(idx, items.size)
                                    val width = constraints.constrainWidth((5.dp + 11.dp * weight).roundToPx())
                                    val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                                    layout(child.width, child.height) { child.placeRelative(0, 0) }
                                }
                                .clip(CircleShape)
                                .drawBehind {
                                    drawRect(lerp(inactive, colors.accent, pagerState.newsWeight(idx, items.size)))
                                }
                                .selectable(selected = idx == currentIndex) {
                                    scope.launch {
                                        val page = if (idx == 0 && pages.repeatingFirst) items.size else idx
                                        pagerState.revoScrollToPage(page, motion)
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioNewsSlide(
    colors: AppColors,
    item: StudioNewsItem,
    coverBitmap: Bitmap?,
    multiple: Boolean,
    hasCovers: Boolean,
) {
    val (badgeTint, badgeBg, badgeIcon) = when (item.tone) {
        StudioNewsTone.WARNING -> Triple(colors.warning, colors.warning.copy(alpha = 0.16f), Icons.Rounded.Campaign)
        StudioNewsTone.ACCENT -> Triple(colors.accent, colors.accent.copy(alpha = 0.16f), Icons.Rounded.AutoAwesome)
        StudioNewsTone.DEFAULT -> Triple(colors.accent, colors.accent.copy(alpha = 0.14f), Icons.Rounded.Newspaper)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = null,
                        tint = badgeTint,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = item.tag.ifBlank { stringResource(R.string.home_news_badge_update) },
                        color = badgeTint,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.pinned) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = stringResource(R.string.home_news_pinned),
                        tint = badgeTint.copy(alpha = 0.8f),
                        modifier = Modifier.size(12.dp),
                    )
                }
                Text(
                    text = item.title,
                    color = colors.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.home_news_read_more),
                    color = badgeTint,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // 多页预留两行，给字体落在像素边界上的差异留出余量。封面到达时也不推挤下方卡片。
        val textHeight = if (multiple) with(LocalDensity.current) { NewsLineHeight.toDp() * 2 + 2.dp } else 0.dp
        val summaryHeight = if (hasCovers) maxOf(textHeight, NewsCoverHeight) else textHeight
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = summaryHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = item.summary.ifBlank { item.title },
                color = colors.subText,
                fontSize = 12.sp,
                lineHeight = NewsLineHeight,
                minLines = if (multiple) 2 else 1,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (coverBitmap != null) {
                Image(
                    bitmap = coverBitmap.asImageBitmap(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 72.dp, height = NewsCoverHeight)
                        .clip(PaintCornerShape(Theme.corners.sm))
                        .background(Color.Black.copy(alpha = 0.08f)),
                )
            }
        }
    }
}
