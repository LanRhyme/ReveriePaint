// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.studio.paintingPlural
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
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

internal expect fun galleryDate(timestamp: Long, compact: Boolean = false): String
internal expect fun galleryFileSize(bytes: Long): String

@Composable
fun GalleryDetailsDialog(
    colors: HomePalette,
    project: HomeArtwork,
    preview: FolderPreview,
    onDismiss: () -> Unit,
    onCopyPath: (String) -> Unit,
    folderCount: Int? = null,
    colorMode: String? = null,
    hasReplay: Boolean = false,
    type: String? = null,
    onReplay: (() -> Unit)? = null,
) {
    val isFolder = folderCount != null
    val count = folderCount ?: 0
    val displayPath = if (isFolder) project.folder else project.key
    val thumb = preview.image
    val typeLabel = type ?: stringResource(
        when {
            isFolder -> Res.string.gallery_details_type_stack
            project.animation != null -> Res.string.gallery_details_type_animation
            else -> Res.string.gallery_details_type_artwork
        },
    )
    val hairlineBrush = remember(colors) { artboardHairlineBrush(colors) }
    val rowDividerColor = (if (colors.isDarkTheme()) Color.White else Color.Black).copy(alpha = 0.06f)
    val formattedSize = remember(project.fileSize) { galleryFileSize(project.fileSize) }
    val formattedDuration = remember(project.seconds) { formatDuration(project.seconds) }
    val createdFormatted = remember(project.created) { galleryDate(project.created) }
    val dateFormatted = remember(project.modified) { galleryDate(project.modified) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 440.dp)
                .heightIn(max = 600.dp)
                .fillMaxWidth()
                .revoDialogSurface(
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                // Header: Thumbnail + Title + Type Badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val thumbShape = RevoSmoothCornerShape(RevoTheme.corners.md)
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .shadow(6.dp, thumbShape, clip = false)
                            .clip(thumbShape)
                            .background(colors.panelHi)
                            .border(0.75.dp, hairlineBrush, thumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumb != null) {
                            Image(
                                bitmap = thumb,
                                contentDescription = project.name,
                                contentScale = preview.thumbnailScale,
                                modifier = Modifier.fillMaxSize(preview.thumbnailFraction),
                            )
                        } else {
                            Icon(
                                painter = painterResource(
                                    if (isFolder) Res.drawable.ic_folders else Res.drawable.ic_image,
                                ),
                                contentDescription = null,
                                tint = colors.subText.copy(alpha = 0.7f),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }

                    Spacer(Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = project.name,
                            color = colors.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.panelHi)
                                    .border(0.5.dp, hairlineBrush, CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = typeLabel,
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (hasReplay) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.accent.copy(alpha = 0.14f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = stringResource(Res.string.gallery_action_replay),
                                        color = colors.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                // Quick Metrics Strip for artworks
                if (!isFolder && project.width > 0 && project.height > 0) {
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QuickMetricTile(
                            label = stringResource(Res.string.gallery_details_dimensions),
                            value = "${project.width}×${project.height}",
                            colors = colors,
                            modifier = Modifier.weight(1.2f),
                        )
                        QuickMetricTile(
                            label = stringResource(Res.string.gallery_details_layers),
                            value = project.layers.takeIf { it > 0 }?.toString() ?: "—",
                            colors = colors,
                            modifier = Modifier.weight(0.8f),
                        )
                        QuickMetricTile(
                            label = if (project.strokes > 0) {
                                stringResource(Res.string.gallery_details_strokes)
                            } else {
                                stringResource(Res.string.gallery_details_time)
                            },
                            value = if (project.strokes > 0) {
                                "${project.strokes}"
                            } else {
                                formattedDuration
                            },
                            colors = colors,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Detail Items Card
                val detailCardShape = RevoSmoothCornerShape(RevoTheme.corners.lg)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(detailCardShape)
                        .background(colors.panelHi.copy(alpha = 0.55f))
                        .border(0.75.dp, hairlineBrush, detailCardShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (isFolder) {
                        DetailRow(
                            label = stringResource(Res.string.gallery_details_stack_count),
                            value = paintingPlural(Res.plurals.gallery_stack_artworks_count, count, count),
                            colors = colors,
                        )
                        DetailDivider(rowDividerColor)
                    } else {
                        project.animation?.let { animation ->
                            DetailRow(
                                stringResource(Res.string.gallery_details_playback), animation.playbackLabel(), colors,
                            )
                            DetailDivider(rowDividerColor)
                        }
                        project.dpi?.takeIf { it > 0 }?.let { dpi ->
                            DetailRow(stringResource(Res.string.gallery_details_dpi), "$dpi DPI", colors)
                            DetailDivider(rowDividerColor)
                        }
                        if (colorMode != null) {
                            DetailRow(stringResource(Res.string.gallery_details_color_mode), colorMode, colors)
                            DetailDivider(rowDividerColor)
                        }
                        if (project.seconds > 0L && project.strokes > 0) {
                            DetailRow(
                                label = stringResource(Res.string.gallery_details_time),
                                value = formattedDuration,
                                colors = colors,
                            )
                            DetailDivider(rowDividerColor)
                        }
                    }

                    DetailRow(
                        label = stringResource(Res.string.gallery_details_file_size),
                        value = formattedSize,
                        colors = colors,
                    )
                    DetailDivider(rowDividerColor)

                    if (!isFolder && project.created > 0) {
                        DetailRow(
                            label = stringResource(Res.string.gallery_details_created),
                            value = createdFormatted,
                            colors = colors,
                        )
                        DetailDivider(rowDividerColor)
                    }

                    DetailRow(
                        label = stringResource(Res.string.gallery_details_modified),
                        value = dateFormatted,
                        colors = colors,
                    )

                    if (displayPath.isNotEmpty()) {
                        DetailDivider(rowDividerColor)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RevoTheme.corners.smoothShape(6.dp))
                                .clickable { onCopyPath(displayPath) }
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(Res.string.gallery_details_path),
                                color = colors.subText,
                                fontSize = 12.sp,
                                modifier = Modifier.width(76.dp),
                            )
                            Text(
                                text = displayPath,
                                color = colors.text,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                painter = painterResource(Res.drawable.ic_copy),
                                contentDescription = null,
                                tint = colors.subText,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (onReplay != null && !isFolder) {
                        RevoTextButton(onReplay) { Text(stringResource(Res.string.gallery_action_replay)) }
                    }
                    RevoTextButton(onClick = onDismiss, contentColor = colors.accent) {
                        Text(stringResource(Res.string.close), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickMetricTile(
    label: String,
    value: String,
    colors: HomePalette,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RevoTheme.corners.smoothShape(14.dp))
            .background(colors.panelHi.copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = label,
            color = colors.subText,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailDivider(color: Color) {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = color,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    colors: HomePalette,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = colors.subText,
            fontSize = 12.sp,
            modifier = Modifier.width(76.dp),
        )
        Text(
            text = value,
            color = colors.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0L) return "0s"
    val hours = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return when {
        hours > 0 -> "${hours}h ${mins}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}
