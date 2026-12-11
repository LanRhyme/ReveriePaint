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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PluginInstallFailure
import com.reverie.paint.core.clearPluginLog
import com.reverie.paint.core.confirmPluginPermissions
import com.reverie.paint.core.confirmUninstallPlugin
import com.reverie.paint.core.importPluginFromUri
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.openPluginConsole
import com.reverie.paint.core.openPluginLog
import com.reverie.paint.core.pluginConsoleOpen
import com.reverie.paint.core.pluginFormDialogId
import com.reverie.paint.core.pluginFormPluginId
import com.reverie.paint.core.pluginImportBusy
import com.reverie.paint.core.pluginInstallError
import com.reverie.paint.core.pluginLogOpen
import com.reverie.paint.core.pluginLogText
import com.reverie.paint.core.pluginManagerOpen
import com.reverie.paint.core.pluginPermissionPrompt
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.pluginUninstallPrompt
import com.reverie.paint.core.refreshInstalledPlugins
import com.reverie.paint.core.setPluginEnabled
import com.reverie.paint.core.plugin.PluginInstallErrorCode
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.ReConfirmDialog
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTextInput
import com.reverie.paint.ui.home.SettingCategoryTitle
import com.reverie.paint.ui.painting.TextInputGuard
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

        val plugins = vm.installedPlugins

        Spacer(Modifier.height(4.dp))
        // 统计头: 纯小字, 不做徽标/彩色块
        Text(
            text = stringResource(
                R.string.plugin_manager_stats,
                plugins.size,
                plugins.count { !it.isBroken && it.enabled },
            ),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.plugin_sandbox_notice),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(12.dp))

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
            } else {
                // 分组只影响呈现: 批量按钮仍然作用于可见 (过滤后) 全量列表
                val groups = groupPlugins(visiblePlugins)
                if (embedded) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        groups.forEach { group ->
                            if (group.plugins.isEmpty()) return@forEach
                            SettingCategoryTitle(stringResource(group.titleRes))
                            group.plugins.forEach { plugin ->
                                PluginCard(vm, plugin)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        groups.forEach { group ->
                            if (group.plugins.isEmpty()) return@forEach
                            item(key = "group_" + group.titleRes) {
                                SettingCategoryTitle(stringResource(group.titleRes))
                            }
                            items(group.plugins, key = { it.id }) { plugin ->
                                PluginCard(vm, plugin)
                            }
                        }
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

/** 一个状态分组: 次级标题 + 组内插件 (保持原有顺序) */
private class PluginGroup(val titleRes: Int, val plugins: List<InstalledPlugin>)

/**
 * 按状态分四组: 已启用 / 待确认权限 / 已停用 / 已损坏
 *
 * 判定互斥且有优先级: 损坏 > 待确认权限 > 启停状态; 空组由调用方跳过不渲染。
 * 只影响呈现, 批量按钮仍作用于过滤后的全量可见列表。
 */
private fun groupPlugins(plugins: List<InstalledPlugin>): List<PluginGroup> = listOf(
    PluginGroup(
        R.string.plugin_manager_group_enabled,
        plugins.filter { !it.isBroken && !it.needsPermissionConfirm && it.enabled },
    ),
    PluginGroup(
        R.string.plugin_manager_group_pending,
        plugins.filter { !it.isBroken && it.needsPermissionConfirm },
    ),
    PluginGroup(
        R.string.plugin_manager_group_disabled,
        plugins.filter { !it.isBroken && !it.needsPermissionConfirm && !it.enabled },
    ),
    PluginGroup(
        R.string.plugin_manager_group_broken,
        plugins.filter { it.isBroken },
    ),
)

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