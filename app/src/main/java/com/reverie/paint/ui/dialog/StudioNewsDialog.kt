/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * StudioNewsDialog.kt - 主页工作室资讯详情弹窗: 支持多条动态切换、Markdown 正文、R2 封面图、手动刷新与快捷动作跳转
 */
package com.reverie.paint.ui.dialog

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.model.StudioNewsAction
import com.reverie.paint.model.StudioNewsActionType
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.StudioNewsTone
import com.reverie.paint.ui.components.MarkdownView
import com.reverie.paint.ui.components.ReChip
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.PaintRevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme

@Composable
internal fun StudioNewsDialog(
    items: List<StudioNewsItem>,
    initialItemId: String?,
    coverBitmaps: Map<String, Bitmap>,
    syncedTimeText: String?,
    isRefreshing: Boolean,
    refreshFailed: Boolean,
    onRefresh: () -> Unit,
    onRequestCover: (String) -> Unit,
    onOpenChangelog: () -> Unit,
    onTriggerAction: (StudioNewsAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val safeItems = remember(items) { items }
    var selectedId by remember(initialItemId, safeItems) {
        mutableStateOf(
            safeItems.firstOrNull { it.id == initialItemId }?.id
                ?: safeItems.firstOrNull()?.id,
        )
    }
    val activeItem = safeItems.firstOrNull { it.id == selectedId } ?: safeItems.firstOrNull()

    LaunchedEffect(activeItem?.coverUrl) {
        val cover = activeItem?.coverUrl
        if (!cover.isNullOrBlank()) onRequestCover(cover)
    }

    val refreshDesc = stringResource(R.string.home_news_refresh)
    val closeDesc = stringResource(R.string.common_cancel)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 660.dp)
                .fillMaxWidth()
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 标题栏 + 更新日志/刷新/关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Newspaper,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.home_news_dialog_title),
                                color = colors.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            val subtitle = when {
                                syncedTimeText != null -> stringResource(R.string.home_news_dialog_synced_at, syncedTimeText)
                                else -> stringResource(R.string.home_news_dialog_local_subtitle, BuildConfig.VERSION_NAME)
                            }
                            Text(
                                text = subtitle,
                                color = colors.subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ReChip(
                            text = stringResource(R.string.home_news_changelog_btn),
                            onTap = onOpenChangelog,
                        )
                        ReIconButton(
                            desc = refreshDesc,
                            onTap = { if (!isRefreshing) onRefresh() },
                            enabled = !isRefreshing,
                            size = 34.dp,
                        ) { tint, iconSize ->
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = refreshDesc,
                                    tint = tint,
                                    modifier = Modifier.size(iconSize),
                                )
                            }
                        }
                        ReIconButton(
                            desc = closeDesc,
                            onTap = onDismiss,
                            size = 34.dp,
                        ) { tint, iconSize ->
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = closeDesc,
                                tint = tint,
                                modifier = Modifier.size(iconSize),
                            )
                        }
                    }
                }

                if (refreshFailed) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.home_news_refresh_failed),
                        color = colors.warning,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Theme.corners.sm))
                            .background(colors.warning.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }

                if (safeItems.size > 1) {
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 4.dp),
                    ) {
                        items(safeItems, key = { it.id }) { entry ->
                            ReChip(
                                text = entry.title,
                                selected = entry.id == activeItem?.id,
                                onTap = { selectedId = entry.id },
                            )
                        }
                    }
                }

                if (activeItem != null) {
                    Spacer(Modifier.height(12.dp))
                    val detailScroll = rememberScrollState()
                    val (toneTint, toneBg, toneIcon) = when (activeItem.tone) {
                        StudioNewsTone.WARNING -> Triple(
                            colors.warning,
                            colors.warning.copy(alpha = 0.15f),
                            Icons.Rounded.Campaign,
                        )
                        StudioNewsTone.ACCENT -> Triple(
                            colors.accent,
                            colors.accent.copy(alpha = 0.15f),
                            Icons.Rounded.AutoAwesome,
                        )
                        StudioNewsTone.DEFAULT -> Triple(
                            colors.accent,
                            colors.accent.copy(alpha = 0.13f),
                            Icons.Rounded.Newspaper,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .heightIn(min = 120.dp, max = 440.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Theme.corners.md))
                            .background(colors.panelHi.copy(alpha = 0.55f)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(detailScroll)
                                .padding(14.dp),
                        ) {
                            val coverBmp = activeItem.coverUrl?.let { coverBitmaps[it] }
                            if (coverBmp != null) {
                                Image(
                                    bitmap = coverBmp.asImageBitmap(),
                                    contentDescription = activeItem.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 180.dp)
                                        .clip(RoundedCornerShape(Theme.corners.sm)),
                                )
                                Spacer(Modifier.height(12.dp))
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(toneBg)
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = toneIcon,
                                        contentDescription = null,
                                        tint = toneTint,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        text = activeItem.tag.ifBlank { stringResource(R.string.home_news_badge_update) },
                                        color = toneTint,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (activeItem.pinned) {
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(colors.accent.copy(alpha = 0.12f))
                                            .padding(horizontal = 7.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(11.dp),
                                        )
                                        Text(
                                            text = stringResource(R.string.home_news_pinned),
                                            color = colors.accent,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                val dateStr = activeItem.publishedAt.take(10)
                                if (dateStr.length == 10) {
                                    Text(
                                        text = dateStr,
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                    )
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            Text(
                                text = activeItem.title,
                                color = colors.text,
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.Bold,
                            )

                            Spacer(Modifier.height(10.dp))

                            val markdownBody = activeItem.bodyMarkdown.ifBlank { activeItem.summary }
                            if (markdownBody.isNotBlank()) {
                                MarkdownView(
                                    markdown = markdownBody,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        PaintRevoTheme {
                            RevoTopRightScrollIndicator(
                                scrollState = detailScroll,
                                topPadding = 6.dp,
                                endPadding = 6.dp,
                            )
                        }
                    }

                    val action = activeItem.action
                    if (action.type != StudioNewsActionType.NONE) {
                        Spacer(Modifier.height(14.dp))
                        val defaultActionLabel = when (action.type) {
                            StudioNewsActionType.URL -> stringResource(R.string.home_news_action_open_url)
                            StudioNewsActionType.PLUGIN_MARKET -> stringResource(R.string.home_news_action_plugin_market)
                            StudioNewsActionType.CHANGELOG -> stringResource(R.string.home_news_action_changelog)
                            StudioNewsActionType.CHECK_UPDATE -> stringResource(R.string.home_news_action_check_update)
                            StudioNewsActionType.NONE -> ""
                        }
                        val actionLabel = action.label.ifBlank { defaultActionLabel }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReTextButton(
                                text = actionLabel,
                                primary = true,
                                onClick = { onTriggerAction(action) },
                            )
                        }
                    }
                }
            }
        }
    }
}
