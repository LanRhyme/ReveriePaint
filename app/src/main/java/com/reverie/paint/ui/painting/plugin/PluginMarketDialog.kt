/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginMarketDialog.kt - 插件市场弹窗: 目录检索、类型筛选、自定义源配置、README 预览与两段式安全下载安装
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.cancelMarketDownload
import com.reverie.paint.core.confirmInstallMarketPlugin
import com.reverie.paint.core.currentAppLocaleTag
import com.reverie.paint.core.currentAppVersionForPlugins
import com.reverie.paint.core.dismissMarketInstallPrompt
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.loadMarketImage
import com.reverie.paint.core.plugin.PluginMarketRepository
import com.reverie.paint.core.pluginImportBusy
import com.reverie.paint.core.pluginMarketCatalog
import com.reverie.paint.core.pluginMarketConfirmReadme
import com.reverie.paint.core.pluginMarketConfirmReadmeLoading
import com.reverie.paint.core.pluginMarketDownloadBytes
import com.reverie.paint.core.pluginMarketDownloadTotalBytes
import com.reverie.paint.core.pluginMarketDownloadingId
import com.reverie.paint.core.pluginMarketError
import com.reverie.paint.core.pluginMarketImages
import com.reverie.paint.core.pluginMarketInstallPrompt
import com.reverie.paint.core.pluginMarketLoading
import com.reverie.paint.core.pluginMarketOpen
import com.reverie.paint.core.pluginMarketSourceUrl
import com.reverie.paint.core.refreshPluginMarket
import com.reverie.paint.core.requestInstallMarketPlugin
import com.reverie.paint.core.setPluginMarketSourceUrl
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.plugin.MarketPluginEntry
import com.reverie.paint.model.plugin.PluginMarketParser
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.studio.home.PermissionRow
import com.reverie.paint.studio.home.PluginStatusPill
import com.reverie.paint.ui.components.MarkdownView
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoCircularProgressIndicator
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoLinearProgressIndicator
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator

@Composable
internal fun PluginMarketDialog(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val uriHandler = LocalUriHandler.current
    val localeTag = vm.currentAppLocaleTag()
    val appVersion = vm.currentAppVersionForPlugins()
    val dialogHeight = (LocalWindowInfo.current.containerDpSize.height * 0.86f).coerceAtMost(660.dp)

    var query by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<PluginType?>(null) }
    var updatableOnly by remember { mutableStateOf(false) }
    var sourceDialogOpen by remember { mutableStateOf(false) }

    val installedById = remember(vm.installedPlugins) {
        vm.installedPlugins.associateBy { it.id }
    }
    val catalog = vm.pluginMarketCatalog
    val allEntries = catalog?.plugins.orEmpty()
    val updatableCount = remember(allEntries, installedById) {
        allEntries.count { entry ->
            val inst = installedById[entry.id]
            inst != null && entry.hasUpdateFor(inst.storedVersion)
        }
    }
    val visibleEntries = remember(allEntries, query, selectedType, updatableOnly, installedById, localeTag) {
        val base = PluginMarketParser.filterAndSort(allEntries, query, selectedType, localeTag)
        if (!updatableOnly) base
        else base.filter { entry ->
            val inst = installedById[entry.id]
            inst != null && entry.hasUpdateFor(inst.storedVersion)
        }
    }

    RevoDialogSurface(
        onDismissRequest = { vm.pluginMarketOpen = false },
        maxWidth = 600.dp,
        containerColor = colors.panel,
        modifier = Modifier.height(dialogHeight),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ---- 顶部标题栏 + 贡献/源设置/刷新/关闭 ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(PaintCornerShape(RevoTheme.corners.md))
                        .background(colors.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Storefront,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.plugin_market_title),
                        color = colors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (catalog != null && catalog.name.isNotBlank()) {
                            "${catalog.name} · ${allEntries.size}"
                        } else {
                            stringResource(R.string.plugin_market_subtitle)
                        },
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MarketSquareAction(
                    desc = stringResource(R.string.plugin_market_contribute),
                    onClick = {
                        runCatching { uriHandler.openUri(PluginMarketRepository.OFFICIAL_CONTRIBUTING_URL) }
                    },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_external_link),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                MarketSquareAction(
                    desc = stringResource(R.string.plugin_market_source_title),
                    onClick = { sourceDialogOpen = true },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = colors.icon,
                        modifier = Modifier.size(17.dp),
                    )
                }
                MarketSquareAction(
                    desc = stringResource(R.string.plugin_market_refresh),
                    enabled = !vm.pluginMarketLoading,
                    onClick = { vm.refreshPluginMarket() },
                ) {
                    if (vm.pluginMarketLoading) {
                        RevoCircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = colors.accent,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            tint = colors.icon,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                MarketSquareAction(
                    desc = stringResource(R.string.common_close),
                    onClick = { vm.pluginMarketOpen = false },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = colors.icon,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 搜索与类型筛选栏 ----
            RevoSearchBar(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.plugin_market_search_hint),
                clearDescription = stringResource(R.string.clear),
                modifier = Modifier.fillMaxWidth().height(38.dp),
            )

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoChip(
                    text = stringResource(R.string.plugin_filter_all),
                    selected = selectedType == null && !updatableOnly,
                    onClick = {
                        selectedType = null
                        updatableOnly = false
                    },
                )
                if (updatableCount > 0) {
                    RevoChip(
                        text = stringResource(R.string.plugin_market_filter_updates, updatableCount),
                        selected = updatableOnly,
                        onClick = { updatableOnly = !updatableOnly },
                    )
                }
                PluginType.entries.forEach { type ->
                    RevoChip(
                        text = pluginTypeLabel(type),
                        selected = selectedType == type,
                        onClick = {
                            selectedType = if (selectedType == type) null else type
                        },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // ---- 内容区 ----
            when {
                vm.pluginMarketLoading && catalog == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RevoCircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                color = colors.accent,
                            )
                            Text(
                                text = stringResource(R.string.plugin_market_loading),
                                color = colors.subText,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                vm.pluginMarketError != null && catalog == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(PaintCornerShape(RevoTheme.corners.card))
                            .background(colors.panelHi)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.plugin_market_load_failed,
                                    vm.pluginMarketError.orEmpty(),
                                ),
                                color = colors.error,
                                fontSize = 13.sp,
                            )
                            RevoTextButton(onClick = { vm.refreshPluginMarket() }, primary = true) {
                                Text(stringResource(R.string.plugin_market_retry), fontSize = 13.sp)
                            }
                        }
                    }
                }
                allEntries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(PaintCornerShape(RevoTheme.corners.card))
                            .background(colors.panelHi)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.plugin_market_empty),
                            color = colors.subText,
                            fontSize = 13.sp,
                        )
                    }
                }
                visibleEntries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(PaintCornerShape(RevoTheme.corners.card))
                            .background(colors.panelHi)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.plugin_manager_no_match),
                            color = colors.subText,
                            fontSize = 13.sp,
                        )
                    }
                }
                else -> {
                    val listState = rememberLazyListState()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(visibleEntries, key = { it.id }) { entry ->
                                val installed = installedById[entry.id]
                                MarketPluginCard(
                                    vm = vm,
                                    entry = entry,
                                    installedVersion = installed?.storedVersion,
                                    isInstalled = installed != null,
                                    isCompatible = entry.isCompatibleWith(appVersion),
                                    localeTag = localeTag,
                                )
                            }
                        }
                        RevoTopRightScrollIndicator(listState = listState, topPadding = 4.dp, endPadding = 2.dp)
                    }
                }
            }
        }
    }

    // ---- 子弹窗: 安装确认与详情预览 ----
    vm.pluginMarketInstallPrompt?.let { entry ->
        val installed = installedById[entry.id]
        PluginMarketInstallConfirmDialog(
            vm = vm,
            entry = entry,
            isInstalled = installed != null,
            isUpdate = installed != null && entry.hasUpdateFor(installed.storedVersion),
            isCompatible = entry.isCompatibleWith(appVersion),
            localeTag = localeTag,
        )
    }

    // ---- 子弹窗: 市场源 URL 设置 ----
    if (sourceDialogOpen) {
        PluginMarketSourceDialog(
            vm = vm,
            onDismiss = { sourceDialogOpen = false },
        )
    }
}

@Composable
private fun MarketSquareAction(
    desc: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    RevoIconButton(
        description = desc,
        onClick = onClick,
        enabled = enabled,
        size = 34.dp,
        modifier = Modifier.background(RevoTheme.colors.panelHi, PaintCornerShape(RevoTheme.corners.card)),
    ) { _, _ -> content() }
}

@Composable
private fun MarketPluginCard(
    vm: PaintViewModel,
    entry: MarketPluginEntry,
    installedVersion: String?,
    isInstalled: Boolean,
    isCompatible: Boolean,
    localeTag: String,
) {
    val colors = RevoTheme.colors
    val cardShape = PaintCornerShape(RevoTheme.corners.card)
    val hasUpdate = installedVersion != null && entry.hasUpdateFor(installedVersion)
    val isDownloading = vm.pluginMarketDownloadingId == entry.id
    val displayName = entry.localizedName(localeTag)
    val displayDesc = entry.localizedDescription(localeTag)
    val typeTint = entry.type?.let { pluginTypeTint(it) } ?: colors.accent

    LaunchedEffect(entry.iconUrl) { vm.loadMarketImage(entry.iconUrl) }
    val iconBmp = entry.iconUrl?.let { vm.pluginMarketImages[it] }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.panelHi)
            .clickable { vm.requestInstallMarketPlugin(entry) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(PaintCornerShape(RevoTheme.corners.md))
                    .background(typeTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (iconBmp != null && !iconBmp.isRecycled) {
                    val isMono = remember(iconBmp) { isMonochromeTemplateBitmap(iconBmp) }
                    PluginBitmapIcon(
                        bitmap = iconBmp,
                        contentDescription = null,
                        tint = typeTint,
                        modifier = if (isMono) {
                            Modifier.size(21.dp)
                        } else {
                            Modifier
                                .size(38.dp)
                                .clip(PaintCornerShape(RevoTheme.corners.md))
                        },
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_plugin),
                        contentDescription = null,
                        tint = typeTint,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = displayName,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    when {
                        !isCompatible -> PluginStatusPill(
                            text = stringResource(R.string.plugin_market_incompatible),
                            tint = colors.error,
                        )
                        hasUpdate -> PluginStatusPill(
                            text = stringResource(R.string.plugin_market_update_badge, entry.version),
                            tint = colors.warning,
                        )
                        isInstalled -> PluginStatusPill(
                            text = stringResource(R.string.plugin_market_installed),
                            tint = colors.accentHi,
                        )
                        else -> entry.type?.let { type ->
                            PluginStatusPill(
                                text = pluginTypeLabel(type),
                                tint = typeTint,
                            )
                        }
                    }
                }

                val metaText = if (!isCompatible) {
                    stringResource(R.string.plugin_market_requires_app, entry.minAppVersion)
                } else {
                    buildList {
                        add(stringResource(R.string.plugin_version, entry.version))
                        if (entry.author.isNotBlank()) add(entry.author)
                        if (entry.license.isNotBlank()) add(entry.license)
                    }.joinToString(" · ")
                }
                Text(
                    text = metaText,
                    color = if (isCompatible) colors.subText else colors.error,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (displayDesc.isNotBlank()) {
                    Text(
                        text = displayDesc,
                        color = colors.subText.copy(alpha = 0.78f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when {
                isDownloading -> {
                    val total = vm.pluginMarketDownloadTotalBytes
                    val downloaded = vm.pluginMarketDownloadBytes
                    val pctText = if (total > 0L) {
                        val pct = ((downloaded * 100L) / total).coerceIn(0L, 100L)
                        stringResource(R.string.plugin_market_cancel_pct, pct.toInt())
                    } else {
                        stringResource(R.string.cancel)
                    }
                    RevoTextButton(
                        onClick = { vm.cancelMarketDownload() },
                        containerColor = colors.error.copy(alpha = 0.14f),
                        contentColor = colors.error,
                    ) {
                        Text(pctText, fontSize = 11.5.sp)
                    }
                }
                !isCompatible -> {
                    RevoTextButton(
                        onClick = {},
                        enabled = false,
                        containerColor = colors.panel,
                        contentColor = colors.subText,
                    ) {
                        Text(stringResource(R.string.plugin_market_incompatible), fontSize = 11.5.sp)
                    }
                }
                hasUpdate -> {
                    RevoTextButton(
                        onClick = { vm.requestInstallMarketPlugin(entry) },
                        primary = true,
                        enabled = !vm.pluginImportBusy && vm.pluginMarketDownloadingId == null,
                    ) {
                        Text(stringResource(R.string.plugin_market_update_confirm), fontSize = 11.5.sp)
                    }
                }
                isInstalled -> {
                    RevoTextButton(
                        onClick = { vm.requestInstallMarketPlugin(entry) },
                        containerColor = colors.panel,
                        contentColor = colors.subText,
                    ) {
                        Text(stringResource(R.string.plugin_market_installed), fontSize = 11.5.sp)
                    }
                }
                else -> {
                    RevoTextButton(
                        onClick = { vm.requestInstallMarketPlugin(entry) },
                        primary = true,
                        enabled = !vm.pluginImportBusy && vm.pluginMarketDownloadingId == null,
                    ) {
                        Text(stringResource(R.string.plugin_market_install), fontSize = 11.5.sp)
                    }
                }
            }
        }

        if (isDownloading) {
            val total = vm.pluginMarketDownloadTotalBytes
            val downloaded = vm.pluginMarketDownloadBytes
            RevoLinearProgressIndicator(
                progress = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null,
                modifier = Modifier.fillMaxWidth().height(3.dp),
                trackColor = colors.hairline,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginMarketInstallConfirmDialog(
    vm: PaintViewModel,
    entry: MarketPluginEntry,
    isInstalled: Boolean,
    isUpdate: Boolean,
    isCompatible: Boolean,
    localeTag: String,
) {
    val colors = RevoTheme.colors
    val uriHandler = LocalUriHandler.current
    val displayName = entry.localizedName(localeTag)
    val hasHighRisk = entry.highRiskPermissions.isNotEmpty()
    val dialogHeight = (LocalWindowInfo.current.containerDpSize.height * 0.80f).coerceAtMost(580.dp)

    LaunchedEffect(entry.previewUrl) { vm.loadMarketImage(entry.previewUrl) }
    val previewBmp = entry.previewUrl?.let { vm.pluginMarketImages[it] }

    RevoDialogSurface(
        onDismissRequest = { vm.dismissMarketInstallPrompt() },
        maxWidth = 500.dp,
        containerColor = colors.panel,
        modifier = Modifier.heightIn(max = dialogHeight),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = if (hasHighRisk) colors.warning else colors.accent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(
                        if (isUpdate) R.string.plugin_market_confirm_update_title
                        else R.string.plugin_market_confirm_install_title,
                        displayName,
                        entry.version,
                    ),
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (previewBmp != null) {
                    Image(
                        bitmap = previewBmp.asImageBitmap(),
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .heightIn(max = 160.dp)
                            .clip(PaintCornerShape(RevoTheme.corners.card)),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PaintCornerShape(RevoTheme.corners.card))
                        .background(colors.panelHi)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val infoLine = buildList {
                        entry.type?.let { add(pluginTypeLabel(it)) }
                        if (entry.author.isNotBlank()) add(stringResource(R.string.plugin_author, entry.author))
                        if (entry.license.isNotBlank()) add(entry.license)
                    }.joinToString(" · ")
                    if (infoLine.isNotBlank()) {
                        Text(text = infoLine, color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(
                        text = entry.id,
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                    if (entry.tags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            entry.tags.forEach { tag ->
                                PluginStatusPill(text = "#$tag", tint = colors.subText)
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.plugin_market_confirm_source, entry.downloadUrl),
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                    Text(
                        text = stringResource(R.string.plugin_market_confirm_trust_notice),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PaintCornerShape(RevoTheme.corners.card))
                        .background(
                            if (hasHighRisk) colors.warning.copy(alpha = 0.10f) else colors.panelHi,
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plugin_market_confirm_permissions_title),
                        color = if (hasHighRisk) colors.warning else colors.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (entry.permissions.isEmpty()) {
                        Text(
                            text = stringResource(R.string.plugin_market_no_permissions),
                            color = colors.subText,
                            fontSize = 12.sp,
                        )
                    } else {
                        entry.permissions.forEach { perm ->
                            PermissionRow(perm = perm, granted = false)
                        }
                    }
                }

                if (vm.pluginMarketConfirmReadmeLoading || !vm.pluginMarketConfirmReadme.isNullOrBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PaintCornerShape(RevoTheme.corners.card))
                            .background(colors.panelHi)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.plugin_detail_docs_title),
                            color = colors.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        HorizontalDivider(color = colors.hairline)
                        if (vm.pluginMarketConfirmReadmeLoading) {
                            Text(
                                text = stringResource(R.string.plugin_doc_loading),
                                color = colors.subText,
                                fontSize = 12.sp,
                            )
                        } else {
                            MarkdownView(
                                markdown = vm.pluginMarketConfirmReadme.orEmpty(),
                                allowedLinkSchemes = setOf("https", "http"),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val linkUrl = entry.homepage.ifBlank { entry.repository }
                if (linkUrl.isNotBlank()) {
                    RevoTextButton(
                        onClick = { runCatching { uriHandler.openUri(linkUrl) } },
                        contentColor = colors.subText,
                    ) {
                        Text(stringResource(R.string.plugin_detail_homepage_label), fontSize = 12.5.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                RevoTextButton(
                    onClick = { vm.dismissMarketInstallPrompt() },
                    contentColor = colors.subText,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 13.sp)
                }
                if (isCompatible && (!isInstalled || isUpdate)) {
                    Spacer(Modifier.width(8.dp))
                    RevoTextButton(
                        onClick = { vm.confirmInstallMarketPlugin(entry) },
                        primary = true,
                    ) {
                        Text(
                            stringResource(
                                if (isUpdate) R.string.plugin_market_update_confirm
                                else R.string.plugin_market_install,
                            ),
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginMarketSourceDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    var input by remember(vm.pluginMarketSourceUrl) { mutableStateOf(vm.pluginMarketSourceUrl) }
    val invalidMsg = stringResource(R.string.plugin_market_source_invalid)

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 460.dp,
        containerColor = colors.panel,
    ) {
        Text(
            text = stringResource(R.string.plugin_market_source_title),
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.plugin_market_source_desc),
            color = colors.subText,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(12.dp))
        RevoTextInput(
            value = input,
            onValueChange = { input = it },
            placeholder = PluginMarketRepository.OFFICIAL_MARKET_INDEX_URL,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(
                onClick = {
                    vm.setPluginMarketSourceUrl(PluginMarketRepository.OFFICIAL_MARKET_INDEX_URL)
                    onDismiss()
                },
                contentColor = colors.subText,
            ) {
                Text(stringResource(R.string.plugin_market_source_reset), fontSize = 12.5.sp)
            }
            Spacer(Modifier.weight(1f))
            RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                Text(stringResource(R.string.cancel), fontSize = 13.sp)
            }
            Spacer(Modifier.width(8.dp))
            RevoTextButton(
                onClick = {
                    if (vm.setPluginMarketSourceUrl(input)) {
                        onDismiss()
                    } else {
                        vm.showActionToast(invalidMsg)
                    }
                },
                primary = true,
            ) {
                Text(stringResource(R.string.confirm), fontSize = 13.sp)
            }
        }
    }
}
