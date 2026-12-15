/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginMarketDialog.kt - 插件市场弹窗: 目录检索、类型筛选、自定义源配置、README 预览与两段式安全下载安装
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.cancelMarketDownload
import com.reverie.paint.core.closeMarketPluginReadme
import com.reverie.paint.core.confirmInstallMarketPlugin
import com.reverie.paint.core.currentAppLocaleTag
import com.reverie.paint.core.currentAppVersionForPlugins
import com.reverie.paint.core.dismissMarketInstallPrompt
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.loadMarketImage
import com.reverie.paint.core.openMarketPluginReadme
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
import com.reverie.paint.core.pluginMarketReadmeError
import com.reverie.paint.core.pluginMarketReadmeLoading
import com.reverie.paint.core.pluginMarketReadmeTarget
import com.reverie.paint.core.pluginMarketReadmeText
import com.reverie.paint.core.pluginMarketSourceUrl
import com.reverie.paint.core.refreshPluginMarket
import com.reverie.paint.core.requestInstallMarketPlugin
import com.reverie.paint.core.setPluginMarketSourceUrl
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.plugin.MarketPluginEntry
import com.reverie.paint.model.plugin.PluginMarketParser
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.MarkdownView
import com.reverie.paint.ui.components.ReChip
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTextInput
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.theme.Theme

@Composable
internal fun PluginMarketDialog(vm: PaintViewModel) {
    val colors = Theme.current
    val uriHandler = LocalUriHandler.current
    val localeTag = vm.currentAppLocaleTag()
    val appVersion = vm.currentAppVersionForPlugins()
    val dialogHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.86f).coerceAtMost(660.dp)

    var query by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<PluginType?>(null) }
    var updatableOnly by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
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

    ReDialogSurface(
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
                        .clip(RoundedCornerShape(Theme.corners.md))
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
                        contentDescription = stringResource(R.string.plugin_market_contribute),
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
                        contentDescription = stringResource(R.string.plugin_market_source_title),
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
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.plugin_market_refresh),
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
                        contentDescription = stringResource(R.string.common_close),
                        tint = colors.icon,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 搜索与类型筛选栏 ----
            val pillShape = RoundedCornerShape(Theme.corners.card)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(pillShape)
                    .background(colors.panelHi)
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
                            text = stringResource(R.string.plugin_market_search_hint),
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
                        contentDescription = null,
                        tint = colors.subText,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { query = "" },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReChip(
                    text = stringResource(R.string.plugin_filter_all),
                    selected = selectedType == null && !updatableOnly,
                    onTap = {
                        selectedType = null
                        updatableOnly = false
                    },
                )
                if (updatableCount > 0) {
                    ReChip(
                        text = stringResource(R.string.plugin_market_filter_updates, updatableCount),
                        selected = updatableOnly,
                        onTap = { updatableOnly = !updatableOnly },
                    )
                }
                PluginType.entries.forEach { type ->
                    ReChip(
                        text = pluginTypeLabel(type),
                        selected = selectedType == type,
                        onTap = {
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
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.4.dp,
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
                            .clip(RoundedCornerShape(Theme.corners.card))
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
                            ReTextButton(
                                text = stringResource(R.string.plugin_market_retry),
                                onClick = { vm.refreshPluginMarket() },
                                primary = true,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                allEntries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(Theme.corners.card))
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
                            .clip(RoundedCornerShape(Theme.corners.card))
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
                        ReTopRightScrollIndicator(listState = listState, topPadding = 4.dp, endPadding = 2.dp)
                    }
                }
            }
        }
    }

    // ---- 子弹窗: 安装前权限/README 两段式确认 ----
    vm.pluginMarketInstallPrompt?.let { entry ->
        val installed = installedById[entry.id]
        PluginMarketInstallConfirmDialog(
            vm = vm,
            entry = entry,
            isUpdate = installed != null && entry.hasUpdateFor(installed.storedVersion),
            localeTag = localeTag,
        )
    }

    // ---- 子弹窗: 独立远端 README 阅读器 ----
    vm.pluginMarketReadmeTarget?.let { entry ->
        PluginMarketReadmeDialog(vm = vm, entry = entry, localeTag = localeTag)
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
    val colors = Theme.current
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(Theme.corners.card))
            .background(colors.panelHi)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarketPluginCard(
    vm: PaintViewModel,
    entry: MarketPluginEntry,
    installedVersion: String?,
    isInstalled: Boolean,
    isCompatible: Boolean,
    localeTag: String,
) {
    val colors = Theme.current
    val uriHandler = LocalUriHandler.current
    val cardShape = RoundedCornerShape(Theme.corners.card)
    val hasUpdate = installedVersion != null && entry.hasUpdateFor(installedVersion)
    val isDownloading = vm.pluginMarketDownloadingId == entry.id
    val displayName = entry.localizedName(localeTag)
    val displayDesc = entry.localizedDescription(localeTag)
    val readmeUrl = entry.localizedReadmeUrl(localeTag)

    LaunchedEffect(entry.iconUrl) { vm.loadMarketImage(entry.iconUrl) }
    LaunchedEffect(entry.previewUrl) { vm.loadMarketImage(entry.previewUrl) }

    val iconBmp = entry.iconUrl?.let { vm.pluginMarketImages[it] }
    val previewBmp = entry.previewUrl?.let { vm.pluginMarketImages[it] }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.panelHi)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (previewBmp != null) {
            Image(
                bitmap = previewBmp.asImageBitmap(),
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .heightIn(max = 150.dp)
                    .clip(RoundedCornerShape(Theme.corners.md)),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(
                        (entry.type?.let { pluginTypeTint(it) } ?: colors.subText).copy(alpha = 0.14f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (iconBmp != null) {
                    Image(
                        bitmap = iconBmp.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(Theme.corners.md)),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_plugin),
                        contentDescription = null,
                        tint = entry.type?.let { pluginTypeTint(it) } ?: colors.subText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = displayName,
                        color = colors.text,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    PluginStatusPill(
                        text = "v${entry.version}",
                        tint = colors.accent,
                    )
                    entry.type?.let { type ->
                        PluginStatusPill(
                            text = pluginTypeLabel(type),
                            tint = pluginTypeTint(type),
                        )
                    }
                    when {
                        !isCompatible -> PluginStatusPill(
                            text = stringResource(R.string.plugin_market_incompatible),
                            tint = colors.error,
                        )
                        hasUpdate -> PluginStatusPill(
                            text = stringResource(R.string.plugin_market_update_available),
                            tint = colors.warning,
                        )
                        isInstalled -> PluginStatusPill(
                            text = stringResource(R.string.plugin_market_installed),
                            tint = colors.accentHi,
                        )
                    }
                }

                Text(
                    text = entry.id,
                    color = colors.subText.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (displayDesc.isNotBlank()) {
                    Text(
                        text = displayDesc,
                        color = colors.subText,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (entry.permissions.isNotEmpty() || entry.tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        entry.permissions.forEach { perm ->
                            PluginStatusPill(
                                text = pluginPermissionLabel(perm),
                                tint = if (perm.isHighRisk) colors.warning else colors.subText,
                            )
                        }
                        entry.tags.forEach { tag ->
                            PluginStatusPill(
                                text = "#$tag",
                                tint = colors.subText,
                            )
                        }
                    }
                }

                val metaParts = buildList {
                    if (entry.author.isNotBlank()) add(stringResource(R.string.plugin_author, entry.author))
                    if (entry.license.isNotBlank()) add(entry.license)
                    if (!isCompatible) add(stringResource(R.string.plugin_market_requires_app, entry.minAppVersion))
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        color = if (isCompatible) colors.subText.copy(alpha = 0.8f) else colors.error,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        if (isDownloading) {
            val total = vm.pluginMarketDownloadTotalBytes
            val downloaded = vm.pluginMarketDownloadBytes
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (total > 0L) {
                    val progress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = colors.accent,
                        trackColor = colors.hairline,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = colors.accent,
                        trackColor = colors.hairline,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (readmeUrl != null) {
                ReTextButton(
                    text = stringResource(R.string.plugin_market_readme),
                    onClick = { vm.openMarketPluginReadme(entry) },
                    containerColor = colors.panel,
                    textColor = colors.text,
                    fontSize = 12.sp,
                )
            }
            val linkUrl = entry.homepage.ifBlank { entry.repository }
            if (linkUrl.isNotBlank()) {
                ReTextButton(
                    text = stringResource(R.string.plugin_detail_homepage_label),
                    onClick = { runCatching { uriHandler.openUri(linkUrl) } },
                    containerColor = colors.panel,
                    textColor = colors.text,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.weight(1f))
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
                    ReTextButton(
                        text = pctText,
                        onClick = { vm.cancelMarketDownload() },
                        containerColor = colors.error.copy(alpha = 0.14f),
                        textColor = colors.error,
                        fontSize = 12.sp,
                    )
                }
                !isCompatible -> {
                    ReTextButton(
                        text = stringResource(R.string.plugin_market_incompatible),
                        onClick = {},
                        enabled = false,
                        containerColor = colors.panel,
                        textColor = colors.subText,
                        fontSize = 12.sp,
                    )
                }
                hasUpdate -> {
                    ReTextButton(
                        text = stringResource(R.string.plugin_market_update_to, entry.version),
                        onClick = { vm.requestInstallMarketPlugin(entry) },
                        primary = true,
                        enabled = !vm.pluginImportBusy && vm.pluginMarketDownloadingId == null,
                        fontSize = 12.sp,
                    )
                }
                isInstalled -> {
                    ReTextButton(
                        text = stringResource(R.string.plugin_market_installed),
                        onClick = {},
                        enabled = false,
                        containerColor = colors.panel,
                        textColor = colors.subText,
                        fontSize = 12.sp,
                    )
                }
                else -> {
                    ReTextButton(
                        text = stringResource(R.string.plugin_market_install),
                        onClick = { vm.requestInstallMarketPlugin(entry) },
                        primary = true,
                        enabled = !vm.pluginImportBusy && vm.pluginMarketDownloadingId == null,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginMarketInstallConfirmDialog(
    vm: PaintViewModel,
    entry: MarketPluginEntry,
    isUpdate: Boolean,
    localeTag: String,
) {
    val colors = Theme.current
    val displayName = entry.localizedName(localeTag)
    val hasHighRisk = entry.highRiskPermissions.isNotEmpty()
    val dialogHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.78f).coerceAtMost(560.dp)

    ReDialogSurface(
        onDismissRequest = { vm.dismissMarketInstallPrompt() },
        maxWidth = 480.dp,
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Theme.corners.card))
                        .background(colors.panelHi)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val infoLine = buildList {
                        if (entry.author.isNotBlank()) add(stringResource(R.string.plugin_author, entry.author))
                        if (entry.license.isNotBlank()) add(entry.license)
                    }.joinToString(" · ")
                    if (infoLine.isNotBlank()) {
                        Text(text = infoLine, color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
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
                        .clip(RoundedCornerShape(Theme.corners.card))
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
                            .clip(RoundedCornerShape(Theme.corners.card))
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
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReTextButton(
                    text = stringResource(R.string.cancel),
                    onClick = { vm.dismissMarketInstallPrompt() },
                    fontSize = 13.sp,
                    textColor = colors.subText,
                )
                Spacer(Modifier.width(8.dp))
                ReTextButton(
                    text = stringResource(
                        if (isUpdate) R.string.plugin_market_update_confirm
                        else R.string.plugin_market_install,
                    ),
                    onClick = { vm.confirmInstallMarketPlugin(entry) },
                    primary = true,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun PluginMarketReadmeDialog(
    vm: PaintViewModel,
    entry: MarketPluginEntry,
    localeTag: String,
) {
    val colors = Theme.current
    val dialogHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.80f).coerceAtMost(580.dp)
    ReDialogSurface(
        onDismissRequest = { vm.closeMarketPluginReadme() },
        maxWidth = 540.dp,
        containerColor = colors.panel,
        modifier = Modifier.height(dialogHeight),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${entry.localizedName(localeTag)} · README",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                MarketSquareAction(
                    desc = stringResource(R.string.common_close),
                    onClick = { vm.closeMarketPluginReadme() },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.common_close),
                        tint = colors.icon,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(Theme.corners.card))
                    .background(colors.panelHi)
                    .padding(14.dp),
            ) {
                when {
                    vm.pluginMarketReadmeLoading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(R.string.plugin_doc_loading),
                                color = colors.subText,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    vm.pluginMarketReadmeError != null -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = vm.pluginMarketReadmeError.orEmpty(),
                                color = colors.error,
                                fontSize = 12.5.sp,
                            )
                            Spacer(Modifier.height(10.dp))
                            ReTextButton(
                                text = stringResource(R.string.plugin_market_retry),
                                onClick = { vm.openMarketPluginReadme(entry) },
                                primary = true,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            MarkdownView(
                                markdown = vm.pluginMarketReadmeText.orEmpty(),
                                allowedLinkSchemes = setOf("https", "http"),
                            )
                        }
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
    val colors = Theme.current
    var input by remember(vm.pluginMarketSourceUrl) { mutableStateOf(vm.pluginMarketSourceUrl) }
    val invalidMsg = stringResource(R.string.plugin_market_source_invalid)

    ReDialogSurface(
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
        ReTextInput(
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
            ReTextButton(
                text = stringResource(R.string.plugin_market_source_reset),
                onClick = {
                    vm.setPluginMarketSourceUrl(PluginMarketRepository.OFFICIAL_MARKET_INDEX_URL)
                    onDismiss()
                },
                fontSize = 12.5.sp,
                textColor = colors.subText,
            )
            Spacer(Modifier.weight(1f))
            ReTextButton(
                text = stringResource(R.string.cancel),
                onClick = onDismiss,
                fontSize = 13.sp,
                textColor = colors.subText,
            )
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                text = stringResource(R.string.confirm),
                onClick = {
                    if (vm.setPluginMarketSourceUrl(input)) {
                        onDismiss()
                    } else {
                        vm.showActionToast(invalidMsg)
                    }
                },
                primary = true,
                fontSize = 13.sp,
            )
        }
    }
}
