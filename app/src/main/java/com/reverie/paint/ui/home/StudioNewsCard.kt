/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * StudioNewsCard.kt - 主页资讯/动态卡片: 支持多条置顶与定时资讯轮播、手势切换与封面缩略图
 */
package com.reverie.paint.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.studio.home.StudioNewsSlide
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.StudioNewsTone
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val pagerState = rememberPagerState(pageCount = { items.size })
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val scope = rememberCoroutineScope()
    val animSpeed = Motion.currentSpeed

    LaunchedEffect(items.size, carouselIntervalMs, isDragged, isEditingLayout) {
        if (items.size <= 1 || isDragged || isEditingLayout) return@LaunchedEffect
        val waitMs = carouselIntervalMs.coerceIn(2500L, 30000L)
        while (true) {
            delay(waitMs)
            val next = (pagerState.currentPage + 1) % items.size
            if (animSpeed == UiAnimationSpeed.OFF) {
                pagerState.scrollToPage(next)
            } else {
                pagerState.animateScrollToPage(next)
            }
        }
    }

    val currentItem = items.getOrElse(pagerState.currentPage) { items.first() }

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = PaintCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = { onClickItem(currentItem) },
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = items.size > 1 && !isEditingLayout,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                val item = items[page]
                LaunchedEffect(item.coverUrl) {
                    val cover = item.coverUrl
                    if (!cover.isNullOrBlank()) onRequestCover(cover)
                }
                StudioNewsSlide(
                    colors = colors.homePalette(),
                    title = item.title,
                    summary = item.summary,
                    tag = item.tag.ifBlank { stringResource(R.string.home_news_badge_update) },
                    action = stringResource(R.string.home_news_read_more),
                    pinned = item.pinned,
                    badgeIcon = when (item.tone) {
                        StudioNewsTone.WARNING -> Icons.Rounded.Campaign
                        StudioNewsTone.ACCENT -> Icons.Rounded.AutoAwesome
                        StudioNewsTone.DEFAULT -> Icons.Rounded.Newspaper
                    },
                    badgeTint = if (item.tone == StudioNewsTone.WARNING) colors.warning else colors.accent,
                    badgeAlpha = if (item.tone == StudioNewsTone.DEFAULT) .14f else .16f,
                ) {
                    item.coverUrl?.let { coverBitmaps[it] }?.let { coverBitmap ->
                        Image(
                            bitmap = coverBitmap.asImageBitmap(),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 72.dp, height = 44.dp)
                                .clip(PaintCornerShape(Theme.corners.sm))
                                .background(Color.Black.copy(alpha = 0.08f)),
                        )
                    }
                }
            }

            if (items.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { idx, _ ->
                        val selected = idx == pagerState.currentPage
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .height(5.dp)
                                .width(if (selected) 16.dp else 5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) colors.accent else colors.subText.copy(alpha = 0.28f),
                                )
                                .clickable {
                                    scope.launch {
                                        if (animSpeed == UiAnimationSpeed.OFF) {
                                            pagerState.scrollToPage(idx)
                                        } else {
                                            pagerState.animateScrollToPage(idx)
                                        }
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}
