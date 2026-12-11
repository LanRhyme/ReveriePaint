/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManagerCard.kt - 插件管理页的插件卡片: 图标 + 名称/类型/作者 + 权限风险点阵 + 展开态分区
 *
 * 头部一行承载身份与风险摘要; 展开态按「说明 → 权限 → 动作」分区。
 * 关键动作 (运行 / 打开对话框 / 卸载) 恒在展开态可达, 展开入口由箭头指示, 不藏在长按里。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.importPluginBrushes
import com.reverie.paint.core.importPluginGradients
import com.reverie.paint.core.importPluginPalette
import com.reverie.paint.core.importPluginPatterns
import com.reverie.paint.core.openPluginDialog
import com.reverie.paint.core.openPluginFormDialog
import com.reverie.paint.core.pluginBrushImportBusy
import com.reverie.paint.core.pluginDetailId
import com.reverie.paint.core.pluginDialogKey
import com.reverie.paint.core.pluginIcons
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginScriptEntry
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.requestUninstallPlugin
import com.reverie.paint.core.setPluginEnabled
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme

/** 卡片头部图标尺寸 (略大于旧行图标, 承载身份识别) */
private val PluginIconSize = 42.dp

/**
 * 单个插件卡片: 头部 (图标 / 名称 / 副标题 / 作者 / 权限风险点阵 / 开关 / 箭头) + 展开态详情
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginCard(vm: PaintViewModel, plugin: InstalledPlugin) {
    val colors = Theme.current
    val expanded = vm.pluginDetailId == plugin.id
    val localized = vm.pluginTexts[plugin.id]
    val manifest = plugin.manifest
    val shape = RoundedCornerShape(Theme.corners.card)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 展开/收起与授权态变化都会改高度: 尺寸过渡挂在卡片外层, 关闭动效时 snap
            .animateContentSize(
                animationSpec = Motion.enterSpring(),
                alignment = Alignment.TopStart,
            )
            .clip(shape)
            .background(colors.panel)
            .noRippleClickable {
                vm.pluginDetailId = if (expanded) null else plugin.id
            }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PluginIconTile(vm, plugin)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = localized?.name ?: plugin.displayName,
                    color = if (plugin.isBroken) colors.error else colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (plugin.isBroken) {
                        stringResource(R.string.plugin_broken)
                    } else {
                        pluginTypeLabel(manifest!!.type) + " · " +
                            stringResource(R.string.plugin_version, plugin.storedVersion)
                    },
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (manifest != null && manifest.author.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = stringResource(R.string.plugin_author, manifest.author),
                        color = colors.subText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (manifest != null && manifest.permissions.isNotEmpty()) {
                    Spacer(Modifier.height(7.dp))
                    PluginPermissionDots(
                        permissions = manifest.permissions,
                        granted = plugin.granted,
                    )
                    Spacer(Modifier.height(3.dp))
                    val highRiskCount = manifest.permissions.count { it.isHighRisk }
                    val countText = stringResource(
                        R.string.plugin_manager_perm_count,
                        manifest.permissions.size,
                    )
                    val highRiskText = if (highRiskCount > 0) {
                        stringResource(R.string.plugin_manager_perm_highrisk, highRiskCount)
                    } else {
                        null
                    }
                    Text(
                        text = countText,
                        color = colors.subText,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (highRiskText != null) {
                        Text(
                            text = highRiskText,
                            color = colors.warning,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            ReSwitch(
                checked = plugin.enabled,
                onChecked = { vm.setPluginEnabled(plugin.id, it) },
                enabled = !plugin.isBroken,
            )
            Spacer(Modifier.width(6.dp))
            // 展开指示: 行可点开看详情与操作 (运行 / 参数 / 卸载), 没有指示用户找不到入口
            val chevronDeg by animateFloatAsState(
                targetValue = if (expanded) 0f else -90f,
                animationSpec = Motion.chevronSpec(),
                label = "pluginRowChevron",
            )
            Icon(
                painter = painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                tint = colors.subText.copy(alpha = 0.6f),
                modifier = Modifier
                    .size(14.dp)
                    .rotate(chevronDeg),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = Motion.expandEnter(),
            exit = Motion.collapseExit(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.hairline),
                )
                Spacer(Modifier.height(10.dp))

                if (plugin.isBroken) {
                    Text(
                        text = stringResource(R.string.plugin_broken_hint),
                        color = colors.subText,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    // 损坏的插件没有可执行操作, 但必须留卸载入口, 否则用户只能去清文件
                    ReTextButton(
                        text = stringResource(R.string.plugin_uninstall),
                        onClick = { vm.requestUninstallPlugin(plugin.id) },
                        fontSize = 13.sp,
                        textColor = colors.error,
                    )
                } else if (manifest != null) {
                    val description = localized?.description ?: manifest.description
                    if (description.isNotBlank()) {
                        Text(
                            text = description,
                            color = colors.subText,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = if (manifest.maxAppVersion != null) {
                            stringResource(R.string.plugin_app_version_range, manifest.minAppVersion, manifest.maxAppVersion)
                        } else {
                            stringResource(R.string.plugin_min_app_version, manifest.minAppVersion)
                        },
                        color = colors.subText,
                        fontSize = 11.5.sp,
                    )
                    val metaParts = listOfNotNull(
                        manifest.category.takeIf { it.isNotBlank() },
                        manifest.license.takeIf { it.isNotBlank() },
                    )
                    if (metaParts.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = metaParts.joinToString(" · "),
                            color = colors.subText,
                            fontSize = 11.5.sp,
                        )
                    }
                    if (manifest.homepage.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.plugin_homepage, manifest.homepage),
                            color = colors.subText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (manifest.tags.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            manifest.tags.forEach { tag ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(Theme.corners.xs))
                                        .background(colors.panelHi)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = tag,
                                        color = colors.subText,
                                        fontSize = 10.5.sp,
                                    )
                                }
                            }
                        }
                    }

                    if (manifest.permissions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.plugin_permissions_title),
                            color = colors.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            manifest.permissions.forEach { perm ->
                                PermissionRow(perm, granted = perm in plugin.granted)
                            }
                        }
                    }

                    if (manifest.type == PluginType.SCRIPT_JS && manifest.actions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.plugin_actions_title),
                            color = colors.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            manifest.actions.forEach { action ->
                                val actionName = localized?.actionNames?.get(action.id) ?: action.name
                                val label = action.shortcut?.let { "$actionName ($it)" } ?: actionName
                                ReTextButton(
                                    text = label,
                                    onClick = {
                                        vm.pluginScriptEntry = action.entry
                                        vm.executePluginScript(plugin.id)
                                    },
                                    enabled = plugin.enabled && !vm.pluginScriptBusy,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (manifest.type == PluginType.SCRIPT_JS) {
                            ReTextButton(
                                text = if (vm.pluginScriptBusy) {
                                    stringResource(R.string.plugin_script_running)
                                } else {
                                    stringResource(R.string.plugin_script_run)
                                },
                                onClick = {
                                    // 主入口运行: 清掉上一次多动作留下的入口名
                                    vm.pluginScriptEntry = null
                                    vm.executePluginScript(plugin.id)
                                },
                                enabled = plugin.enabled && !vm.pluginScriptBusy,
                                fontSize = 13.sp,
                            )
                        }
                        if (manifest.type == PluginType.RESOURCE_PACK) {
                            if (manifest.palettePath != null) {
                                ReTextButton(
                                    text = stringResource(R.string.plugin_palette_import),
                                    onClick = { vm.importPluginPalette(plugin.id) },
                                    enabled = plugin.enabled,
                                    fontSize = 13.sp,
                                )
                            }
                            if (manifest.gradientPath != null) {
                                ReTextButton(
                                    text = stringResource(R.string.plugin_gradient_import),
                                    onClick = { vm.importPluginGradients(plugin.id) },
                                    enabled = plugin.enabled,
                                    fontSize = 13.sp,
                                )
                            }
                            if (manifest.patternPath != null) {
                                ReTextButton(
                                    text = stringResource(R.string.plugin_pattern_import),
                                    onClick = { vm.importPluginPatterns(plugin.id) },
                                    enabled = plugin.enabled,
                                    fontSize = 13.sp,
                                )
                            }
                            if (manifest.brushes.isNotEmpty()) {
                                ReTextButton(
                                    text = if (vm.pluginBrushImportBusy) {
                                        stringResource(R.string.plugin_brush_import_busy)
                                    } else {
                                        stringResource(R.string.plugin_brush_import)
                                    },
                                    onClick = { vm.importPluginBrushes(plugin.id) },
                                    enabled = plugin.enabled && !vm.pluginBrushImportBusy,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                        // 插件声明的对话框 (设置项之类), 同时只允许一个
                        manifest.dialogs.forEach { dialog ->
                            val dialogName = localized?.dialogNames?.get(dialog.id) ?: dialog.name
                            val dialogLabel = dialog.shortcut?.let { "$dialogName ($it)" } ?: dialogName
                            ReTextButton(
                                text = stringResource(R.string.plugin_dialog_open, dialogLabel),
                                onClick = { vm.openPluginDialog(pluginDialogKey(plugin.id, dialog.id)) },
                                enabled = plugin.enabled,
                                fontSize = 13.sp,
                            )
                        }
                        if (manifest.paramsPath != null) {
                            ReTextButton(
                                text = stringResource(R.string.plugin_open_params),
                                onClick = { vm.openPluginFormDialog(plugin.id) },
                                enabled = plugin.enabled,
                                fontSize = 13.sp,
                            )
                        }
                        ReTextButton(
                            text = stringResource(R.string.plugin_uninstall),
                            onClick = { vm.requestUninstallPlugin(plugin.id) },
                            fontSize = 13.sp,
                            textColor = colors.error,
                        )
                    }
                }
            }
        }
    }
}

/** 头部图标: 优先插件自带图标, 否则语义圆角方块里的默认图标 (损坏插件用错误色) */
@Composable
private fun PluginIconTile(vm: PaintViewModel, plugin: InstalledPlugin) {
    val colors = Theme.current
    val icon = vm.pluginIcons[plugin.id]
    val tileShape = RoundedCornerShape(Theme.corners.sm)
    if (icon != null) {
        Image(
            bitmap = icon.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .size(PluginIconSize)
                .clip(tileShape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(PluginIconSize)
                .clip(tileShape)
                .background(colors.panelHi),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_plugin),
                contentDescription = null,
                tint = if (plugin.isBroken) colors.error else colors.icon,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * 权限风险点阵: 每个声明的权限一个圆点
 * - 颜色: 高危 = colors.warning, 低危 = colors.subText
 * - 填充: 已授权 = 实心, 未授权 = 空心描边 (同色 1dp)
 */
@Composable
private fun PluginPermissionDots(
    permissions: Set<PluginPermission>,
    granted: Set<PluginPermission>,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        permissions.forEach { perm ->
            val dotColor = if (perm.isHighRisk) colors.warning else colors.subText
            val isGranted = perm in granted
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .then(
                        if (isGranted) {
                            Modifier.background(dotColor)
                        } else {
                            Modifier.border(1.dp, dotColor, CircleShape)
                        },
                    ),
            )
        }
    }
}

/** 权限明细行: 风险点 + 名称 + 高危标记 + 已授权/未授权 (管理页与权限确认弹窗共用) */
@Composable
internal fun PermissionRow(perm: PluginPermission, granted: Boolean) {
    val colors = Theme.current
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
                    .clip(RoundedCornerShape(Theme.corners.xs))
                    .background(colors.warning.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(
                    text = stringResource(R.string.plugin_permission_high_risk),
                    color = colors.warning,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = stringResource(
                if (granted) R.string.plugin_permission_granted else R.string.plugin_permission_not_granted
            ),
            color = if (granted) colors.accent else colors.subText,
            fontSize = 11.sp,
        )
    }
}
