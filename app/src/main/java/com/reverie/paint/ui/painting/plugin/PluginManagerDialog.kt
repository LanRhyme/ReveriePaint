/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManagerDialog.kt - 插件管理页/对话框: 无边框纯色阶层操作卡 + 统一圆角检索栏 + 疏朗卡片列表
 *
 * 同一份 PluginManagerContent 既供绘画页对话框宿主, 也供主页设置 PLUGINS 子页嵌入
 */
package com.reverie.paint.ui.painting.plugin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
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
import com.reverie.paint.core.dismissPluginPermissionPrompt
import com.reverie.paint.core.enablePlugins
import com.reverie.paint.core.ensurePluginMarketCatalogLoaded
import com.reverie.paint.core.importPluginFromUri
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.openPluginConsole
import com.reverie.paint.core.openPluginLog
import com.reverie.paint.core.openPluginMarket
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginInstallErrorCode
import com.reverie.paint.core.pluginConsoleOpen
import com.reverie.paint.core.pluginDetailId
import com.reverie.paint.core.pluginFormDialogId
import com.reverie.paint.core.pluginImportBusy
import com.reverie.paint.core.pluginInstallError
import com.reverie.paint.core.pluginLogOpen
import com.reverie.paint.core.pluginLogText
import com.reverie.paint.core.pluginManagerOpen
import com.reverie.paint.core.pluginMarketCatalog
import com.reverie.paint.core.pluginMarketOpen
import com.reverie.paint.core.pluginPermissionPrompt
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.pluginUninstallPrompt
import com.reverie.paint.core.refreshInstalledPlugins
import com.reverie.paint.core.setPluginEnabled
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.ReChevronIcon
import com.reverie.paint.ui.components.ReConfirmDialog
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme

/**
 * 绘画页对话框宿主 (固定尺寸弹窗 + 内部滚动列表)
 */
@Composable
internal fun PluginManagerDialog(vm: PaintViewModel) {
    val colors = Theme.current
    val dialogHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.84f).coerceAtMost(620.dp)
    ReDialogSurface(
        onDismissRequest = { vm.pluginManagerOpen = false },
        maxWidth = 560.dp,
        containerColor = colors.panel,
        modifier = Modifier.height(dialogHeight),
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
    LaunchedEffect(Unit) {
        vm.refreshInstalledPlugins()
        vm.ensurePluginMarketCatalogLoaded()
    }
    DisposableEffect(Unit) {
        PluginManagerMountState.mountedCount++
        onDispose { PluginManagerMountState.mountedCount-- }
    }

    var query by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<PluginType?>(null) }
    var typeMenuOpen by remember { mutableStateOf(false) }
    var sandboxInfoExpanded by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
    // 设置子页可内嵌在绘画页同一焦点树里, 搜索框聚焦期间必须屏蔽画布快捷键
    if (searchFocused) TextInputGuard(vm)

    val plugins = vm.installedPlugins
    val enabledCount = plugins.count { !it.isBroken && it.enabled }
    val attentionCount = plugins.count { it.isBroken || it.needsPermissionConfirm }
    val marketPluginsById = remember(vm.pluginMarketCatalog) {
        vm.pluginMarketCatalog?.plugins?.associateBy { it.id }.orEmpty()
    }
    val updateCount = remember(plugins, marketPluginsById) {
        plugins.count { p ->
            val m = marketPluginsById[p.id]
            m != null && m.hasUpdateFor(p.storedVersion)
        }
    }
    val cardColor = if (embedded) colors.panel else colors.panelHi
    val innerChipColor = if (embedded) colors.panelHi else colors.panel
    val pillShape = RoundedCornerShape(Theme.corners.card)

    val keyword = query.trim().lowercase()
    val visiblePlugins = plugins.filter { plugin ->
        val matchesType = selectedType == null || plugin.manifest?.type == selectedType
        val matchesQuery = keyword.isEmpty() || matchesPluginKeyword(vm, plugin, keyword)
        matchesType && matchesQuery
    }

    Column(modifier = if (embedded) Modifier.fillMaxWidth() else Modifier.fillMaxSize()) {
        if (!embedded) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(Theme.corners.md))
                            .background(colors.accent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_plugin),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.plugin_manager_title),
                            color = colors.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.plugin_manager_stats, plugins.size, enabledCount),
                            color = colors.subText,
                            fontSize = 11.5.sp,
                        )
                    }
                }
                if (showCloseButton) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(pillShape)
                            .background(colors.panelHi)
                            .clickable { vm.pluginManagerOpen = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = colors.icon,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        // ---- 顶部无边框紧凑操作卡 (柔光渐变 + 状态摘要 + 统一 Theme.corners.card 按钮) ----
        PluginActionHeaderCard(
            totalCount = plugins.size,
            enabledCount = enabledCount,
            attentionCount = attentionCount,
            showStats = embedded,
            cardColor = cardColor,
            innerChipColor = innerChipColor,
            importBusy = vm.pluginImportBusy,
            updateCount = updateCount,
            hasVisiblePlugins = visiblePlugins.isNotEmpty(),
            sandboxInfoExpanded = sandboxInfoExpanded,
            onMarketClick = { vm.openPluginMarket() },
            onImportClick = { importLauncher.launch(arrayOf("*/*")) },
            onLogClick = { vm.openPluginLog() },
            onConsoleClick = { vm.openPluginConsole() },
            onEnableAll = {
                vm.enablePlugins(visiblePlugins.map { it.id })
            },
            onDisableAll = {
                visiblePlugins.forEach { plugin ->
                    if (!plugin.isBroken && plugin.enabled) vm.setPluginEnabled(plugin.id, false)
                }
            },
            onToggleSandboxInfo = { sandboxInfoExpanded = !sandboxInfoExpanded },
        )

        AnimatedVisibility(
            visible = sandboxInfoExpanded,
            enter = Motion.expandEnter(),
            exit = Motion.collapseExit(),
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.card))
                    .background(cardColor)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.plugin_sandbox_notice),
                    color = colors.subText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }

        // ---- 搜索 + 类型筛选 (全统一 Theme.corners.card 无边框纯色胶囊) ----
        if (plugins.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(pillShape)
                        .background(cardColor)
                        .then(
                            if (searchFocused) {
                                Modifier.border(1.dp, colors.accent.copy(alpha = 0.6f), pillShape)
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        tint = if (searchFocused) colors.accent else colors.subText,
                        modifier = Modifier.size(15.dp),
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.plugin_manager_search_hint),
                                color = colors.subText,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.text, fontSize = 13.sp),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { searchFocused = it.isFocused },
                        )
                    }
                    if (query.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = colors.subText,
                            modifier = Modifier
                                .size(15.dp)
                                .noRippleClickable { query = "" },
                        )
                    }
                }

                // 类型筛选下拉 (与搜索框、ReTextButton 同为 Theme.corners.card)
                Box {
                    val triggerBg by animateColorAsState(
                        targetValue = if (typeMenuOpen || selectedType != null) {
                            colors.accent.copy(alpha = 0.16f)
                        } else {
                            cardColor
                        },
                        animationSpec = Motion.colorSpec(),
                        label = "pluginTypeFilterBg",
                    )
                    Row(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(pillShape)
                            .background(triggerBg)
                            .clickable { typeMenuOpen = true }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = selectedType?.let { pluginTypeLabel(it) }
                                ?: stringResource(R.string.plugin_filter_type_all),
                            color = if (selectedType != null || typeMenuOpen) colors.accent else colors.text,
                            fontSize = 12.5.sp,
                            fontWeight = if (selectedType != null) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        ReChevronIcon(
                            expanded = typeMenuOpen,
                            tint = if (selectedType != null || typeMenuOpen) colors.accent else colors.subText,
                            size = 12.dp,
                        )
                    }
                    ReDropdownMenu(
                        expanded = typeMenuOpen,
                        onDismissRequest = { typeMenuOpen = false },
                    ) {
                        ReDropdownMenuItem(
                            text = stringResource(R.string.plugin_filter_type_all),
                            selected = selectedType == null,
                            onClick = {
                                selectedType = null
                                typeMenuOpen = false
                            },
                        )
                        PluginType.entries.forEach { type ->
                            ReDropdownMenuItem(
                                text = pluginTypeLabel(type),
                                selected = selectedType == type,
                                onClick = {
                                    selectedType = type
                                    typeMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        }

        // ---- 插件卡片列表 / 空态 ----
        if (plugins.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (embedded) Modifier.heightIn(min = 148.dp) else Modifier.weight(1f))
                    .clip(pillShape)
                    .background(cardColor)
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
        } else if (visiblePlugins.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (embedded) Modifier.heightIn(min = 120.dp) else Modifier.weight(1f))
                    .clip(pillShape)
                    .background(cardColor)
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
            val groups = groupPlugins(visiblePlugins)
            if (embedded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groups.forEach { group ->
                        if (group.plugins.isEmpty()) return@forEach
                        PluginGroupTitle(stringResource(group.titleRes))
                        group.plugins.forEach { plugin ->
                            PluginCard(
                                vm = vm,
                                plugin = plugin,
                                containerColor = cardColor,
                            )
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(4.dp))
                val pluginListState = rememberLazyListState()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    LazyColumn(
                        state = pluginListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        groups.forEach { group ->
                            if (group.plugins.isEmpty()) return@forEach
                            item(key = "group_" + group.titleRes) {
                                PluginGroupTitle(stringResource(group.titleRes))
                            }
                            items(group.plugins, key = { it.id }) { plugin ->
                                PluginCard(
                                    vm = vm,
                                    plugin = plugin,
                                    containerColor = cardColor,
                                )
                            }
                        }
                    }
                    ReTopRightScrollIndicator(listState = pluginListState, topPadding = 4.dp, endPadding = 2.dp)
                }
            }
        }
    }

    // ---- 子对话框 (详情对话框先挂载, 确保权限/卸载/参数弹窗叠在其上方) ----
    val detailPlugin = vm.pluginDetailId?.let { id -> vm.installedPlugins.find { it.id == id } }
    if (detailPlugin != null) {
        PluginDetailDialog(vm, detailPlugin)
    }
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
    if (vm.pluginMarketOpen) {
        PluginMarketDialog(vm)
    }
}

/**
 * 紧凑无边框 Hero 操作卡: 莫兰迪柔光点缀 + 精炼统计条 + 统一 Theme.corners.card 按钮区
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginActionHeaderCard(
    totalCount: Int,
    enabledCount: Int,
    attentionCount: Int,
    showStats: Boolean,
    cardColor: Color,
    innerChipColor: Color,
    importBusy: Boolean,
    updateCount: Int,
    hasVisiblePlugins: Boolean,
    sandboxInfoExpanded: Boolean,
    onMarketClick: () -> Unit,
    onImportClick: () -> Unit,
    onLogClick: () -> Unit,
    onConsoleClick: () -> Unit,
    onEnableAll: () -> Unit,
    onDisableAll: () -> Unit,
    onToggleSandboxInfo: () -> Unit,
) {
    val colors = Theme.current
    val cardShape = RoundedCornerShape(Theme.corners.card)
    var moreMenuOpen by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(cardColor),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.accent.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(w * 0.90f, h * 0.20f),
                    radius = w * 0.55f,
                ),
                center = Offset(w * 0.90f, h * 0.20f),
                radius = w * 0.55f,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showStats) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    CompactStatItem(
                        value = totalCount.toString(),
                        label = stringResource(R.string.plugin_stat_installed),
                        valueColor = colors.text,
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(14.dp)
                            .background(colors.hairline),
                    )
                    CompactStatItem(
                        value = enabledCount.toString(),
                        label = stringResource(R.string.plugin_stat_enabled),
                        valueColor = colors.accent,
                    )
                    if (attentionCount > 0) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(14.dp)
                                .background(colors.hairline),
                        )
                        CompactStatItem(
                            value = attentionCount.toString(),
                            label = stringResource(R.string.plugin_stat_attention),
                            valueColor = colors.warning,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReTextButton(
                        text = if (updateCount > 0) {
                            stringResource(R.string.plugin_market_open_with_updates, updateCount)
                        } else {
                            stringResource(R.string.plugin_market_open)
                        },
                        onClick = onMarketClick,
                        primary = true,
                        fontSize = 13.sp,
                    )
                    ReTextButton(
                        text = if (importBusy) {
                            stringResource(R.string.plugin_import_busy)
                        } else {
                            stringResource(R.string.plugin_import)
                        },
                        onClick = onImportClick,
                        icon = R.drawable.ic_import,
                        textColor = colors.text,
                        containerColor = innerChipColor,
                        enabled = !importBusy,
                        fontSize = 13.sp,
                    )
                    ReTextButton(
                        text = stringResource(R.string.plugin_log),
                        onClick = onLogClick,
                        textColor = colors.text,
                        containerColor = innerChipColor,
                        fontSize = 13.sp,
                    )
                    ReTextButton(
                        text = stringResource(R.string.plugin_console),
                        onClick = onConsoleClick,
                        textColor = colors.text,
                        containerColor = innerChipColor,
                        fontSize = 13.sp,
                    )
                }

                Box {
                    val moreBg by animateColorAsState(
                        targetValue = if (moreMenuOpen) colors.accent.copy(alpha = 0.16f) else innerChipColor,
                        animationSpec = Motion.colorSpec(),
                        label = "heroMoreBg",
                    )
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(cardShape)
                            .background(moreBg)
                            .clickable { moreMenuOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.plugin_more_actions),
                            tint = if (moreMenuOpen) colors.accent else colors.icon,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    ReDropdownMenu(
                        expanded = moreMenuOpen,
                        onDismissRequest = { moreMenuOpen = false },
                    ) {
                        if (hasVisiblePlugins) {
                            ReDropdownMenuItem(
                                text = stringResource(R.string.plugin_manager_enable_all),
                                icon = R.drawable.ic_circle_check,
                                onClick = {
                                    moreMenuOpen = false
                                    onEnableAll()
                                },
                            )
                            ReDropdownMenuItem(
                                text = stringResource(R.string.plugin_manager_disable_all),
                                icon = Icons.Rounded.PowerOff,
                                onClick = {
                                    moreMenuOpen = false
                                    onDisableAll()
                                },
                            )
                            HorizontalDivider(
                                color = colors.hairline,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        ReDropdownMenuItem(
                            text = stringResource(R.string.plugin_sandbox_info_toggle),
                            icon = R.drawable.ic_info_circle,
                            selected = sandboxInfoExpanded,
                            onClick = {
                                moreMenuOpen = false
                                onToggleSandboxInfo()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStatItem(
    value: String,
    label: String,
    valueColor: Color,
) {
    val colors = Theme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = value,
            color = valueColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = label,
            color = colors.subText,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun PluginGroupTitle(title: String) {
    val colors = Theme.current
    Text(
        text = title,
        color = colors.accent,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 1.dp),
    )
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
        onDismissRequest = { vm.dismissPluginPermissionPrompt() },
        maxWidth = 380.dp,
        containerColor = colors.panel,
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
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi)
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                onClick = { vm.dismissPluginPermissionPrompt() },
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
        containerColor = colors.panel,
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
    val clipboard = LocalClipboardManager.current
    val log = vm.pluginLogText
    val dialogHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.72f).coerceAtMost(480.dp)
    ReDialogSurface(
        onDismissRequest = { vm.pluginLogOpen = false },
        maxWidth = 540.dp,
        containerColor = colors.panel,
        modifier = Modifier.height(dialogHeight),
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
                enabled = log.isNotBlank(),
                fontSize = 13.sp,
                textColor = colors.subText,
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi)
                .padding(12.dp),
        ) {
            if (log.isBlank()) {
                Text(
                    text = stringResource(R.string.plugin_log_empty),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
            } else {
                SelectionContainer {
                    Text(
                        text = log,
                        color = colors.subText,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReTextButton(
                text = stringResource(R.string.plugin_log_refresh),
                onClick = { vm.openPluginLog() },
                fontSize = 13.sp,
                textColor = colors.subText,
            )
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                text = stringResource(R.string.common_copy),
                onClick = {
                    if (log.isNotBlank()) {
                        clipboard.setText(AnnotatedString(log))
                        vm.showActionToast(R.string.plugin_copied)
                    }
                },
                enabled = log.isNotBlank(),
                fontSize = 13.sp,
                textColor = colors.subText,
            )
            Spacer(Modifier.weight(1f))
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
        PluginPermission.COLLAB_READ -> R.string.plugin_perm_collab_read
        PluginPermission.BRUSH_WRITE -> R.string.plugin_perm_brush_write
        PluginPermission.STYLUS_WRITE -> R.string.plugin_perm_stylus_write
        PluginPermission.MODEL_INFER -> R.string.plugin_perm_model_infer
        PluginPermission.FILE_IO -> R.string.plugin_perm_file_io
        PluginPermission.WORKSPACE -> R.string.plugin_perm_workspace
        PluginPermission.PLUGIN_BUS -> R.string.plugin_perm_plugin_bus
    }
)
