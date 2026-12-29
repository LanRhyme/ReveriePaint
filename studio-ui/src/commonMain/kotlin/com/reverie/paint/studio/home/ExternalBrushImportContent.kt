/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.brushGroupLabel
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExternalBrushImportContent(
    fileNames: List<String>,
    existingGroups: List<String>,
    recommendedGroup: String,
    onDismiss: () -> Unit,
    groupLabel: @Composable (String) -> String = { group ->
        when (group) {
            BrushGroupIds.IMPORTED -> stringResource(Res.string.brush_import_dialog_default_group)
            in BrushGroupIds.CATEGORIES -> brushGroupLabel(group)
            else -> group
        }
    },
    onImport: (String) -> Unit,
) {
    val colors = RevoTheme.colors
    val isSingle = fileNames.size == 1
    val defaultImportGroup = BrushGroupIds.IMPORTED
    var selectedGroup by remember(recommendedGroup) { mutableStateOf(recommendedGroup) }
    var isCustomGroupMode by remember { mutableStateOf(false) }
    var customGroupName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_brush),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (isSingle) {
                    stringResource(Res.string.brush_import_dialog_title_single)
                } else {
                    stringResource(Res.string.brush_import_dialog_title_multiple, fileNames.size)
                },
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = if (isSingle) {
                stringResource(Res.string.brush_import_dialog_desc_single)
            } else {
                stringResource(Res.string.brush_import_dialog_desc_multiple, fileNames.size)
            },
            color = colors.subText,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(14.dp))

        // File list preview
        val previewListShape = RevoSmoothCornerShape(RevoTheme.corners.md)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(previewListShape)
                .background(colors.panelHi)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .heightIn(max = 120.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            fileNames.forEach { name ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_brush),
                        contentDescription = null,
                        tint = colors.subText,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = name,
                        color = colors.text,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Target Group Header
        Text(
            text = stringResource(Res.string.brush_import_dialog_target_group),
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(8.dp))

        // Group Chips
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            existingGroups.take(6).forEach { group ->
                RevoChip(
                    text = groupLabel(group),
                    selected = !isCustomGroupMode && selectedGroup == group,
                    onClick = {
                        isCustomGroupMode = false
                        selectedGroup = group
                    },
                )
            }
            RevoChip(
                text = stringResource(Res.string.brush_import_dialog_new_group),
                selected = isCustomGroupMode,
                onClick = { isCustomGroupMode = true },
            )
        }

        // Custom Group Input Field
        AnimatedVisibility(
            visible = isCustomGroupMode,
            enter = RevoTheme.motion.expandEnter(),
            exit = RevoTheme.motion.collapseExit(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(10.dp))
                RevoTextInput(
                    value = customGroupName,
                    onValueChange = { customGroupName = it },
                    placeholder = stringResource(Res.string.brush_import_dialog_new_group_hint),
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // Action Buttons
        RevoTextButton(
            onClick = {
                val targetGroup = if (isCustomGroupMode && customGroupName.isNotBlank()) {
                    customGroupName.trim()
                } else {
                    selectedGroup.trim().ifBlank { defaultImportGroup }
                }
                onImport(targetGroup)
            },
            modifier = Modifier.fillMaxWidth(),
            containerColor = colors.accent,
            contentColor = colors.onAccent,
        ) {
            Icon(painterResource(Res.drawable.ic_import), null, Modifier.size(16.dp))
            Text(
                stringResource(Res.string.brush_import_dialog_btn_import),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(8.dp))

        RevoTextButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            containerColor = Color.Transparent,
            contentColor = colors.subText,
        ) {
            Text(stringResource(Res.string.common_cancel), fontSize = 13.sp)
        }
    }
}
