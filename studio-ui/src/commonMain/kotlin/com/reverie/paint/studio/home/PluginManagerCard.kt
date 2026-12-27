// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PluginEntryCard(
    name: String,
    subtitle: String,
    description: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onDetails: () -> Unit,
    icon: @Composable () -> Unit,
    badges: @Composable () -> Unit,
    broken: Boolean = false,
    containerColor: Color = RevoTheme.colors.panel,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.card)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(shape)
            .background(containerColor),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 主体点击区: 与右侧 RevoSwitch 物理隔离
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                ) { onDetails() }
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = name,
                        color = if (broken) colors.error else colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    badges()
                }

                Spacer(Modifier.height(1.5.dp))
                Text(
                    text = subtitle,
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (!broken && description.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = description,
                        color = colors.subText.copy(alpha = 0.78f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 右侧独立控制区: RevoSwitch 不在 clickable 祖先下
        Row(
            modifier = Modifier.padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoSwitch(
                checked = enabled,
                onCheckedChange = onToggle,
                enabled = !broken,
            )
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .clickable { onDetails() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_chevron),
                    contentDescription = stringResource(Res.string.plugin_details),
                    tint = colors.subText.copy(alpha = 0.45f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** 轻量状态/类型角标 (统一 RevoTheme.corners.xs 用户圆角) */
@Composable
fun PluginStatusPill(
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = tint,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun PluginPermissionPrompt(
    name: String,
    permissions: Set<PluginPermission>,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    body: String = stringResource(Res.string.plugin_permission_confirm_body),
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(
        onDismissRequest = onDeny,
        maxWidth = 380.dp,
        containerColor = colors.panel,
    ) {
        Text(
            text = stringResource(Res.string.plugin_permission_confirm_title, name),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = body,
            color = colors.subText,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                .background(colors.panelHi)
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            permissions.forEach { perm ->
                PermissionRow(perm, granted = false)
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            RevoTextButton(
                onClick = onDeny,
                contentColor = colors.subText,
            ) {
                Text(stringResource(Res.string.plugin_permission_deny), fontSize = 14.sp)
            }
            Spacer(Modifier.width(8.dp))
            RevoTextButton(
                onClick = onAllow,
                primary = true,
            ) {
                Text(stringResource(Res.string.plugin_permission_allow), fontSize = 14.sp)
            }
        }
    }
}

@Composable
fun PluginRemovalPrompt(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    message: String = stringResource(Res.string.plugin_uninstall_confirm_body),
) {
    RevoConfirmDialog(
        title = stringResource(Res.string.plugin_uninstall_confirm_title, name),
        message = message,
        onConfirm = onConfirm,
        onDismissRequest = onDismiss,
        cancelText = stringResource(Res.string.common_cancel),
        isDestructive = true,
        confirmText = stringResource(Res.string.plugin_uninstall),
    )
}

/** 权限明细行: 风险点 + 名称 + 高危标记 + 已授权/未授权 */
@Composable
fun PermissionRow(perm: PluginPermission, granted: Boolean) {
    val colors = RevoTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (perm.isHighRisk) colors.warning else colors.accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = pluginPermissionLabel(perm),
            color = colors.text,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (perm.isHighRisk) {
            Box(
                modifier = Modifier
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                    .background(colors.warning.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(
                    text = stringResource(Res.string.plugin_permission_high_risk),
                    color = colors.warning,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = stringResource(
                if (granted) Res.string.plugin_permission_granted else Res.string.plugin_permission_not_granted
            ),
            color = if (granted) colors.accent else colors.subText,
            fontSize = 11.sp,
        )
    }
}


@Composable
private fun pluginPermissionLabel(perm: PluginPermission): String = stringResource(
    when (perm) {
        PluginPermission.DOCUMENT_META -> Res.string.plugin_perm_document_meta
        PluginPermission.LAYER_READ -> Res.string.plugin_perm_layer_read
        PluginPermission.LAYER_WRITE -> Res.string.plugin_perm_layer_write
        PluginPermission.SELECTION_READ -> Res.string.plugin_perm_selection_read
        PluginPermission.SELECTION_WRITE -> Res.string.plugin_perm_selection_write
        PluginPermission.PALETTE_READ -> Res.string.plugin_perm_palette_read
        PluginPermission.PALETTE_WRITE -> Res.string.plugin_perm_palette_write
        PluginPermission.CANVAS_WRITE -> Res.string.plugin_perm_canvas_write
        PluginPermission.EXPORT -> Res.string.plugin_perm_export
        PluginPermission.NETWORK -> Res.string.plugin_perm_network
        PluginPermission.COLLAB_READ -> Res.string.plugin_perm_collab_read
        PluginPermission.BRUSH_WRITE -> Res.string.plugin_perm_brush_write
        PluginPermission.STYLUS_WRITE -> Res.string.plugin_perm_stylus_write
        PluginPermission.MODEL_INFER -> Res.string.plugin_perm_model_infer
        PluginPermission.FILE_IO -> Res.string.plugin_perm_file_io
        PluginPermission.WORKSPACE -> Res.string.plugin_perm_workspace
        PluginPermission.PLUGIN_BUS -> Res.string.plugin_perm_plugin_bus
    }
)
