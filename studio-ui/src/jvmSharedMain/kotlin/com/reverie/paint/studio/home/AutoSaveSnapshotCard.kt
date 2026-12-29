// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

@Composable
fun AutoSaveSnapshotCard(
    displayName: String,
    timestamp: Long,
    fileSize: Long,
    strokeCount: Int?,
    layerCount: Int?,
    thumbnail: ImageBitmap?,
    isEmergency: Boolean,
    colors: HomePalette,
    cardShape: Shape,
    thumbShape: Shape,
    badgeShape: Shape,
    onRestore: () -> Unit,
    onDelete: (() -> Unit)?,
    actionLabel: String = stringResource(Res.string.auto_save_restore_action),
) {
    val locale = Locale.getDefault()
    val formattedTime = remember(timestamp, locale) { galleryDate(timestamp) }
    val sizeText = remember(fileSize, locale) { String.format(locale, "%.1f MB", fileSize / (1024.0 * 1024.0)) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.panelHi)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 缩略图
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(thumbShape)
                .background(colors.panel),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Image,
                    contentDescription = null,
                    tint = colors.subText,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        Spacer(Modifier.width(14.dp))

        // 信息区
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = displayName,
                    color = colors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isEmergency) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(colors.accent.copy(alpha = 0.2f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.auto_save_badge_emergency),
                            color = colors.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = formattedTime,
                color = colors.subText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (strokeCount != null && layerCount != null) {
                    stringResource(Res.string.auto_save_snapshot_meta, strokeCount, layerCount, sizeText)
                } else sizeText,
                color = colors.subText.copy(alpha = 0.8f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.width(10.dp))

        // 操作按钮
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(thumbShape)
                    .background(colors.accent.copy(alpha = 0.15f))
                    .clickable { onRestore() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    color = colors.accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (onDelete != null) {
                Spacer(Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(colors.panel)
                        .clickable { onDelete() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(Res.string.auto_save_delete_action),
                        tint = colors.subText,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}
