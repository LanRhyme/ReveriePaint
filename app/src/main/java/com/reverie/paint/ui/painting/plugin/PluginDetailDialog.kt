/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginDetailDialog.kt - 插件详情对话框 (外层 panel + 内层 panelHi 结构化卡片与列表行)
 */
package com.reverie.paint.ui.painting.plugin

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.Page
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.activePluginToolKey
import com.reverie.paint.core.beginPluginFilter
import com.reverie.paint.core.closePluginDetail
import com.reverie.paint.core.closePluginPanel
import com.reverie.paint.core.closePluginSettingsSurface
import com.reverie.paint.core.confirmPluginPermissions
import com.reverie.paint.core.dispatchPluginSettingsSurfaceAction
import com.reverie.paint.core.ensurePluginSettingsParams
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.importPluginBrushes
import com.reverie.paint.core.importPluginGradients
import com.reverie.paint.core.importPluginPalette
import com.reverie.paint.core.importPluginPatterns
import com.reverie.paint.core.openPluginDialog
import com.reverie.paint.core.openPluginFormDialog
import com.reverie.paint.core.openPluginPanel
import com.reverie.paint.core.openPluginPanelKeys
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginLocalizedText
import com.reverie.paint.core.pluginBrushImportBusy
import com.reverie.paint.core.pluginDetailReadme
import com.reverie.paint.core.pluginDetailReadmeLoading
import com.reverie.paint.core.pluginDialogKey
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginManagerOpen
import com.reverie.paint.core.pluginPanelKey
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginScriptEntry
import com.reverie.paint.core.pluginSettingsParams
import com.reverie.paint.core.pluginSettingsRevision
import com.reverie.paint.core.pluginSettingsSurfaces
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.pluginToolKey
import com.reverie.paint.core.refreshPluginSettingsSurface
import com.reverie.paint.core.requestUninstallPlugin
import com.reverie.paint.core.resetPluginSettingsParams
import com.reverie.paint.core.selectPluginToolKey
import com.reverie.paint.core.setPluginEnabled
import com.reverie.paint.core.updatePluginSettingsParam
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginManifest
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.LiquidSegmentedBar
import com.reverie.paint.ui.components.MarkdownView
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.home.settingGroupShape
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Theme
import androidx.compose.ui.res.pluralStringResource

private enum class PluginDetailTab(@param:StringRes val labelRes: Int) {
    OVERVIEW(R.string.plugin_detail_tab_overview),
    SETTINGS(R.string.plugin_detail_tab_settings),
    ACTIONS(R.string.plugin_detail_tab_actions),
    PERMISSIONS(R.string.plugin_detail_tab_permissions),
}

private fun hasAnyDetailActions(manifest: PluginManifest): Boolean = when (manifest.type) {
    PluginType.SCRIPT_JS -> true
    PluginType.RESOURCE_PACK -> manifest.palettePath != null ||
        manifest.gradientPath != null ||
        manifest.patternPath != null ||
        manifest.brushes.isNotEmpty() ||
        manifest.paramsPath != null
    PluginType.FILTER_SHADER, PluginType.PIXEL_WASM -> true
}

/**
 * 插件详情对话框: 外层 colors.panel + 内层 colors.panelHi 无边框结构化卡片
 */
@Composable
internal fun PluginDetailDialog(vm: PaintViewModel, plugin: InstalledPlugin) {
    val colors = Theme.current
    val localized = vm.pluginTexts[plugin.id]
    val manifest = plugin.manifest

    val tabs = remember(plugin.id, plugin.isBroken, manifest) {
        buildList {
            add(PluginDetailTab.OVERVIEW)
            if (!plugin.isBroken && manifest != null) {
                if (manifest.settings != null) add(PluginDetailTab.SETTINGS)
                if (hasAnyDetailActions(manifest)) add(PluginDetailTab.ACTIONS)
                if (manifest.permissions.isNotEmpty()) add(PluginDetailTab.PERMISSIONS)
            }
        }
    }
    var selectedTab by remember(plugin.id) { mutableStateOf(PluginDetailTab.OVERVIEW) }
    val activeTabIndex = tabs.indexOf(selectedTab).let { if (it >= 0) it else 0 }
    val activeTab = tabs[activeTabIndex]
    val pillShape = RoundedCornerShape(Theme.corners.card)
    val dialogHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.82f).coerceAtMost(560.dp)
    val bodyScroll = remember(plugin.id, activeTab) { ScrollState(0) }

    ReDialogSurface(
        onDismissRequest = { vm.closePluginDetail() },
        maxWidth = 560.dp,
        containerColor = colors.panel,
        modifier = Modifier.height(dialogHeight),
    ) {
        // ---- 固定头部 ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PluginIconTile(
                vm = vm,
                plugin = plugin,
                size = 48.dp,
                showDisabledBadge = false,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = localized?.name ?: plugin.displayName,
                        color = if (plugin.isBroken) colors.error else colors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (plugin.needsPermissionConfirm) {
                        PluginStatusPill(
                            text = stringResource(R.string.plugin_detail_status_pending),
                            tint = colors.warning,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                val subtitle = if (plugin.isBroken || manifest == null) {
                    stringResource(R.string.plugin_broken)
                } else {
                    val versionText = plugin.storedVersion.ifBlank { manifest.version }
                    val base = pluginTypeLabel(manifest.type) + " · " +
                        stringResource(R.string.plugin_version, versionText)
                    if (manifest.author.isNotBlank()) {
                        base + " · " + stringResource(R.string.plugin_author, manifest.author)
                    } else {
                        base
                    }
                }
                Text(
                    text = subtitle,
                    color = if (plugin.isBroken) colors.error else colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            ReSwitch(
                checked = plugin.enabled,
                onChecked = { vm.setPluginEnabled(plugin.id, it) },
                enabled = !plugin.isBroken,
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(pillShape)
                    .background(colors.panelHi)
                    .clickable { vm.closePluginDetail() },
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

        if (tabs.size > 1) {
            Spacer(Modifier.height(14.dp))
            LiquidSegmentedBar(
                count = tabs.size,
                selectedIndex = activeTabIndex,
                onSelect = { selectedTab = tabs[it] },
                trackColor = colors.panelHi,
                trackCornerRadius = Theme.corners.card,
                pillCornerRadius = Theme.corners.md,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp),
            ) { index, isActive ->
                Text(
                    text = stringResource(tabs[index].labelRes),
                    color = if (isActive) colors.onAccent else colors.subText,
                    fontSize = 12.5.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // ---- 滚动内容区 (固定弹窗高度下占满中间剩余空间并内部滚动) ----
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(bodyScroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (activeTab) {
                    PluginDetailTab.OVERVIEW -> OverviewTabContent(vm, plugin, manifest, localized)
                    PluginDetailTab.SETTINGS -> if (manifest != null) SettingsTabContent(vm, plugin, manifest, localized)
                    PluginDetailTab.ACTIONS -> if (manifest != null) ActionsTabContent(vm, plugin, manifest, localized)
                    PluginDetailTab.PERMISSIONS -> if (manifest != null) PermissionsTabContent(vm, plugin, manifest)
                }
            }
            ReTopRightScrollIndicator(scrollState = bodyScroll, topPadding = 4.dp, endPadding = 2.dp)
        }

        Spacer(Modifier.height(16.dp))

        // ---- 固定底栏 ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReTextButton(
                text = stringResource(R.string.plugin_uninstall),
                onClick = { vm.requestUninstallPlugin(plugin.id) },
                icon = R.drawable.ic_trash,
                textColor = colors.error,
                containerColor = colors.error.copy(alpha = 0.12f),
                fontSize = 13.sp,
            )
            ReTextButton(
                text = stringResource(R.string.close),
                onClick = { vm.closePluginDetail() },
                primary = true,
                fontSize = 14.sp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewTabContent(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    manifest: PluginManifest?,
    localized: PluginLocalizedText?,
) {
    val colors = Theme.current
    if (plugin.isBroken || manifest == null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.error.copy(alpha = 0.12f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_broken_hint),
                color = colors.text,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            plugin.loadError?.let { err ->
                Text(
                    text = stringResource(R.string.plugin_detail_broken_code, err.name),
                    color = colors.error,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        return
    }

    val description = localized?.description ?: manifest.description
    if (description.isNotBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                text = description,
                color = colors.text.copy(alpha = 0.9f),
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }

    // Markdown 文档渲染区 (manifest.readme / i18n.<locale>.readme)
    if (vm.pluginDetailReadmeLoading) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi)
                .padding(16.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_doc_loading),
                color = colors.subText,
                fontSize = 12.sp,
            )
        }
    } else if (!vm.pluginDetailReadme.isNullOrBlank()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.plugin_detail_docs_title),
                color = colors.subText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 4.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(colors.panelHi)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                MarkdownView(
                    markdown = vm.pluginDetailReadme!!,
                    modifier = Modifier.fillMaxWidth(),
                    allowedLinkSchemes = setOf("http", "https"),
                )
            }
        }
    }

    // 元信息卡
    val compatText = if (manifest.maxAppVersion != null) {
        stringResource(R.string.plugin_app_version_range, manifest.minAppVersion, manifest.maxAppVersion)
    } else {
        stringResource(R.string.plugin_min_app_version, manifest.minAppVersion)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        DetailMetaRow(
            label = stringResource(R.string.plugin_detail_id),
            value = plugin.id,
            monospace = true,
        )
        DetailMetaRow(
            label = stringResource(R.string.plugin_detail_compatibility),
            value = compatText,
        )
        if (manifest.homeWidgets.isNotEmpty()) {
            DetailMetaRow(
                label = stringResource(R.string.plugin_detail_home_widgets),
                value = manifest.homeWidgets.joinToString(", ") { widget ->
                    localized?.homeWidgetNames?.get(widget.id) ?: widget.name
                },
            )
        }
        if (manifest.category.isNotBlank()) {
            DetailMetaRow(
                label = stringResource(R.string.plugin_detail_category),
                value = manifest.category,
            )
        }
        if (manifest.license.isNotBlank()) {
            DetailMetaRow(
                label = stringResource(R.string.plugin_detail_license),
                value = manifest.license,
            )
        }
        if (manifest.homepage.isNotBlank()) {
            val uriHandler = LocalUriHandler.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.plugin_detail_homepage_label),
                    color = colors.subText,
                    fontSize = 12.sp,
                    modifier = Modifier.width(84.dp),
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(Theme.corners.xs))
                        .noRippleClickable {
                            runCatching { uriHandler.openUri(manifest.homepage) }
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = manifest.homepage,
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        textDecoration = TextDecoration.Underline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_external_link),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
        if (manifest.tags.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.plugin_detail_tags),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    manifest.tags.forEach { tag ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(Theme.corners.xs))
                                .background(colors.panel)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = tag,
                                color = colors.subText,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetaRow(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    val colors = Theme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = colors.subText,
            fontSize = 12.sp,
            modifier = Modifier.width(84.dp),
        )
        Text(
            text = value,
            color = colors.text,
            fontSize = 12.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f),
        )
    }
}

private data class DetailActionRowSpec(
    val title: String,
    val subtitle: String? = null,
    val shortcut: String? = null,
    val buttonText: String,
    val primary: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionsTabContent(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    manifest: PluginManifest,
    localized: PluginLocalizedText?,
) {
    val colors = Theme.current

    if (plugin.needsPermissionConfirm) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.warning.copy(alpha = 0.14f))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_detail_pending_hint),
                color = colors.text,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = stringResource(R.string.plugin_permission_allow),
                onClick = { vm.confirmPluginPermissions(plugin.id) },
                primary = true,
                fontSize = 12.sp,
            )
        }
    } else if (!plugin.enabled) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_detail_enable_hint),
                color = colors.subText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = stringResource(R.string.plugin_detail_enable_now),
                onClick = { vm.setPluginEnabled(plugin.id, true) },
                primary = true,
                fontSize = 12.sp,
            )
        }
    }

    // 整理为结构化列表行 (对齐设置连体卡片, 告别散乱胶囊按钮)
    val runLabel = if (vm.pluginScriptBusy) {
        stringResource(R.string.plugin_script_running)
    } else {
        stringResource(R.string.plugin_script_run)
    }
    val openLabel = stringResource(R.string.plugin_action_open)
    val mainScriptTitle = stringResource(R.string.plugin_script_main_entry)
    val paletteTitle = stringResource(R.string.plugin_palette_import)
    val gradientTitle = stringResource(R.string.plugin_gradient_import)
    val patternTitle = stringResource(R.string.plugin_pattern_import)
    val brushTitle = if (vm.pluginBrushImportBusy) {
        stringResource(R.string.plugin_brush_import_busy)
    } else {
        stringResource(R.string.plugin_brush_import)
    }
    val paramsTitle = stringResource(R.string.plugin_open_params)
    val filterRunLabel = stringResource(R.string.plugin_detail_filter_run)
    val canvasRequiredHint = stringResource(R.string.plugin_detail_canvas_required)
    val toolSelectLabel = stringResource(R.string.plugin_detail_tool_select)
    val toolActiveLabel = stringResource(R.string.plugin_detail_tool_active)
    val closeLabel = stringResource(R.string.close)
    val inPainting = vm.currentPage == Page.PAINTING
    val canvasReady = inPainting && vm.currentLayerIndex >= 0
    val filterLaunchEnabled = plugin.enabled &&
        canvasReady &&
        vm.pluginFilterSession == null &&
        !vm.isFilterAdjustActive

    val actionRows = buildList {
        if (manifest.type == PluginType.FILTER_SHADER || manifest.type == PluginType.PIXEL_WASM) {
            add(
                DetailActionRowSpec(
                    title = filterRunLabel,
                    subtitle = if (!canvasReady) canvasRequiredHint else null,
                    buttonText = filterRunLabel,
                    primary = filterLaunchEnabled,
                    enabled = filterLaunchEnabled,
                    onClick = {
                        vm.beginPluginFilter(plugin.id, intArrayOf(vm.currentLayerIndex))
                        vm.closePluginDetail()
                        vm.pluginManagerOpen = false
                    },
                )
            )
        }
        if (manifest.type == PluginType.SCRIPT_JS) {
            add(
                DetailActionRowSpec(
                    title = mainScriptTitle,
                    buttonText = runLabel,
                    primary = plugin.enabled,
                    enabled = plugin.enabled && !vm.pluginScriptBusy,
                    onClick = {
                        vm.pluginScriptEntry = null
                        vm.executePluginScript(plugin.id)
                    },
                )
            )
            manifest.actions.forEach { action ->
                val actionName = localized?.actionNames?.get(action.id) ?: action.name
                add(
                    DetailActionRowSpec(
                        title = actionName,
                        subtitle = action.description.takeIf { it.isNotBlank() },
                        shortcut = action.shortcut,
                        buttonText = runLabel,
                        enabled = plugin.enabled && !vm.pluginScriptBusy,
                        onClick = {
                            vm.pluginScriptEntry = action.entry
                            vm.executePluginScript(plugin.id)
                        },
                    )
                )
            }
        }
        if (manifest.type == PluginType.RESOURCE_PACK) {
            if (manifest.palettePath != null) {
                add(
                    DetailActionRowSpec(
                        title = paletteTitle,
                        buttonText = openLabel,
                        enabled = plugin.enabled,
                        onClick = { vm.importPluginPalette(plugin.id) },
                    )
                )
            }
            if (manifest.gradientPath != null) {
                add(
                    DetailActionRowSpec(
                        title = gradientTitle,
                        buttonText = openLabel,
                        enabled = plugin.enabled,
                        onClick = { vm.importPluginGradients(plugin.id) },
                    )
                )
            }
            if (manifest.patternPath != null) {
                add(
                    DetailActionRowSpec(
                        title = patternTitle,
                        buttonText = openLabel,
                        enabled = plugin.enabled,
                        onClick = { vm.importPluginPatterns(plugin.id) },
                    )
                )
            }
            if (manifest.brushes.isNotEmpty()) {
                add(
                    DetailActionRowSpec(
                        title = brushTitle,
                        buttonText = openLabel,
                        enabled = plugin.enabled && !vm.pluginBrushImportBusy,
                        onClick = { vm.importPluginBrushes(plugin.id) },
                    )
                )
            }
        }
        manifest.dialogs.forEach { dialog ->
            val dialogName = localized?.dialogNames?.get(dialog.id) ?: dialog.name
            add(
                DetailActionRowSpec(
                    title = dialogName,
                    subtitle = dialog.description.takeIf { it.isNotBlank() },
                    shortcut = dialog.shortcut,
                    buttonText = openLabel,
                    enabled = plugin.enabled,
                    onClick = { vm.openPluginDialog(pluginDialogKey(plugin.id, dialog.id)) },
                )
            )
        }
        if (manifest.paramsPath != null) {
            add(
                DetailActionRowSpec(
                    title = paramsTitle,
                    buttonText = openLabel,
                    enabled = plugin.enabled,
                    onClick = { vm.openPluginFormDialog(plugin.id) },
                )
            )
        }
    }

    if (actionRows.isNotEmpty()) {
        DetailActionGroup(actionRows)
    }

    if (manifest.tools.isNotEmpty()) {
        val toolRows = manifest.tools.map { tool ->
            val toolKey = pluginToolKey(plugin.id, tool.id)
            val isActive = vm.activePluginToolKey == toolKey && vm.currentToolId == Tool.PLUGIN.id
            DetailActionRowSpec(
                title = localized?.toolNames?.get(tool.id) ?: tool.name,
                subtitle = tool.description.takeIf { it.isNotBlank() }
                    ?: if (!inPainting) canvasRequiredHint else null,
                shortcut = tool.shortcut,
                buttonText = if (isActive) toolActiveLabel else toolSelectLabel,
                primary = isActive,
                enabled = plugin.enabled && inPainting,
                onClick = {
                    vm.selectPluginToolKey(toolKey)
                    if (!isActive) {
                        vm.closePluginDetail()
                        vm.pluginManagerOpen = false
                    }
                },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.plugin_detail_tools_summary, manifest.tools.size),
                color = colors.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 4.dp),
            )
            DetailActionGroup(toolRows)
        }
    }

    if (manifest.panels.isNotEmpty()) {
        val panelRows = manifest.panels.map { panel ->
            val panelKey = pluginPanelKey(plugin.id, panel.id)
            val isOpen = panelKey in vm.openPluginPanelKeys
            DetailActionRowSpec(
                title = localized?.panelNames?.get(panel.id) ?: panel.name,
                subtitle = panel.description.takeIf { it.isNotBlank() }
                    ?: if (!inPainting) canvasRequiredHint else null,
                shortcut = panel.shortcut,
                buttonText = if (isOpen) closeLabel else openLabel,
                primary = isOpen,
                enabled = plugin.enabled && inPainting,
                onClick = {
                    if (isOpen) {
                        vm.closePluginPanel(panelKey)
                    } else {
                        vm.openPluginPanel(panelKey)
                        vm.closePluginDetail()
                        vm.pluginManagerOpen = false
                    }
                },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.plugin_detail_panels_summary, manifest.panels.size),
                color = colors.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 4.dp),
            )
            DetailActionGroup(panelRows)
        }
    }
}

@Composable
private fun DetailActionGroup(rows: List<DetailActionRowSpec>) {
    val colors = Theme.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        rows.forEachIndexed { index, spec ->
            val rowShape = settingGroupShape(
                index = index,
                total = rows.size,
                radius = Theme.corners.md,
                smallRadius = Theme.corners.xs,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(rowShape)
                    .background(colors.panelHi)
                    .clickable(enabled = spec.enabled, onClick = spec.onClick)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = spec.title,
                            color = if (spec.enabled) colors.text else colors.subText,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!spec.shortcut.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Theme.corners.xs))
                                    .background(colors.panel)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = spec.shortcut,
                                    color = colors.subText,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                    if (!spec.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = spec.subtitle,
                            color = colors.subText,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ReTextButton(
                    text = spec.buttonText,
                    onClick = spec.onClick,
                    primary = spec.primary,
                    enabled = spec.enabled,
                    containerColor = if (spec.primary) null else colors.panel,
                    textColor = if (spec.primary) colors.onAccent else colors.accent,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun PermissionsTabContent(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    manifest: PluginManifest,
) {
    val colors = Theme.current
    val highRiskCount = manifest.highRiskPermissions.size

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = pluralStringResource(R.plurals.plugin_manager_perm_count, manifest.permissions.size, manifest.permissions.size),
            color = colors.subText,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (highRiskCount > 0) {
            PluginStatusPill(
                text = stringResource(R.string.plugin_manager_perm_highrisk, highRiskCount),
                tint = colors.warning,
            )
        }
    }

    if (plugin.needsPermissionConfirm) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.warning.copy(alpha = 0.14f))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_detail_pending_hint),
                color = colors.text,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = stringResource(R.string.plugin_permission_allow),
                onClick = { vm.confirmPluginPermissions(plugin.id) },
                primary = true,
                fontSize = 12.sp,
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        manifest.permissions.forEach { perm ->
            PermissionRow(perm, granted = perm in plugin.granted)
        }
    }
}

@Composable
private fun SettingsTabContent(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    manifest: PluginManifest,
    localized: PluginLocalizedText?,
) {
    val colors = Theme.current
    val settingsDef = manifest.settings ?: return

    if (!plugin.enabled) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_settings_enable_first),
                color = colors.subText,
                fontSize = 12.5.sp,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = stringResource(R.string.plugin_detail_enable_now),
                onClick = { vm.setPluginEnabled(plugin.id, true) },
                primary = true,
                fontSize = 12.sp,
            )
        }
        return
    }

    if (plugin.needsPermissionConfirm) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.warning.copy(alpha = 0.14f))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.plugin_detail_pending_hint),
                color = colors.text,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            ReTextButton(
                text = stringResource(R.string.plugin_permission_allow),
                onClick = { vm.confirmPluginPermissions(plugin.id) },
                primary = true,
                fontSize = 12.sp,
            )
        }
        return
    }

    when {
        settingsDef.htmlPath != null -> {
            val h = (settingsDef.height ?: 320).coerceIn(140, 480)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(h.dp)
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(colors.panelHi),
            ) {
                PluginWebViewHost(
                    vm = vm,
                    plugin = plugin,
                    htmlPath = settingsDef.htmlPath,
                    modifier = Modifier.fillMaxWidth().height(h.dp),
                )
            }
        }

        settingsDef.paramsPath != null -> {
            LaunchedEffect(plugin.id, vm.pluginSettingsRevision) {
                vm.ensurePluginSettingsParams(plugin.id, forceReload = true)
            }
            var colorPickerKey by remember(plugin.id) { mutableStateOf<String?>(null) }
            val state = vm.pluginSettingsParams[plugin.id]

            if (state == null) {
                PluginSurfaceLoadingState(
                    fontSize = 12.5.sp,
                    onRetry = { vm.ensurePluginSettingsParams(plugin.id, forceReload = true) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (state.schema.params.isEmpty()) {
                Text(
                    text = stringResource(R.string.plugin_settings_empty),
                    color = colors.subText,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(4.dp),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.plugin_settings_reset),
                        onClick = { vm.resetPluginSettingsParams(plugin.id) },
                        fontSize = 12.sp,
                    )
                }
                PluginParamControlList(
                    vm = vm,
                    schema = state.schema,
                    values = state.values,
                    paramLabels = localized?.paramLabels,
                    optionLabels = localized?.optionLabels,
                    onPickColor = { colorPickerKey = it },
                    onValueChange = { k, v -> vm.updatePluginSettingsParam(plugin.id, k, v) },
                    modifier = Modifier.fillMaxWidth(),
                )
                val targetKey = colorPickerKey
                if (targetKey != null) {
                    val def = state.schema.byKey[targetKey] as? PluginParamDef.Color
                    if (def != null) {
                        val current = (state.values[targetKey] as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
                        FullColorPickerDialog(
                            vm = vm,
                            title = localized?.paramLabels?.get(def.key) ?: def.label,
                            initialColor = Color(current),
                            onColorSelected = { c ->
                                vm.updatePluginSettingsParam(plugin.id, targetKey, PluginParamValue.ColorVal(c.toArgb()))
                            },
                            onDismiss = { colorPickerKey = null },
                            allowShadingSphere = false,
                        )
                    } else {
                        colorPickerKey = null
                    }
                }
            }
        }

        settingsDef.entry != null -> {
            LaunchedEffect(plugin.id, vm.pluginSettingsRevision) {
                vm.refreshPluginSettingsSurface(plugin.id)
            }
            DisposableEffect(plugin.id) {
                onDispose { vm.closePluginSettingsSurface(plugin.id) }
            }
            val surface = vm.pluginSettingsSurfaces[plugin.id]
            val tree = surface?.tree
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(colors.panelHi)
                    .padding(12.dp),
            ) {
                when {
                    surface?.error != null -> PluginSurfaceErrorState(
                        error = surface.error,
                        fontSize = 12.sp,
                        onRetry = { vm.refreshPluginSettingsSurface(plugin.id) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    tree == null -> PluginSurfaceLoadingState(
                        fontSize = 12.sp,
                        onRetry = { vm.refreshPluginSettingsSurface(plugin.id) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    else -> PluginWidgetTreeView(
                        tree = tree,
                        enabled = !vm.pluginScriptBusy,
                        onAction = { id, value ->
                            vm.dispatchPluginSettingsSurfaceAction(plugin.id, id, value)
                        },
                        vm = vm,
                        pluginId = plugin.id,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
