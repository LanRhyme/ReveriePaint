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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.StudioNewsTone
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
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
        shape = RoundedCornerShape(Theme.corners.panel),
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
                    colors = colors,
                    item = item,
                    coverBitmap = item.coverUrl?.let { coverBitmaps[it] },
                )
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

@Composable
private fun StudioNewsSlide(
    colors: AppColors,
    item: StudioNewsItem,
    coverBitmap: Bitmap?,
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = item.summary.ifBlank { item.title },
                color = colors.subText,
                fontSize = 12.sp,
                lineHeight = 17.sp,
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
                        .size(width = 72.dp, height = 44.dp)
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(Color.Black.copy(alpha = 0.08f)),
                )
            }
        }
    }
}
