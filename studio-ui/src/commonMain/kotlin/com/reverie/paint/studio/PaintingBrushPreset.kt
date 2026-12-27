// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingBrushThumbnail(name: String?, bmp: ImageBitmap?, onImportThumbnail: () -> Unit) {
    val colors = RevoTheme.colors
    val textSub = colors.subText
    val shape = RevoSmoothCornerShape(RevoTheme.corners.md)
    StudioGroupCard(stringResource(Res.string.brush_studio_thumbnail_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val thumbInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .pressScale(thumbInteraction)
                    .clip(shape)
                    .background(colors.panelHi)
                    .clickable(interactionSource = thumbInteraction, indication = null) { onImportThumbnail() },
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = name,
                        modifier = Modifier.fillMaxSize().clip(shape),
                    )
                } else {
                    Icon(
                        painter = painterResource(Res.drawable.ic_brush),
                        contentDescription = null,
                        tint = textSub.copy(alpha = 0.5f),
                        modifier = Modifier.size(28.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_image),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(Res.string.brush_studio_thumbnail_desc),
                    color = textSub,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                RevoTextButton(
                    onClick = onImportThumbnail,
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ) {
                    Text(stringResource(Res.string.brush_studio_import_thumbnail), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun PaintingBrushSizeLimits(
    minimum: BrushValue<Double>,
    maximum: BrushValue<Double>,
    ceiling: Double,
    canEditMaximum: Boolean = true,
    note: @Composable () -> Unit = {},
    slider: @Composable (String, BrushValue<Double>, Double, Double, Boolean) -> Unit,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_engine_limits)) {
        slider(stringResource(Res.string.brush_studio_engine_min_size), minimum, 1.0, 50.0, true)
        slider(stringResource(Res.string.brush_studio_engine_max_size), maximum, 50.0, ceiling, canEditMaximum)
        note()
    }
}

@Composable
fun PaintingBrushOperations(
    builtIn: Boolean,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
    canDuplicate: Boolean = true,
    canReset: Boolean = true,
) {
    val colors = RevoTheme.colors
    StudioGroupCard(stringResource(Res.string.brush_studio_prop_ops)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RevoTextButton(
                onClick = onDuplicate, modifier = Modifier.weight(1f), contentColor = colors.text,
                enabled = canDuplicate,
            ) {
                Text(stringResource(Res.string.brush_studio_prop_copy), fontSize = 12.sp)
            }
            if (builtIn) {
                LockedOperation(stringResource(Res.string.brush_studio_prop_builtin_locked))
            } else {
                RevoTextButton(onClick = onRename, modifier = Modifier.weight(1f), contentColor = colors.text) {
                    Text(stringResource(Res.string.brush_studio_prop_rename), fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RevoTextButton(
                onClick = onReset, modifier = Modifier.weight(1f), contentColor = colors.text, enabled = canReset,
            ) {
                Text(stringResource(Res.string.brush_studio_prop_reset), fontSize = 12.sp)
            }
            if (builtIn) {
                LockedOperation(stringResource(Res.string.brush_studio_prop_builtin_cannot_delete))
            } else {
                RevoTextButton(
                    onClick = onDelete, modifier = Modifier.weight(1f),
                    containerColor = colors.error.copy(alpha = 0.15f), contentColor = colors.error,
                ) {
                    Text(stringResource(Res.string.brush_studio_prop_delete), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun RowScope.LockedOperation(label: String) {
    Box(
        Modifier.weight(1f).height(38.dp)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(RevoTheme.colors.panelHi),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = RevoTheme.colors.subText.copy(alpha = 0.5f), fontSize = 11.sp)
    }
}

@Composable
fun PaintingBrushMetadataCard(
    name: String,
    group: String,
    builtIn: Boolean,
    initial: BrushCredits,
    onEdit: (() -> Unit)?,
    onExportGroup: (() -> Unit)?,
) {
    StudioGroupCard(
        title = stringResource(Res.string.brush_studio_prop_info_title),
        trailing = {
            if (onEdit != null) {
                RevoTextButton(onClick = onEdit) {
                    Icon(painterResource(Res.drawable.ic_pencil), null, Modifier.size(16.dp))
                    Text(stringResource(Res.string.common_edit), fontSize = 12.sp)
                }
            }
        },
    ) {
        Text(name, color = RevoTheme.colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (builtIn) {
            Text(
                stringResource(Res.string.brush_studio_prop_builtin_tag),
                color = RevoTheme.colors.subText,
                fontSize = 11.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                MetadataValue(stringResource(Res.string.brush_studio_prop_author), initial.author)
            }
            Column(Modifier.weight(1f)) {
                MetadataValue(stringResource(Res.string.brush_studio_prop_version), initial.version)
            }
        }
        MetadataValue(stringResource(Res.string.brush_studio_prop_group), group)
        if (initial.description.isNotBlank()) {
            MetadataValue(stringResource(Res.string.brush_studio_prop_desc), initial.description)
        }
        if (onExportGroup != null) RevoTextButton(onClick = onExportGroup, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(Res.drawable.ic_export), null, Modifier.size(16.dp))
            Text(stringResource(Res.string.brush_export_group_action), fontSize = 12.sp)
        }
    }
}

@Composable
private fun MetadataValue(label: String, value: String) {
    Text(label, color = RevoTheme.colors.subText, fontSize = 11.sp)
    Text(value, color = RevoTheme.colors.text, fontSize = 13.sp)
}

@Composable
fun ColumnScope.PaintingBrushMetadataFields(
    name: String, initial: BrushCredits, onDismiss: () -> Unit, onSave: (BrushCredits) -> Unit,
) {
    val colors = RevoTheme.colors
    var author by remember(initial) { mutableStateOf(initial.author) }
    var version by remember(initial) { mutableStateOf(initial.version) }
    var description by remember(initial) { mutableStateOf(initial.description) }
    Text(
        stringResource(Res.string.brush_metadata_edit),
        fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.text,
    )
    Text(name, fontSize = 12.sp, color = colors.subText, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (initial.locked) {
            MetadataValue(stringResource(Res.string.brush_metadata_author_locked), author)
        } else {
            PaintingBrushMetadataField(
                stringResource(Res.string.brush_studio_prop_author), author, BrushCredits.AUTHOR_LIMIT,
            ) {
                author = it
            }
        }
        PaintingBrushMetadataField(
            stringResource(Res.string.brush_studio_prop_version), version, BrushCredits.VERSION_LIMIT,
        ) {
            version = it
        }
        PaintingBrushMetadataField(
            stringResource(Res.string.brush_studio_prop_desc), description,
            BrushCredits.DESCRIPTION_LIMIT, lines = 4,
        ) { description = it }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
            Text(stringResource(Res.string.common_cancel))
        }
        Spacer(Modifier.width(8.dp))
        RevoTextButton(
            primary = true,
            enabled = (initial.locked || author.isNotBlank()) && version.isNotBlank(),
            onClick = {
                val creator = if (initial.locked) initial.author else author.trim()
                onSave(BrushCredits(creator, version.trim(), description.trim(), initial.locked))
            },
        ) {
            Text(stringResource(Res.string.common_save))
        }
    }
}
