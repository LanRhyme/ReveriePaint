// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun <T> GalleryCoverDialog(
    colors: HomePalette,
    name: String,
    items: List<T>,
    key: (T) -> String,
    label: (T) -> String,
    selected: (T) -> Boolean,
    preview: @Composable (T) -> FolderPreview,
    onSelectCover: (T) -> Unit,
    onResetCover: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hairlineBrush = remember(colors.isDarkTheme()) { artboardHairlineBrush(colors) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .revoDialogSurface(
                        containerColor = colors.panel,
                    )
                    .padding(22.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_image),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(Res.string.gallery_dialog_choose_cover_title),
                                color = colors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = name,
                                color = colors.subText,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    if (items.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(Res.string.gallery_empty_stack_desc),
                                color = colors.subText,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 90.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(items, key = key) { item ->
                                val image = preview(item)
                                val isCover = selected(item)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(RevoTheme.corners.md))
                                        .clickable {
                                            onSelectCover(item)
                                            onDismiss()
                                        }
                                        .padding(4.dp),
                                ) {
                                    val coverShape = RoundedCornerShape(RevoTheme.corners.md)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .clip(coverShape)
                                            .background(colors.panelHi)
                                            .then(
                                                if (isCover) {
                                                    Modifier.border(2.5.dp, colors.accent, coverShape)
                                                } else {
                                                    Modifier.border(0.75.dp, hairlineBrush, coverShape)
                                                },
                                            ),
                                    ) {
                                        if (image.image != null) {
                                            Image(
                                                bitmap = image.image,
                                                contentDescription = label(item),
                                                contentScale = image.thumbnailScale,
                                                modifier = Modifier.fillMaxSize(image.thumbnailFraction),
                                            )
                                        }
                                        if (isCover) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.accent)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = stringResource(Res.string.gallery_cover_badge),
                                                    color = colors.onAccent,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = label(item),
                                        color = if (isCover) colors.accent else colors.text,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (isCover) FontWeight.Bold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RevoTextButton(
                            onClick = {
                                onResetCover()
                                onDismiss()
                            },
                            contentColor = colors.subText,
                        ) {
                            Text(stringResource(Res.string.gallery_action_clear_cover), fontSize = 13.sp)
                        }
                        RevoTextButton(onClick = onDismiss, contentColor = colors.accent) {
                            Text(
                                stringResource(Res.string.common_cancel),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 工程详细信息面板 (长按画作/画集菜单呼出)
 */
