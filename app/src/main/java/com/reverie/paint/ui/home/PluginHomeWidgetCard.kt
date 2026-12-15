/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHomeWidgetCard.kt - 插件主页小组件卡片宿主 (控件树 / 沙盒 WebView)
 */
package com.reverie.paint.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PluginHomeWidgetEntry
import com.reverie.paint.core.dispatchPluginHomeWidgetAction
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginHomeWidgetIcons
import com.reverie.paint.core.pluginHomeWidgetSurfaces
import com.reverie.paint.core.pluginIcons
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.refreshPluginHomeWidgetSurface
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.painting.plugin.PluginSurfaceErrorState
import com.reverie.paint.ui.painting.plugin.PluginSurfaceLoadingState
import com.reverie.paint.ui.painting.plugin.PluginWebViewHost
import com.reverie.paint.ui.painting.plugin.PluginWidgetTreeView
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState

/**
 * 插件主页小组件卡片 (与内建主页卡片共用毛玻璃外框与编辑态拖拽/隐藏逻辑)
 *
 * - 控件树小组件: 渲染 `PluginWidgetTreeView`, 交互事件回传脚本入口
 * - HTML 小组件: 复用沙盒 WebView 宿主; 编辑布局或滚出视口时暂停加载, 避免误触与后台消耗
 */
@Composable
internal fun PluginHomeWidgetCard(
    vm: PaintViewModel,
    colors: AppColors,
    hazeState: HazeState?,
    entry: PluginHomeWidgetEntry,
    isEditing: Boolean,
    isOnScreen: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Theme.corners.panel)
    var htmlReloadTick by remember(entry.key) { mutableIntStateOf(0) }
    val refreshLabel = stringResource(R.string.plugin_home_widget_refresh)
    val onRefresh: () -> Unit = {
        if (entry.usesHtml) {
            htmlReloadTick++
        } else {
            vm.refreshPluginHomeWidgetSurface(entry.key, force = true)
        }
    }

    if (entry.usesHtml && !isEditing) {
        val plugin = vm.installedPlugins.firstOrNull { it.id == entry.pluginId }
        val htmlPath = entry.htmlPath
        val contentHeight = (entry.height ?: 200).dp
        StudioGlassSurface(
            colors = colors,
            hazeState = hazeState,
            shape = shape,
            contentPadding = PaddingValues(0.dp),
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                PluginHomeWidgetHeader(
                    vm = vm,
                    colors = colors,
                    entry = entry,
                    isEditing = isEditing,
                    refreshLabel = refreshLabel,
                    onRefresh = onRefresh,
                    modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                )
                if (plugin != null && htmlPath != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(contentHeight),
                    ) {
                        if (isOnScreen) {
                            key(htmlReloadTick) {
                                PluginWebViewHost(
                                    vm = vm,
                                    plugin = plugin,
                                    htmlPath = htmlPath,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.plugin_home_widget_unavailable),
                        color = colors.subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
        return
    }

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = shape,
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            PluginHomeWidgetHeader(
                vm = vm,
                colors = colors,
                entry = entry,
                isEditing = isEditing,
                refreshLabel = refreshLabel,
                onRefresh = onRefresh,
            )
            Spacer(Modifier.height(10.dp))

            if (entry.usesHtml) {
                // 编辑布局时暂停 WebView 加载, 完成编辑后自动恢复
                Text(
                    text = stringResource(R.string.plugin_home_widget_edit_mode),
                    color = colors.subText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
                return@Column
            }

            val surface = vm.pluginHomeWidgetSurfaces[entry.key]
            when {
                surface?.error != null -> PluginSurfaceErrorState(
                    error = surface.error,
                    fontSize = 12.sp,
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxWidth(),
                )
                surface?.tree == null -> PluginSurfaceLoadingState(
                    fontSize = 12.sp,
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxWidth(),
                )
                else -> PluginWidgetTreeView(
                    tree = surface.tree,
                    enabled = isOnScreen && !isEditing && !vm.pluginScriptBusy,
                    onAction = { id, value ->
                        vm.dispatchPluginHomeWidgetAction(entry.key, id, value)
                    },
                    vm = vm,
                    hostTitle = entry.name,
                    pluginId = entry.pluginId,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PluginHomeWidgetHeader(
    vm: PaintViewModel,
    colors: AppColors,
    entry: PluginHomeWidgetEntry,
    isEditing: Boolean,
    refreshLabel: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val iconBitmap = vm.pluginHomeWidgetIcons[entry.key] ?: vm.pluginIcons[entry.pluginId]
            if (iconBitmap != null && !iconBitmap.isRecycled) {
                com.reverie.paint.ui.painting.plugin.PluginBitmapIcon(
                    bitmap = iconBitmap,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_plugin),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(17.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.pluginName,
                    color = colors.subText,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!isEditing) {
            ReIconButton(
                icon = R.drawable.ic_refresh,
                desc = refreshLabel,
                onTap = onRefresh,
                enabled = !vm.pluginScriptBusy,
                tint = colors.subText,
                size = 28.dp,
                iconSize = 14.dp,
            )
        }
    }
}
