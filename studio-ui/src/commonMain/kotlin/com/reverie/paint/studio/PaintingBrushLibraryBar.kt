// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun RowScope.PaintingBrushBatchHeader(
    count: Int, allSelected: Boolean, onSelectAll: () -> Unit, onExit: () -> Unit,
) {
    val colors = RevoTheme.colors
    Text(
        stringResource(Res.string.brush_batch_selected_count, count), color = colors.text, fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
    )
    val label = if (allSelected) Res.string.brush_batch_deselect_all else Res.string.brush_batch_select_all
    Text(
        stringResource(label), color = colors.subText, fontSize = 12.sp,
        modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .clickable(onClick = onSelectAll).padding(horizontal = 8.dp, vertical = 4.dp),
    )
    Spacer(Modifier.width(4.dp))
    Text(
        stringResource(Res.string.brush_batch_done), color = colors.accent, fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .clickable(onClick = onExit).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun BrushBarButton(
    icon: DrawableResource, label: String, action: () -> Unit,
    enabled: Boolean = true, destructive: Boolean = false,
) {
    val colors = RevoTheme.colors
    val foreground = when {
        !enabled -> colors.subText.copy(alpha = .4f)
        destructive -> colors.error
        else -> colors.text
    }
    val background = when {
        !enabled -> colors.panelHi.copy(alpha = .4f)
        destructive -> colors.error.copy(alpha = .15f)
        else -> colors.panelHi.copy(alpha = .65f)
    }
    Row(
        Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).background(background)
            .clickable(enabled = enabled, onClick = action).padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), foreground)
        Text(label, color = foreground, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun PaintingBrushLibraryBar(
    count: Int,
    batch: Boolean,
    hasSelection: Boolean,
    located: Boolean,
    onNew: () -> Unit,
    onNewGroup: () -> Unit,
    onLocate: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onImport: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onFavorite: (() -> Unit)? = null,
    allFavorites: Boolean = false,
    canDelete: Boolean = hasSelection,
    canLocate: Boolean = true,
    canCreate: Boolean = true,
    canCreateFolder: Boolean = true,
    opacity: Float = 1f,
) {
    val colors = RevoTheme.colors
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(44.dp)
            .background(colors.panel.copy(alpha = opacity)).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val minimum = maxWidth
        Row(
            Modifier.horizontalScroll(rememberScrollState()).widthIn(min = minimum),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (batch) {
                BrushBarButton(
                    Res.drawable.ic_folder, stringResource(Res.string.brush_batch_move), onMove, hasSelection,
                )
                if (onExport != null) {
                    RevoTextButton(enabled = hasSelection, onClick = onExport) {
                        Icon(painterResource(Res.drawable.ic_export), null, Modifier.size(16.dp))
                        Text(stringResource(Res.string.common_export), fontSize = 11.sp)
                    }
                }
                if (onFavorite != null) {
                    val star = if (allFavorites) Res.drawable.ic_star_filled else Res.drawable.ic_star
                    val label = if (allFavorites) Res.string.brush_fav_remove else Res.string.brush_fav_add
                    RevoIconButton(stringResource(label), onFavorite, size = 28.dp, iconSize = 16.dp) { _, size ->
                        Icon(painterResource(star), null, Modifier.size(size), colors.accent)
                    }
                }
                BrushBarButton(
                    Res.drawable.ic_trash, stringResource(Res.string.brush_batch_delete), onDelete,
                    canDelete, destructive = true,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrushBarButton(Res.drawable.ic_plus, stringResource(Res.string.brush_action_new), onNew, canCreate)
                    if (onImport != null) {
                        BrushBarButton(
                            Res.drawable.ic_export_tab, stringResource(Res.string.brush_action_import), onImport,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        pluralStringResource(Res.plurals.brush_presets_count, count, count),
                        color = colors.subText, fontSize = 11.5.sp, modifier = Modifier.padding(start = 8.dp),
                    )
                    if (canLocate) {
                        PaintingBrushHeaderAction(
                            painterResource(Res.drawable.ic_focus_view),
                            stringResource(Res.string.brush_locate_current_preset), located, onLocate,
                        )
                    }
                    if (canCreateFolder) {
                        PaintingBrushHeaderAction(
                            painterResource(Res.drawable.ic_folder_plus),
                            stringResource(Res.string.brush_action_new_group), false, onNewGroup,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PaintingBrushDeleteGroup(
    label: String, customCount: Int, builtInCount: Int, deleteCopies: Boolean, onChange: (Boolean) -> Unit,
    dismiss: () -> Unit, onConfirm: () -> Unit,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 360.dp) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                stringResource(Res.string.brush_delete_group_title),
                color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(Res.string.brush_delete_group_msg, label), color = colors.text, fontSize = 13.5.sp)
            if (customCount > 0) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                        .clickable { onChange(!deleteCopies) }.padding(vertical = 4.dp),
                ) {
                    Checkbox(
                        checked = deleteCopies, onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = colors.accent, uncheckedColor = colors.subText,
                            checkmarkColor = colors.onAccent,
                        ),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(Res.string.brush_delete_group_with_presets, customCount),
                        color = colors.text, fontSize = 12.5.sp,
                    )
                }
            }
            if (builtInCount > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(Res.string.brush_delete_group_builtin_note, builtInCount),
                    color = colors.subText, fontSize = 11.5.sp,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = dismiss, contentColor = colors.subText) {
                    Text(stringResource(Res.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(onClick = onConfirm, containerColor = colors.error, contentColor = colors.onAccent) {
                    Text(stringResource(Res.string.common_delete), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
