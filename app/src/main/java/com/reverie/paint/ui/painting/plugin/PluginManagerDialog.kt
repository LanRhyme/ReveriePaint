/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManagerDialog.kt - 插件管理页/对话框: SAF 导入、启停、权限确认、卸载、运行日志
 *
 * 同一份 PluginManagerContent 既供绘画页对话框宿主, 也供主页设置 PLUGINS 子页嵌入
 */
package com.reverie.paint.ui.painting.plugin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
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
import com.reverie.paint.core.PluginInstallFailure
import com.reverie.paint.core.clearPluginLog
import com.reverie.paint.core.confirmPluginPermissions
import com.reverie.paint.core.confirmUninstallPlugin
import com.reverie.paint.core.importPluginFromUri
import com.reverie.paint.core.importPluginBrushes
import com.reverie.paint.core.importPluginGradients
import com.reverie.paint.core.importPluginPalette
import com.reverie.paint.core.importPluginPatterns
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.openPluginConsole
import com.reverie.paint.core.openPluginFormDialog
import com.reverie.paint.core.openPluginLog
import com.reverie.paint.core.pluginDialogKey
import com.reverie.paint.core.openPluginDialog
import com.reverie.paint.core.pluginBrushImportBusy
import com.reverie.paint.core.pluginConsoleOpen
import com.reverie.paint.core.pluginDetailId
import com.reverie.paint.core.pluginFormDialogId
import com.reverie.paint.core.pluginFormPluginId
import com.reverie.paint.core.pluginIcons
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginScriptEntry
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.pluginImportBusy
import com.reverie.paint.core.pluginInstallError
import com.reverie.paint.core.pluginLogOpen
import com.reverie.paint.core.pluginLogText
import com.reverie.paint.core.pluginManagerOpen
import com.reverie.paint.core.pluginPermissionPrompt
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.pluginUninstallPrompt
import com.reverie.paint.core.refreshInstalledPlugins
import com.reverie.paint.core.requestUninstallPlugin
import com.reverie.paint.core.setPluginEnabled
import com.reverie.paint.core.plugin.PluginInstallErrorCode
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.ReConfirmDialog
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTextInput
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme

/**
 * 绘画页对话框宿主
 */
@Composable
internal fun PluginManagerDialog(vm: PaintViewModel) {
    ReDialogSurface(
        onDismissRequest = { vm.pluginManagerOpen = false },
        maxWidth = 460.dp,
    ) {
        PluginManagerContent(vm, showCloseButton = true)
    }
}

/**
 * [PluginManagerContent] 当前挂载数: 外部入口 (文件管理器安装插件) 据此判断
 * 权限确认/安装失败弹窗是否已由管理页渲染, 避免同一个弹窗出现两次
 */
internal object PluginManagerMountState {
    var mountedCount by mutableIntStateOf(0)
        internal set
}

/**
 * 外部入口 (文件管理器/分享) 安装插件的反馈宿主: 管理页未挂载时,
 * 由这里复用同一份权限确认与安装失败弹窗, 保证任何页面都有可见反馈
 */
@Composable
internal fun PluginExternalInstallFeedback(vm: PaintViewModel) {
    if (PluginManagerMountState.mountedCount > 0) return
    vm.pluginPermissionPrompt?.let { plugin ->
        PluginPermissionDialog(vm, plugin)
    }
    vm.pluginInstallError?.let { failure ->
        PluginInstallErrorDialog(vm, failure)
    }
}

/**
 * 管理页内容 (对话框与设置子页共用); 子对话框随内容挂载, 两种宿主行为一致
 */
@Composable
internal fun PluginManagerContent(
    vm: PaintViewModel,
    showCloseButton: Boolean = false,
    embedded: Boolean = false,
) {
    val colors = Theme.current
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPluginFromUri(uri)
    }
    LaunchedEffect(Unit) { vm.refreshInstalledPlugins() }
    DisposableEffect(Unit) {
        PluginManagerMountState.mountedCount++
        onDispose { PluginManagerMountState.mountedCount-- }
    }

    var query by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    // 设置子页可内嵌在绘画页同一焦点树里, 搜索框聚焦期间必须屏蔽画布快捷键
    if (searchFocused) TextInputGuard(vm)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_plugin),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.plugin_manager_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = if (vm.pluginImportBusy) {
                    stringResource(R.string.plugin_import_busy)
                } else {
                    stringResource(R.string.plugin_import)
                },
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                icon = R.drawable.ic_import,
                enabled = !vm.pluginImportBusy,
                fontSize = 13.sp,
            )
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.plugin_sandbox_notice),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(12.dp))

        val plugins = vm.installedPlugins
        val keyword = query.trim().lowercase()
        val visiblePlugins = if (keyword.isEmpty()) {
            plugins
        } else {
            plugins.filter { matchesPluginKeyword(vm, it, keyword) }
        }

        if (plugins.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp)
                    .clip(RoundedCornerShape(Theme.corners.card))
                    .background(colors.panel)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.plugin_empty),
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.plugin_empty_hint),
                        color = colors.subText,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
        } else {
            ReTextInput(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.plugin_manager_search_hint),
                modifier = Modifier.onFocusChanged { searchFocused = it.isFocused },
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReTextButton(
                    text = stringResource(R.string.plugin_manager_enable_all),
                    onClick = {
                        visiblePlugins.forEach { plugin ->
                            // 需要权限确认的插件由 setPluginEnabled 自己弹确认, 不会被静默启用
                            if (!plugin.isBroken && !plugin.enabled) vm.setPluginEnabled(plugin.id, true)
                        }
                    },
                    enabled = visiblePlugins.isNotEmpty(),
                    fontSize = 13.sp,
                )
                ReTextButton(
                    text = stringResource(R.string.plugin_manager_disable_all),
                    onClick = {
                        visiblePlugins.forEach { plugin ->
                            // 走既有停用清理路径 (取消在途网络作业/销毁沙盒/清叠加层)
                            if (!plugin.isBroken && plugin.enabled) vm.setPluginEnabled(plugin.id, false)
                        }
                    },
                    enabled = visiblePlugins.isNotEmpty(),
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(12.dp))

            if (visiblePlugins.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp)
                        .clip(RoundedCornerShape(Theme.corners.card))
                        .background(colors.panel)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.plugin_manager_no_match),
                        color = colors.subText,
                        fontSize = 13.sp,
                    )
                }
            } else if (embedded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    visiblePlugins.forEach { plugin ->
                        PluginRow(vm, plugin)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visiblePlugins, key = { it.id }) { plugin ->
                        PluginRow(vm, plugin)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReTextButton(
                    text = stringResource(R.string.plugin_log),
                    onClick = { vm.openPluginLog() },
                    fontSize = 13.sp,
                    textColor = colors.subText,
                )
                Spacer(Modifier.width(4.dp))
                ReTextButton(
                    text = stringResource(R.string.plugin_console),
                    onClick = { vm.openPluginConsole() },
                    fontSize = 13.sp,
                    textColor = colors.subText,
                )
            }
            if (showCloseButton) {
                ReTextButton(
                    text = stringResource(R.string.close),
                    onClick = { vm.pluginManagerOpen = false },
                    primary = true,
                    fontSize = 14.sp,
                )
            }
        }
    }

    // ---- 子对话框 ----
    vm.pluginPermissionPrompt?.let { plugin ->
        PluginPermissionDialog(vm, plugin)
    }
    vm.pluginUninstallPrompt?.let { plugin ->
        ReConfirmDialog(
            title = stringResource(R.string.plugin_uninstall_confirm_title, plugin.displayName),
            message = stringResource(R.string.plugin_uninstall_confirm_body),
            onConfirm = { vm.confirmUninstallPlugin(plugin.id) },
            onDismiss = { vm.pluginUninstallPrompt = null },
            isDestructive = true,
            confirmText = stringResource(R.string.plugin_uninstall),
        )
    }
    vm.pluginInstallError?.let { failure ->
        PluginInstallErrorDialog(vm, failure)
    }
    if (vm.pluginLogOpen) {
        PluginLogDialog(vm)
    }
    if (vm.pluginFormDialogId != null) {
        PluginParamFormDialog(vm)
    }
    // 绘画页宿主由 PaintingGlobalDialogs 挂载控制台; 主页设置子页 (embedded) 在此自带
    if (embedded && vm.pluginConsoleOpen) {
        PluginConsoleDialog(vm)
    }
}

/** 搜索匹配: 名称 (含本地化名) / id / 作者; [keyword] 需已小写 */
private fun matchesPluginKeyword(vm: PaintViewModel, plugin: InstalledPlugin, keyword: String): Boolean {
    val name = (vm.pluginTexts[plugin.id]?.name ?: plugin.displayName).lowercase()
    if (name.contains(keyword)) return true
    if (plugin.id.lowercase().contains(keyword)) return true
    val author = plugin.manifest?.author?.lowercase().orEmpty()
    return author.isNotEmpty() && author.contains(keyword)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginRow(vm: PaintViewModel, plugin: InstalledPlugin) {
    val colors = Theme.current
    val expanded = vm.pluginDetailId == plugin.id
    val localized = vm.pluginTexts[plugin.id]
    val manifest = plugin.manifest
    val shape = RoundedCornerShape(Theme.corners.card)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.panel)
            .noRippleClickable {
                vm.pluginDetailId = if (expanded) null else plugin.id
            }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = vm.pluginIcons[plugin.id]
            if (icon != null) {
                androidx.compose.foundation.Image(
                    bitmap = icon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(Theme.corners.sm)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(Theme.corners.sm))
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
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = localized?.name ?: plugin.displayName,
                    color = if (plugin.isBroken) colors.error else colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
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
                )
            }
            Spacer(Modifier.width(10.dp))
            ReSwitch(
                checked = plugin.enabled,
                onChecked = { vm.setPluginEnabled(plugin.id, it) },
                enabled = !plugin.isBroken,
            )
            Spacer(Modifier.width(6.dp))
            // 展开指示: 行可点开看详情与操作 (运行 / 参数 / 卸载), 没有指示用户找不到入口
            val chevronDeg by androidx.compose.animation.core.animateFloatAsState(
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

        if (expanded) {
            Spacer(Modifier.height(12.dp))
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
                if (manifest.author.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.plugin_author, manifest.author),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                    )
                    Spacer(Modifier.height(3.dp))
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
                    Spacer(Modifier.height(10.dp))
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

@Composable
private fun PermissionRow(perm: PluginPermission, granted: Boolean) {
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

@Composable
private fun PluginPermissionDialog(vm: PaintViewModel, plugin: InstalledPlugin) {
    val colors = Theme.current
    val manifest = plugin.manifest ?: return
    ReDialogSurface(
        onDismissRequest = { vm.pluginPermissionPrompt = null },
        maxWidth = 380.dp,
    ) {
        Text(
            text = stringResource(R.string.plugin_permission_confirm_title, plugin.displayName),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.plugin_permission_confirm_body),
            color = colors.subText,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            manifest.permissions.forEach { perm ->
                PermissionRow(perm, granted = false)
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ReTextButton(
                text = stringResource(R.string.plugin_permission_deny),
                onClick = { vm.pluginPermissionPrompt = null },
                textColor = colors.subText,
                fontSize = 14.sp,
            )
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                text = stringResource(R.string.plugin_permission_allow),
                onClick = { vm.confirmPluginPermissions(plugin.id) },
                primary = true,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun PluginInstallErrorDialog(vm: PaintViewModel, failure: PluginInstallFailure) {
    val colors = Theme.current
    ReDialogSurface(
        onDismissRequest = { vm.pluginInstallError = null },
        maxWidth = 360.dp,
    ) {
        Text(
            text = stringResource(R.string.plugin_install_error_title),
            color = colors.error,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = installErrorText(failure),
            color = colors.subText,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(20.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(
                text = stringResource(R.string.close),
                onClick = { vm.pluginInstallError = null },
                primary = true,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun installErrorText(failure: PluginInstallFailure): String {
    val detail = failure.detail.orEmpty()
    return when (failure.code) {
        PluginInstallErrorCode.IO_ERROR -> stringResource(R.string.plugin_err_io)
        PluginInstallErrorCode.NOT_ZIP -> stringResource(R.string.plugin_err_not_zip)
        PluginInstallErrorCode.PACKAGE_TOO_LARGE -> stringResource(R.string.plugin_err_too_large)
        PluginInstallErrorCode.TOO_MANY_ENTRIES -> stringResource(R.string.plugin_err_too_many_entries)
        PluginInstallErrorCode.UNSAFE_PATH -> stringResource(R.string.plugin_err_unsafe_path)
        PluginInstallErrorCode.COMPRESSION_BOMB -> stringResource(R.string.plugin_err_bomb)
        PluginInstallErrorCode.DUPLICATE_ENTRY -> stringResource(R.string.plugin_err_duplicate_entry)
        PluginInstallErrorCode.MISSING_MANIFEST -> stringResource(R.string.plugin_err_missing_manifest)
        PluginInstallErrorCode.MANIFEST_INVALID -> stringResource(R.string.plugin_err_manifest_invalid, detail)
        PluginInstallErrorCode.INCOMPATIBLE_VERSION -> stringResource(R.string.plugin_err_incompatible, detail)
        PluginInstallErrorCode.MISSING_ENTRY_FILE -> stringResource(R.string.plugin_err_missing_entry, detail)
        PluginInstallErrorCode.PARAMS_INVALID -> stringResource(R.string.plugin_err_params_invalid, detail)
        PluginInstallErrorCode.INSTALL_FAILED -> stringResource(R.string.plugin_err_install_failed, detail)
    }
}

@Composable
private fun PluginLogDialog(vm: PaintViewModel) {
    val colors = Theme.current
    ReDialogSurface(
        onDismissRequest = { vm.pluginLogOpen = false },
        maxWidth = 520.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.plugin_log),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = stringResource(R.string.plugin_log_clear),
                onClick = { vm.clearPluginLog() },
                fontSize = 13.sp,
                textColor = colors.subText,
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp, max = 380.dp)
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panel)
                .padding(12.dp),
        ) {
            val log = vm.pluginLogText
            if (log.isBlank()) {
                Text(
                    text = stringResource(R.string.plugin_log_empty),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
            } else {
                Text(
                    text = log,
                    color = colors.subText,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(
                text = stringResource(R.string.close),
                onClick = { vm.pluginLogOpen = false },
                primary = true,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
internal fun pluginTypeLabel(type: PluginType): String = stringResource(
    when (type) {
        PluginType.FILTER_SHADER -> R.string.plugin_type_filter_shader
        PluginType.SCRIPT_JS -> R.string.plugin_type_script_js
        PluginType.PIXEL_WASM -> R.string.plugin_type_pixel_wasm
        PluginType.RESOURCE_PACK -> R.string.plugin_type_resource_pack
    }
)

@Composable
internal fun pluginPermissionLabel(perm: PluginPermission): String = stringResource(
    when (perm) {
        PluginPermission.DOCUMENT_META -> R.string.plugin_perm_document_meta
        PluginPermission.LAYER_READ -> R.string.plugin_perm_layer_read
        PluginPermission.LAYER_WRITE -> R.string.plugin_perm_layer_write
        PluginPermission.SELECTION_READ -> R.string.plugin_perm_selection_read
        PluginPermission.SELECTION_WRITE -> R.string.plugin_perm_selection_write
        PluginPermission.PALETTE_READ -> R.string.plugin_perm_palette_read
        PluginPermission.PALETTE_WRITE -> R.string.plugin_perm_palette_write
        PluginPermission.CANVAS_WRITE -> R.string.plugin_perm_canvas_write
        PluginPermission.EXPORT -> R.string.plugin_perm_export
        PluginPermission.NETWORK -> R.string.plugin_perm_network
        PluginPermission.BRUSH_WRITE -> R.string.plugin_perm_brush_write
        PluginPermission.STYLUS_WRITE -> R.string.plugin_perm_stylus_write
    }
)